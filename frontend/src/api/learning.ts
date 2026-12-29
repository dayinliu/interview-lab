/**
 * 学习中心 API（docs/v2/05 §5.4.3 / §5.4.4，前缀 /api/learning）
 * R1~R2 路线进度 + L1~L17/L20 学习中心
 * （L18/L19/L21 为服务间 internal 契约，前端不调用）
 */
import { httpDelete, httpGet, httpPost, httpPut, type HttpRequestConfig } from '@/utils/http'
import type {
  FavoriteVO,
  LearnStatus,
  LearningDashboardVO,
  NoteDetailVO,
  NoteVO,
  PageQuery,
  PageResult,
  QuestionLearnItem,
  QuestionLearnStateVO,
  RecordVO,
  ReviewGradeResult,
  ReviewTodayVO,
  RouteProgressVO,
  WorkbenchVO,
  WrongVO,
} from './types'

const BASE = '/api/learning'

/* ---------- 路线进度（5.4.3） ---------- */

/** R1 路线进度（stage 粒度打勾） */
export function routeProgress(routeId: number): Promise<RouteProgressVO> {
  return httpGet(`${BASE}/routes/${routeId}/progress`)
}

/** R2 标记路线内题目完成 */
export function markRouteQuestionDone(routeId: number, questionId: number): Promise<null> {
  return httpPost(`${BASE}/routes/${routeId}/questions/${questionId}/done`)
}

/* ---------- 学习列表与状态（L1~L7） ---------- */

/** L1 按学习状态过滤题目（本服务过滤后 Feign 并集） */
export function listLearnQuestions(params: PageQuery & { learnStatus: 'unlearned' | 'learned' | 'reviewing'; position?: string; category?: string }): Promise<PageResult<QuestionLearnItem>> {
  return httpGet(`${BASE}/questions`, params)
}

/** L2 收藏列表（标准分页，修复 1.0 D2） */
export function listFavorites(params: PageQuery & { position?: string }): Promise<PageResult<FavoriteVO>> {
  return httpGet(`${BASE}/favorites`, params)
}

/** L3 收藏（重复 → 409 L4101） */
export function addFavorite(questionId: number): Promise<null> {
  return httpPost(`${BASE}/favorites/${questionId}`)
}

/** L4 取消收藏（幂等） */
export function removeFavorite(questionId: number): Promise<null> {
  return httpDelete(`${BASE}/favorites/${questionId}`)
}

/** L5 学习记录列表 */
export function listRecords(params: PageQuery & { status?: LearnStatus; position?: string }): Promise<PageResult<RecordVO>> {
  return httpGet(`${BASE}/records`, params)
}

/** L6 修改学习状态（D1 修复：不增 readCount） */
export function updateLearnStatus(questionId: number, status: LearnStatus): Promise<null> {
  return httpPut(`${BASE}/records/${questionId}`, { status })
}

/** L7 阅读计数（唯一计数入口） */
export function markRead(questionId: number): Promise<{ readCount: number }> {
  return httpPost(`${BASE}/records/${questionId}/read`)
}

/* ---------- 错题本（L8~L10） ---------- */

/** L8 错题列表 */
export function listWrong(params: PageQuery & { resolved?: 0 | 1 }): Promise<PageResult<WrongVO>> {
  return httpGet(`${BASE}/wrong`, params)
}

/** L9 加入错题本（同步 learn_record.status=2） */
export function addWrong(questionId: number): Promise<null> {
  return httpPost(`${BASE}/wrong/${questionId}`)
}

/** L10 移出错题本（D3 修复：markLearned=true 事务内同步掌握状态；false 仅移出） */
export function removeWrong(questionId: number, markLearned = true): Promise<null> {
  return httpDelete(`${BASE}/wrong/${questionId}`, { markLearned })
}

/* ---------- 笔记（L11~L13） ---------- */

/** L11 单题笔记（无则 404 L3101） */
export function myNote(questionId: number, config?: HttpRequestConfig): Promise<NoteDetailVO> {
  return httpGet(`${BASE}/notes`, { questionId }, config)
}

/** L11 笔记列表 */
export function listNotes(params: PageQuery): Promise<PageResult<NoteVO>> {
  return httpGet(`${BASE}/notes`, params)
}

/** L12 保存笔记（upsert，≤5000 字） */
export function saveNote(questionId: number, content: string, config?: HttpRequestConfig): Promise<{ noteId: number }> {
  return httpPut(`${BASE}/notes/${questionId}`, { content }, undefined, config)
}

/** L13 删除笔记（幂等） */
export function deleteNote(questionId: number): Promise<null> {
  return httpDelete(`${BASE}/notes/${questionId}`)
}

/* ---------- SRS 复习（L14~L15） ---------- */

/** L14 今日复习队列（≤50 条） */
export function reviewToday(): Promise<ReviewTodayVO> {
  return httpGet(`${BASE}/review/today`)
}

/** L15 复习评分（0 忘记 / 1 模糊 / 2 掌握） */
export function gradeReview(questionId: number, rating: 0 | 1 | 2): Promise<ReviewGradeResult> {
  return httpPost(`${BASE}/review/${questionId}/grade`, { rating })
}

/* ---------- 聚合（L16~L17、L20） ---------- */

/** L16 学习数据仪表盘（90 天热力图 / 30 天趋势 / 分类雷达） */
export function learningDashboard(): Promise<LearningDashboardVO> {
  return httpGet(`${BASE}/dashboard`)
}

/** L17 工作台聚合 */
export function workbench(): Promise<WorkbenchVO> {
  return httpGet(`${BASE}/workbench`)
}

/** L20 题目个人学习态（与 B5 详情并行请求） */
export function questionLearnState(questionId: number): Promise<QuestionLearnStateVO> {
  return httpGet(`${BASE}/questions/${questionId}/state`)
}
