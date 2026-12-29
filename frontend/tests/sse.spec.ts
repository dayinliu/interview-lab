/**
 * sse.ts 单测：分片解析 delta/done/error、心跳注释、HTTP 预检错误、abort 取消
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { AxiosError, type AxiosResponse, type InternalAxiosRequestConfig } from 'axios'
import { ApiError, refreshClient, resetHttpAuthHooks, configureHttpAuth } from '@/utils/http'
import { sseRequest } from '@/utils/sse'

const ENCODER = new TextEncoder()

interface MockReader {
  read: () => Promise<ReadableStreamReadResult<Uint8Array>>
  cancel: () => Promise<void>
  releaseLock: () => void
}

const createdReaders: MockReader[] = []

interface ReaderControl {
  push(chunk: string): void
  fail(err: unknown): void
  end(): void
}

/** 构造可编程的 SSE Response：chunks 初始入队，control 可继续推送/中止 */
function sseResponse(chunks: string[], control?: (c: ReaderControl) => void, status = 200, jsonBody?: unknown): Response {
  const queue: Uint8Array[] = []
  let ended = false
  let rejectRead: ((err: unknown) => void) | null = null

  const reader: MockReader = {
    read: (): Promise<ReadableStreamReadResult<Uint8Array>> => {
      if (queue.length) {
        const value = queue.shift() as Uint8Array
        return Promise.resolve({ done: false, value })
      }
      if (ended) return Promise.resolve({ done: true, value: undefined })
      return new Promise((_, reject) => {
        rejectRead = reject
      })
    },
    cancel: vi.fn(() => Promise.resolve()),
    releaseLock: (): void => {},
  }
  createdReaders.push(reader)

  for (const c of chunks) queue.push(ENCODER.encode(c))

  const ctrl: ReaderControl = {
    push: (chunk: string) => queue.push(ENCODER.encode(chunk)),
    fail: (err: unknown) => rejectRead?.(err),
    end: () => {
      ended = true
      rejectRead = null
    },
  }
  // 无 control 的用例：初始 chunks 排空后即视为流结束
  if (!control) ended = true
  else control(ctrl)

  return {
    ok: status >= 200 && status < 300,
    status,
    body: { getReader: () => reader },
    json: async () => jsonBody ?? {},
  } as unknown as Response
}

describe('sseRequest', () => {
  beforeEach(() => {
    createdReaders.length = 0
    resetHttpAuthHooks()
    configureHttpAuth({ getToken: () => 'tok-sse' })
  })

  afterEach(() => {
    resetHttpAuthHooks()
    refreshClient.defaults.adapter = undefined
    vi.restoreAllMocks()
    vi.unstubAllGlobals()
  })

  it('分片解析 delta* → done，携带 Bearer 头与 JSON body', async () => {
    const fetchMock = vi.fn(async (_url: string, init: RequestInit) => {
      // 校验请求形态（EventSource 做不到的部分）
      expect(init.method).toBe('POST')
      expect((init.headers as Record<string, string>).Authorization).toBe('Bearer tok-sse')
      expect(init.body).toBe(JSON.stringify({ content: 'hi' }))
      return sseResponse([
        'event: delta\ndata: {"text":"你"}\n\nev', // 跨分片截断事件块
        'ent: delta\ndata: {"text":"好"}\n\n',
        'event: done\ndata: {"sessionId":9,"messageId":3,"chatUsed":2}\n\n',
      ])
    })
    vi.stubGlobal('fetch', fetchMock)

    const deltas: string[] = []
    let done: Record<string, unknown> | null = null
    const handle = sseRequest({
      url: '/api/ai/chat/stream',
      body: { content: 'hi' },
      handlers: {
        onDelta: (d) => deltas.push(d.text),
        onDone: (d) => {
          done = d
        },
      },
    })
    await handle.promise
    expect(deltas.join('')).toBe('你好')
    expect(done).toEqual({ sessionId: 9, messageId: 3, chatUsed: 2 })
  })

  it('error 事件以 ApiError 拒绝（配额 A5101）', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(async () =>
        sseResponse(['event: error\ndata: {"code":"A5101","message":"今日 AI 次数已用完"}\n\n']),
      ),
    )
    const handle = sseRequest({ url: '/api/ai/chat/stream', body: {}, handlers: {} })
    await expect(handle.promise).rejects.toMatchObject({ code: 'A5101', message: '今日 AI 次数已用完' })
  })

  it('心跳注释行 : ping 不触发事件解析', async () => {
    let heartbeat = 0
    vi.stubGlobal(
      'fetch',
      vi.fn(async () =>
        sseResponse([
          ': ping\n\n',
          'event: delta\ndata: {"text":"x"}\n\n: ping\n\n',
          'event: done\ndata: {"sessionId":1}\n\n',
        ]),
      ),
    )
    const handle = sseRequest({
      url: '/u',
      body: {},
      handlers: { onHeartbeat: () => (heartbeat += 1), onDelta: () => {} },
    })
    await handle.promise
    expect(heartbeat).toBe(2)
  })

  it('开流前 HTTP 语义错误 → 标准 envelope ApiError（A2101/403）', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(async () =>
        sseResponse([], undefined, 403, { code: 'A2101', message: 'AI 功能未开放', data: null, traceId: 'tr-9' }),
      ),
    )
    const handle = sseRequest({ url: '/api/ai/chat/stream', body: {}, handlers: {} })
    const err = await handle.promise.catch((e) => e)
    expect(err).toBeInstanceOf(ApiError)
    expect((err as ApiError).code).toBe('A2101')
    expect((err as ApiError).status).toBe(403)
    expect((err as ApiError).traceId).toBe('tr-9')
  })

  it('abort 中断：promise 正常 resolve 并回调 onAbort（服务端落库已生成部分）', async () => {
    let ctrl: ReaderControl | null = null
    vi.stubGlobal(
      'fetch',
      vi.fn(
        () =>
          new Promise<Response>((resolve) => {
            setTimeout(() => {
              resolve(
                sseResponse(['event: delta\ndata: {"text":"部分"}\n\n'], (c) => {
                  ctrl = c
                  // read() 挂起，等待 abort 注入
                }),
              )
            }, 0)
          }),
      ),
    )

    let aborted = false
    const handle = sseRequest({
      url: '/api/ai/interview/1/reply',
      body: { content: 'q' },
      handlers: { onAbort: () => (aborted = true) },
    })

    await new Promise((r) => setTimeout(r, 10))
    handle.abort()
    // 模拟底层 fetch reader 因 abort 拒绝
    await new Promise((r) => setTimeout(r, 5))
    ctrl!.fail(new DOMException('The operation was aborted.', 'AbortError'))
    ctrl!.end()

    await handle.promise
    expect(aborted).toBe(true)
  })

  it('流意外关闭（无 done）以 A5201 拒绝', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(async () => sseResponse(['event: delta\ndata: {"text":"断"}\n\n'])),
    )
    const handle = sseRequest({ url: '/u', body: {}, handlers: {} })
    await expect(handle.promise).rejects.toMatchObject({ code: 'A5201', status: 502 })
  })
  it('开流前 401：自动单飞刷新并重试一次，重试携带新 accessToken', async () => {
    let accessToken = 'tok-expired'
    let refreshCalls = 0
    configureHttpAuth({
      getToken: () => accessToken,
      getRefreshToken: () => 'rt-valid',
      applyRefreshedToken: (t) => {
        accessToken = t
      },
      onAuthFailure: vi.fn(),
    })

    refreshClient.defaults.adapter = (config): Promise<AxiosResponse> => {
      refreshCalls += 1
      return Promise.resolve({
        data: { code: 0, message: 'ok', data: { accessToken: 'tok-refreshed', expiresIn: 900 } },
        status: 200,
        statusText: '200',
        headers: {},
        config: config as InternalAxiosRequestConfig,
      })
    }

    const authHeadersSeen: string[] = []
    const fetchMock = vi.fn(async (_url: string, init: RequestInit) => {
      const h = (init.headers as Record<string, string>).Authorization
      authHeadersSeen.push(h)
      if (h === 'Bearer tok-expired') {
        return sseResponse([], undefined, 401, { code: 'G0201', message: 'token 过期', data: null })
      }
      return sseResponse([
        'event: delta\ndata: {"text":"恢复成功"}\n\nevent: done\ndata: {"sessionId":9,"messageId":12,"chatUsed":3}\n\n',
      ])
    })
    vi.stubGlobal('fetch', fetchMock)

    const deltas: string[] = []
    let doneData: Record<string, unknown> | null = null
    const handle = sseRequest({
      url: '/api/ai/chat/stream',
      body: { content: 'hi' },
      handlers: { onDelta: (d) => deltas.push(d.text), onDone: (d) => (doneData = d) },
    })
    await handle.promise

    expect(fetchMock).toHaveBeenCalledTimes(2)
    expect(refreshCalls).toBe(1)
    expect(authHeadersSeen).toEqual(['Bearer tok-expired', 'Bearer tok-refreshed'])
    expect(deltas.join('')).toBe('恢复成功')
    expect(doneData).toMatchObject({ sessionId: 9, messageId: 12 })
  })

  it('开流前 401 且刷新失败：触发 notifyAuthFailureOnce/onAuthFailure 清理登录态且不重试 POST', async () => {
    const onAuthFailure = vi.fn()
    configureHttpAuth({
      getToken: () => 'tok-expired',
      getRefreshToken: () => 'rt-bad',
      applyRefreshedToken: vi.fn(),
      onAuthFailure,
    })

    refreshClient.defaults.adapter = (config): Promise<AxiosResponse> => {
      const response: AxiosResponse = {
        data: { code: 'G0201', message: 'refresh 失效', data: null },
        status: 401,
        statusText: '401',
        headers: {},
        config: config as InternalAxiosRequestConfig,
      }
      return Promise.reject(new AxiosError('401', AxiosError.ERR_BAD_REQUEST, config as InternalAxiosRequestConfig, {}, response))
    }

    const fetchMock = vi.fn(async () => sseResponse([], undefined, 401, { code: 'G0201', message: 'token 过期', data: null }))
    vi.stubGlobal('fetch', fetchMock)

    const handle = sseRequest({ url: '/api/ai/chat/stream', body: {}, handlers: {} })
    await expect(handle.promise).rejects.toMatchObject({ code: 'G0201', status: 401 })
    expect(fetchMock).toHaveBeenCalledTimes(1)
    expect(onAuthFailure).toHaveBeenCalledTimes(1)
  })

  it('收到 done 事件后主动结束循环并 reader.cancel()（服务端保持连接不关闭也不挂起）', async () => {
    let readCount = 0
    const cancelSpy = vi.fn(() => Promise.resolve())
    const reader = {
      read: (): Promise<ReadableStreamReadResult<Uint8Array>> => {
        readCount += 1
        if (readCount === 1) {
          return Promise.resolve({
            done: false,
            value: ENCODER.encode('event: done\ndata: {"sessionId":1,"chatUsed":1}\n\n'),
          })
        }
        // 服务端在 done 后继续保持 TCP 连接：后续 read 永不 resolve
        return new Promise(() => {})
      },
      cancel: cancelSpy,
      releaseLock: () => {},
    }
    vi.stubGlobal(
      'fetch',
      vi.fn(async () => ({
        ok: true,
        status: 200,
        body: { getReader: () => reader },
      }) as unknown as Response),
    )

    const onDone = vi.fn()
    const onAbort = vi.fn()
    const handle = sseRequest({ url: '/api/ai/chat/stream', body: {}, handlers: { onDone, onAbort } })
    await handle.promise

    expect(onDone).toHaveBeenCalledTimes(1)
    expect(onAbort).not.toHaveBeenCalled()
    expect(cancelSpy).toHaveBeenCalled()
  })

  it('异常路径（error 事件）：取消底层 reader 并 reject ApiError', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(async () => sseResponse(['event: error\ndata: {"code":"A5209","message":"上游生成异常"}\n\n'])),
    )
    const handle = sseRequest({ url: '/u', body: {}, handlers: {} })
    await expect(handle.promise).rejects.toMatchObject({ code: 'A5209' })
    expect(createdReaders[0]?.cancel).toHaveBeenCalled()
  })

  it('finally 移除外部 signal 监听：流正常结束后外部 abort 不再触发 onAbort/取消', async () => {
    const ac = new AbortController()
    const onAbort = vi.fn()
    vi.stubGlobal(
      'fetch',
      vi.fn(async () =>
        sseResponse(['event: delta\ndata: {"text":"x"}\n\nevent: done\ndata: {"sessionId":1}\n\n']),
      ),
    )
    const handle = sseRequest({ url: '/u', body: {}, signal: ac.signal, handlers: { onAbort } })
    await handle.promise
    ac.abort()
    await new Promise((r) => setTimeout(r, 5))
    expect(onAbort).not.toHaveBeenCalled()
  })

  it('空闲超时保护：超过 idleTimeoutMs 无数据时主动取消并抛超时 ApiError', async () => {
    const cancelSpy = vi.fn(() => Promise.resolve())
    vi.stubGlobal(
      'fetch',
      vi.fn(async () => ({
        ok: true,
        status: 200,
        body: {
          getReader: () => ({
            read: () => new Promise(() => {}),
            cancel: cancelSpy,
            releaseLock: () => {},
          }),
        },
      }) as unknown as Response),
    )
    const handle = sseRequest({ url: '/u', body: {}, idleTimeoutMs: 20, handlers: {} })
    await expect(handle.promise).rejects.toMatchObject({ code: 'A5201' })
    expect(cancelSpy).toHaveBeenCalled()
  })
})

