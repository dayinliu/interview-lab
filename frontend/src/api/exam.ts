/**
 * 模拟考试 API（docs/v2/05 §5.4.5，前缀 /api/exam）
 * E1~E12：试卷列表/开考/暂存答案/自评/交卷/弃考/成绩报告/历史/管理端试卷组卷与发布
 * （E13/E14 为服务间 internal 契约，前端不调用）
 */
import { httpDelete, httpGet, httpPost, httpPut, type HttpRequestConfig } from '@/utils/http'
import type {
  AttemptBriefVO,
  AttemptDetailVO,
  AttemptReportVO,
  AttemptStartVO,
  AttemptSubmitVO,
  PageQuery,
  PageResult,
  PaperAdminVO,
  PaperConfig,
  PaperMode,
  PaperVO,
} from './types'

const BASE = '/api/exam'

/* ---------- 用户面（E1~E9） ---------- */

/** E1 试卷列表 */
export function listPapers(params: PageQuery & { position?: string }): Promise<PageResult<PaperVO>> {
  return httpGet(`${BASE}/papers`, params)
}

/** E2 开考（重复开考 → 409 E4102） */
export function startAttempt(paperId: number): Promise<AttemptStartVO> {
  return httpPost(`${BASE}/papers/${paperId}/attempts`)
}

/** E3 考试详情（非本人 404） */
export function attemptDetail(attemptId: number): Promise<AttemptDetailVO> {
  return httpGet(`${BASE}/attempts/${attemptId}`)
}

/** E4 暂存答案（交卷后写 → 409 E4101） */
export function saveAnswer(
  attemptId: number,
  questionId: number,
  content: string,
  config?: HttpRequestConfig,
): Promise<{ savedAt: string }> {
  return httpPut(`${BASE}/attempts/${attemptId}/answers/${questionId}`, { content }, undefined, config)
}

/** E5 自评打分（0 不会 / 1 模糊 / 2 掌握） */
export function rateAnswer(attemptId: number, questionId: number, selfRating: 0 | 1 | 2): Promise<{ selfRating: 0 | 1 | 2 }> {
  return httpPut(`${BASE}/attempts/${attemptId}/answers/${questionId}/rating`, { selfRating })
}

/** E6 交卷（未评分按 0 计入） */
export function submitAttempt(attemptId: number): Promise<AttemptSubmitVO> {
  return httpPost(`${BASE}/attempts/${attemptId}/submit`)
}

/** E7 弃考 */
export function abandonAttempt(attemptId: number): Promise<{ status: 'ABANDONED' }> {
  return httpPost(`${BASE}/attempts/${attemptId}/abandon`)
}

/** E8 成绩报告 */
export function attemptReport(attemptId: number): Promise<AttemptReportVO> {
  return httpGet(`${BASE}/attempts/${attemptId}/report`)
}

/** E9 考试历史 */
export function listAttempts(params: PageQuery & { status?: string }): Promise<PageResult<AttemptBriefVO>> {
  return httpGet(`${BASE}/attempts`, params)
}

/* ---------- 管理端（E10~E12，ADMIN） ---------- */

export interface PaperCreatePayload {
  name: string
  positionId: number
  mode: PaperMode
  config: PaperConfig
}

/** E10 创建试卷（创建即校验题源充足，不足 400 E1101） */
export function adminCreatePaper(data: PaperCreatePayload): Promise<{ id: number; totalCount: number }> {
  return httpPost(`${BASE}/admin/papers`, data)
}

/** E11 重新抽题（进行中 attempt 快照隔离不受影响） */
export function adminRegeneratePaper(id: number): Promise<{ questionCount: number }> {
  return httpPost(`${BASE}/admin/papers/${id}/regenerate`)
}

/** E12 试卷列表 */
export function adminListPapers(params: PageQuery & { position?: string; status?: 0 | 1 }): Promise<PageResult<PaperAdminVO>> {
  return httpGet(`${BASE}/admin/papers`, params)
}

/** E12 更新试卷 */
export function adminUpdatePaper(id: number, data: PaperCreatePayload): Promise<null> {
  return httpPut(`${BASE}/admin/papers/${id}`, data)
}

/** E12 试卷发布/下架 */
export function adminSetPaperStatus(id: number, status: 0 | 1): Promise<null> {
  return httpPut(`${BASE}/admin/papers/${id}/status`, undefined, { status })
}

/** E12 删除试卷（有引用 → 409 E4103） */
export function adminDeletePaper(id: number): Promise<null> {
  return httpDelete(`${BASE}/admin/papers/${id}`)
}
