/**
 * AI 助教与模拟面试 API（docs/v2/05 §5.4.6，前缀 /api/ai）
 * I1~I13：状态/配额/会话/流式与同步问答/模拟面试/报告/管理端配额配置
 * 流式接口（I7/I9/I10）走 utils/sse.ts 的 fetch + ReadableStream 客户端。
 * （I14/I15 为服务间 internal 契约，前端不调用）
 */
import { httpDelete, httpGet, httpPost, httpPut, type HttpRequestConfig } from '@/utils/http'
import { sseRequest, type SseHandle } from '@/utils/sse'
import type { AiChatResult, AiMessageVO, AiModelVO, AiQuotaVO, AiSessionVO, AiStreamDone, InterviewReplyDone, InterviewReportVO, InterviewStartDone, PageQuery, PageResult } from './types'

const BASE = '/api/ai'

/* ---------- 状态与配额（I1~I2） ---------- */

/** I1 当前模型信息 */
export function aiModel(): Promise<AiModelVO> {
  return httpGet(`${BASE}/model`)
}

/** I2 今日配额（chat/interview 分别计数） */
export function aiQuota(): Promise<AiQuotaVO> {
  return httpGet(`${BASE}/quota`)
}

/* ---------- 会话（I3~I6） ---------- */

/** I3 会话列表 */
export function listSessions(params: PageQuery & { type?: 'CHAT' | 'INTERVIEW' }): Promise<PageResult<AiSessionVO>> {
  return httpGet(`${BASE}/sessions`, params)
}

/** I4 创建会话 */
export function createSession(data: { type: 'CHAT' | 'INTERVIEW'; questionId?: number; positionCode?: string }): Promise<{ sessionId: number }> {
  return httpPost(`${BASE}/sessions`, data)
}

/** I5 会话消息列表 */
export function sessionMessages(sessionId: number, config?: HttpRequestConfig): Promise<AiMessageVO[]> {
  return httpGet(`${BASE}/sessions/${sessionId}/messages`, undefined, config)
}

/** I6 删除会话（幂等） */
export function deleteSession(sessionId: number): Promise<null> {
  return httpDelete(`${BASE}/sessions/${sessionId}`)
}

/* ---------- AI 助教问答（I7 流式 / I8 同步兜底） ---------- */

export interface ChatStreamPayload {
  sessionId?: number
  questionId?: number
  /** ≤2000 字 */
  content: string
}

/** I7 流式问答（SSE：delta* → done{sessionId,messageId,chatUsed}） */
export function chatStream(payload: ChatStreamPayload, handlers: {
  onDelta?: (text: string) => void
  onDone?: (done: AiStreamDone) => void
  onAbort?: () => void
}, signal?: AbortSignal): SseHandle {
  return sseRequest({
    url: `${BASE}/chat/stream`,
    body: payload,
    signal,
    handlers: {
      onDelta: (d) => handlers.onDelta?.(typeof d.text === 'string' ? d.text : ''),
      onDone: (d) => handlers.onDone?.(d as unknown as AiStreamDone),
      onAbort: handlers.onAbort,
    },
  })
}

/** I8 同步问答（降级兜底） */
export function chatSync(payload: ChatStreamPayload): Promise<AiChatResult> {
  return httpPost(`${BASE}/chat`, payload)
}

/* ---------- AI 模拟面试（I9~I12） ---------- */

/** I9 开始面试（SSE；一场=1 次面试配额） */
export function interviewStart(data: { positionCode: string; difficulty?: 1 | 2 | 3; rounds?: number }, handlers: {
  onDelta?: (text: string) => void
  onDone?: (done: InterviewStartDone) => void
  onAbort?: () => void
}, signal?: AbortSignal): SseHandle {
  return sseRequest({
    url: `${BASE}/interview/start`,
    body: data,
    signal,
    handlers: {
      onDelta: (d) => handlers.onDelta?.(typeof d.text === 'string' ? d.text : ''),
      onDone: (d) => handlers.onDone?.(d as unknown as InterviewStartDone),
      onAbort: handlers.onAbort,
    },
  })
}

/** I10 面试追问回复（SSE） */
export function interviewReply(sessionId: number, content: string, handlers: {
  onDelta?: (text: string) => void
  onDone?: (done: InterviewReplyDone) => void
  onAbort?: () => void
}, signal?: AbortSignal): SseHandle {
  return sseRequest({
    url: `${BASE}/interview/${sessionId}/reply`,
    body: { content },
    signal,
    handlers: {
      onDelta: (d) => handlers.onDelta?.(typeof d.text === 'string' ? d.text : ''),
      onDone: (d) => handlers.onDone?.(d as unknown as InterviewReplyDone),
      onAbort: handlers.onAbort,
    },
  })
}

/** I11 结束面试（评分异步生成） */
export function interviewFinish(sessionId: number): Promise<{ interviewId: number; status: 'SCORING' }> {
  return httpPost(`${BASE}/interview/${sessionId}/finish`)
}

/** I12 面试报告（SCORING 时前端轮询至 DONE） */
export function interviewReport(sessionId: number): Promise<InterviewReportVO> {
  return httpGet(`${BASE}/interview/${sessionId}/report`)
}

/* ---------- 管理端（I13，ADMIN） ---------- */

/** I13 配额配置查询/更新 */
export function adminGetQuotaConfig(): Promise<{ chatDailyLimit: number; interviewDailyLimit: number }> {
  return httpGet(`${BASE}/admin/quota/config`)
}

export function adminUpdateQuotaConfig(data: { chatDailyLimit?: number; interviewDailyLimit?: number }): Promise<{ chatDailyLimit: number; interviewDailyLimit: number }> {
  return httpPut(`${BASE}/admin/quota/config`, data)
}
