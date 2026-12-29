/**
 * SSE 流式客户端（docs/v2/05 §3）
 *
 * 为什么不用 EventSource：EventSource 仅支持 GET 且无法携带 Authorization 头与 POST body。
 * 实现方式：fetch(POST) + ReadableStream 手动解析 SSE 文本协议。
 *
 * 协议约定（05 §3）：
 * - 事件：`event: delta`（data: {"text":"增量"}）→ `event: done`（data: {…最终结果}）
 * - 异常：`event: error`（data: {"code","message"}，随后服务端关流）
 * - 心跳：每 15s 注释行 `: ping`（以冒号开头的行，忽略）
 * - AI 语义错误（配额/上游失败）在开流前以标准 envelope 返回（HTTP 非 2xx）
 * - 401 仅在开流前（未收到流数据前）经共享单飞刷新重试一次；已产出流绝不重试 POST
 */
import { ApiError, authHeaders, isSessionChangedError, notifyAuthFailureOnce, refreshAccessToken } from './http'

/** SSE 事件处理器集合（全部可选） */
export interface SseHandlers {
  /** 元信息事件（如会话 ID 回传） */
  onMeta?: (data: Record<string, unknown>) => void
  /** 增量文本事件（data: {text}） */
  onDelta?: (data: { text: string }) => void
  /** 结束事件（携带最终结果，如 sessionId/messageId/chatUsed） */
  onDone?: (data: Record<string, unknown>) => void
  /** 心跳注释行（: ping） */
  onHeartbeat?: () => void
  /** 连接被调用方 abort 时回调（已生成部分由服务端落库） */
  onAbort?: () => void
}

export interface SseRequestOptions {
  url: string
  /** POST body（JSON 序列化后发送） */
  body?: unknown
  handlers: SseHandlers
  /** 外部信号：abort 后内部控制器同步取消 */
  signal?: AbortSignal
  /** 空闲/心跳超时毫秒数（默认 45000，0 表示关闭超时保护） */
  idleTimeoutMs?: number
}

export interface SseHandle {
  /** 流结束（done/abort/正常关流）resolve；error 事件或 HTTP 错误 reject(ApiError) */
  promise: Promise<void>
  /** 中断连接（服务端会取消上游并落库已生成部分） */
  abort: () => void
}

const DEFAULT_IDLE_TIMEOUT_MS = 45_000

function isAbortError(err: unknown): boolean {
  return err instanceof DOMException && err.name === 'AbortError'
}

/** 解析单个 SSE 事件块（不含空行分隔符）→ {event, data} 或 null（纯注释块） */
function parseEventBlock(block: string): { event: string; data: string } | null {
  let event = 'message'
  const dataLines: string[] = []
  let hasData = false

  for (const rawLine of block.split(/\r?\n/)) {
    if (rawLine.startsWith(':')) continue // 注释行（心跳 : ping）
    if (rawLine.startsWith('event:')) {
      event = rawLine.slice(6).trim()
    } else if (rawLine.startsWith('data:')) {
      dataLines.push(rawLine.slice(5).replace(/^ /, ''))
      hasData = true
    }
  }
  if (!hasData) return null
  return { event, data: dataLines.join('\n') }
}

async function parseHttpError(response: Response): Promise<ApiError> {
  let code: string | number = 'UNKNOWN'
  let message = `请求失败（HTTP ${response.status}）`
  let traceId: string | undefined
  let data: unknown
  try {
    const env = (await response.json()) as {
      code?: string | number
      message?: string
      traceId?: string
      data?: unknown
    }
    if (env && typeof env === 'object' && 'code' in env) {
      code = env.code ?? 'UNKNOWN'
      message = env.message ?? message
      traceId = env.traceId
      data = env.data
    }
  } catch {
    // body 非 JSON，使用默认 message
  }
  return new ApiError(code, message, response.status, traceId, data)
}

/** 发起 SSE 流式请求（POST + Bearer） */
export function sseRequest(options: SseRequestOptions): SseHandle {
  const controller = new AbortController()
  const { handlers } = options
  const idleTimeoutMs = options.idleTimeoutMs ?? DEFAULT_IDLE_TIMEOUT_MS

  let readerRef: ReadableStreamDefaultReader<Uint8Array> | null = null
  const onExternalAbort = (): void => {
    controller.abort()
    if (readerRef) {
      try {
        void readerRef.cancel()
      } catch {
        /* ignore */
      }
    }
  }

  if (options.signal) {
    if (options.signal.aborted) onExternalAbort()
    else options.signal.addEventListener('abort', onExternalAbort)
  }

  const doFetch = async (): Promise<Response> => {
    try {
      return await fetch(options.url, {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json;charset=UTF-8',
          Accept: 'text/event-stream',
          ...authHeaders(),
        },
        body: options.body === undefined ? undefined : JSON.stringify(options.body),
        signal: controller.signal,
      })
    } catch (err) {
      if (controller.signal.aborted || isAbortError(err)) throw err
      throw new ApiError('NETWORK', '网络异常，无法建立 AI 连接', 0)
    }
  }

  const promise = (async (): Promise<void> => {
    let reader: ReadableStreamDefaultReader<Uint8Array> | null = null
    try {
      let response: Response
      try {
        response = await doFetch()
      } catch (err) {
        if (controller.signal.aborted || isAbortError(err)) {
          handlers.onAbort?.()
          return
        }
        throw err
      }

      // 开流前 401：与 HTTP 共用单飞刷新，仅重试一次（绝不在流开始后重试）
      if (response.status === 401) {
        try {
          await refreshAccessToken()
        } catch (refreshErr) {
          if (controller.signal.aborted) {
            handlers.onAbort?.()
            return
          }
          if (isSessionChangedError(refreshErr)) {
            throw new ApiError('G0201', '登录状态已变更', 401)
          }
          notifyAuthFailureOnce()
          throw new ApiError('G0201', '登录已过期，请重新登录', 401)
        }
        if (controller.signal.aborted) {
          handlers.onAbort?.()
          return
        }
        try {
          response = await doFetch()
        } catch (err) {
          if (controller.signal.aborted || isAbortError(err)) {
            handlers.onAbort?.()
            return
          }
          throw err
        }
        if (response.status === 401 && !controller.signal.aborted) {
          notifyAuthFailureOnce()
        }
      }

      // 语义错误在开流前以标准 envelope 返回（HTTP 非 2xx，不开假流）
      if (!response.ok) {
        const apiErr = await parseHttpError(response)
        if (String(apiErr.code) === 'G0201' || String(apiErr.code) === 'U2102') {
          notifyAuthFailureOnce()
        }
        throw apiErr
      }

      if (!response.body) {
        throw new ApiError('NETWORK', '响应不包含可读流', 0)
      }

      reader = response.body.getReader()
      readerRef = reader
      const decoder = new TextDecoder('utf-8')
      let buffer = ''
      let sawDone = false
      let idleTimedOut = false

      const readWithIdleTimeout = async (): Promise<ReadableStreamReadResult<Uint8Array>> => {
        if (idleTimeoutMs <= 0) return reader!.read()
        let timer: ReturnType<typeof setTimeout> | undefined
        try {
          return await Promise.race([
            reader!.read(),
            new Promise<never>((_, reject) => {
              timer = setTimeout(() => {
                idleTimedOut = true
                try {
                  void reader!.cancel()
                } catch {
                  /* ignore */
                }
                reject(new ApiError('A5201', 'AI 服务响应超时（长时间无数据或心跳）', 504))
              }, idleTimeoutMs)
            }),
          ])
        } finally {
          if (timer !== undefined) clearTimeout(timer)
        }
      }

      const dispatch = (rawData: string, event: string): void => {
        let parsed: unknown = rawData
        try {
          parsed = JSON.parse(rawData)
        } catch {
          // data 非 JSON 时按原始字符串处理
        }
        switch (event) {
          case 'meta':
            handlers.onMeta?.(parsed as Record<string, unknown>)
            break
          case 'delta': {
            const d = parsed as { text?: string }
            handlers.onDelta?.({ text: typeof d?.text === 'string' ? d.text : String(parsed ?? '') })
            break
          }
          case 'done':
            sawDone = true
            handlers.onDone?.(parsed as Record<string, unknown>)
            break
          case 'error': {
            const e = parsed as { code?: string | number; message?: string }
            throw new ApiError(e?.code ?? 'UNKNOWN', e?.message ?? 'AI 服务返回错误', 0)
          }
          case 'heartbeat':
            handlers.onHeartbeat?.()
            break
          default:
            break // message 或未知事件：忽略
        }
      }

      try {
        for (;;) {
          const { done, value } = await readWithIdleTimeout()
          if (done) break
          buffer += decoder.decode(value, { stream: true })

          // 事件以空行分隔（兼容 \n\n 与 \r\n\r\n）
          let sep: number
          while ((sep = buffer.search(/\r?\n\r?\n/)) !== -1) {
            const block = buffer.slice(0, sep)
            buffer = buffer.slice(sep).replace(/^\r?\n\r?\n/, '')
            const evt = parseEventBlock(block)
            if (evt) {
              dispatch(evt.data, evt.event)
            } else if (block.split(/\r?\n/).some((l) => l.startsWith(':'))) {
              handlers.onHeartbeat?.()
            }
            if (sawDone) break
          }
          if (sawDone) break
        }
        // 流正常关闭但未收到 done：视为服务端异常截断
        if (!sawDone && !controller.signal.aborted) {
          throw new ApiError('A5201', 'AI 服务连接中断，已生成部分已保存', 502)
        }
      } catch (err) {
        if (!idleTimedOut && (controller.signal.aborted || isAbortError(err))) {
          handlers.onAbort?.()
          return
        }
        throw err
      }
    } finally {
      options.signal?.removeEventListener('abort', onExternalAbort)
      if (reader) {
        try {
          await reader.cancel?.()
        } catch {
          /* 忽略取消异常 */
        }
        try {
          reader.releaseLock()
        } catch {
          /* ignore */
        }
        readerRef = null
      }
    }
  })()

  return { promise, abort: () => onExternalAbort() }
}
