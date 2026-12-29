/**
 * 题库 API（docs/v2/05 §5.4.2，前缀 /api/bank）
 * B1~B30：岗位/分类/知识点/标签/题目检索与详情/路线与题单/管理端题目 CRUD/上架/批量导入与质检
 * （B31~B37 为服务间 internal 契约，前端不调用）
 */
import { httpDelete, httpGet, httpPost, httpPut, httpUpload, type HttpRequestConfig } from '@/utils/http'
import type {
  CategorySaveReq,
  CategoryVO,
  CollectionDetailVO,
  CollectionSaveReq,
  CollectionVO,
  Difficulty,
  Frequency,
  ImportBatchDetailVO,
  ImportBatchVO,
  ImportResult,
  KnowledgeNodeVO,
  KnowledgeSaveReq,
  PageQuery,
  PageResult,
  PositionSaveReq,
  PositionVO,
  QcIssueVO,
  QuestionAdminVO,
  QuestionBrief,
  QuestionDetail,
  QuestionEditVO,
  QuestionSaveReq,
  RouteDetailVO,
  RouteSaveReq,
  RouteStageSaveReq,
  RouteVO,
  TagSaveReq,
  TagType,
  TagVO,
} from './types'

const BASE = '/api/bank'

/* ---------- 岗位 / 分类 / 知识点（匿名） ---------- */

/** B1 岗位列表 */
export function listPositions(): Promise<PositionVO[]> {
  return httpGet(`${BASE}/positions`)
}

/** B2 分类列表（position 为岗位 code） */
export function listCategories(position: string): Promise<CategoryVO[]> {
  return httpGet(`${BASE}/categories`, { position })
}

/** B3 知识点树 */
export function knowledgeTree(position: string, category: string): Promise<KnowledgeNodeVO[]> {
  return httpGet(`${BASE}/knowledge/tree`, { position, category })
}

/* ---------- 题目（B4~B7） ---------- */

export interface QuestionListQuery extends PageQuery {
  position?: string
  category?: string
  knowledge?: string
  tag?: string
  enterpriseTag?: string
  difficulty?: Difficulty
  /** 1 拓展 / 2 常考 / 3 高频 */
  frequency?: Frequency
  sort?: string
}

/** B4 题目多维筛选列表（匿名可访问，均无答案字段） */
export function listQuestions(query: QuestionListQuery): Promise<PageResult<QuestionBrief>> {
  return httpGet(`${BASE}/questions`, query)
}

/** B5 题目详情（登录；9 维题解；个人学习态请并行调用 learning L20） */
export function questionDetail(id: number): Promise<QuestionDetail> {
  return httpGet(`${BASE}/questions/${id}`)
}

/** B6 随机抽题（登录） */
export function randomQuestions(params?: { count?: number; position?: string; category?: string; difficulty?: Difficulty }): Promise<QuestionBrief[]> {
  return httpGet(`${BASE}/questions/random`, params)
}

/** B7 全文搜索（匿名） */
export function searchQuestions(params: { q: string; position?: string } & PageQuery): Promise<PageResult<QuestionBrief>> {
  return httpGet(`${BASE}/search`, params)
}

/* ---------- 路线与题单（B8~B11，匿名） ---------- */

/** B8 路线列表 */
export function listRoutes(position: string): Promise<RouteVO[]> {
  return httpGet(`${BASE}/routes`, { position })
}

/** B9 路线详情（含 stages 与题目序列） */
export function routeDetail(slug: string): Promise<RouteDetailVO> {
  return httpGet(`${BASE}/routes/${slug}`)
}

/** B10 题单列表 */
export function listCollections(position: string): Promise<CollectionVO[]> {
  return httpGet(`${BASE}/collections`, { position })
}

/** B11 题单详情 */
export function collectionDetail(slug: string): Promise<CollectionDetailVO> {
  return httpGet(`${BASE}/collections/${slug}`)
}

/* ---------- 管理端：题目（B12~B17，ADMIN） ---------- */

/** B12 题目管理列表 */
export function adminListQuestions(params: PageQuery & { keyword?: string; position?: string; category?: string; qStatus?: 0 | 1 | 2; qcStatus?: 0 | 1 | 2 }): Promise<PageResult<QuestionAdminVO>> {
  return httpGet(`${BASE}/admin/questions`, params)
}

/** B13 题目编辑视图（全字段，含草稿） */
export function adminQuestionDetail(id: number): Promise<QuestionEditVO> {
  return httpGet(`${BASE}/admin/questions/${id}`)
}

/** B14 创建题目（9 维 + 元数据） */
export function adminCreateQuestion(data: QuestionSaveReq): Promise<{ id: number }> {
  return httpPost(`${BASE}/admin/questions`, data)
}

/** B15 更新题目 */
export function adminUpdateQuestion(id: number, data: QuestionSaveReq): Promise<null> {
  return httpPut(`${BASE}/admin/questions/${id}`, data)
}

/** B16 状态流转（草稿上架须 qc=1 且 score≥80） */
export function adminSetQuestionStatus(id: number, status: 0 | 1 | 2): Promise<null> {
  return httpPut(`${BASE}/admin/questions/${id}/status`, undefined, { status })
}

/** B17 删除题目（仅 status≠1 可删） */
export function adminDeleteQuestion(id: number): Promise<null> {
  return httpDelete(`${BASE}/admin/questions/${id}`)
}

/* ---------- 管理端：导入与质检（B18~B22，ADMIN） ---------- */

/** B18 批量导入（multipart files[]，增量 upsert，支持 dry-run） */
export function adminImport(files: File[], dryRun = false): Promise<ImportResult> {
  const form = new FormData()
  for (const f of files) form.append('files', f)
  form.append('dryRun', String(dryRun))
  return httpUpload(`${BASE}/admin/import`, form)
}

/** B19 导入批次列表 */
export function adminListImportBatches(params: PageQuery): Promise<PageResult<ImportBatchVO>> {
  return httpGet(`${BASE}/admin/import/batches`, params)
}

/** B20 导入批次详情（含错误报告） */
export function adminImportBatchDetail(id: number): Promise<ImportBatchDetailVO> {
  return httpGet(`${BASE}/admin/import/batches/${id}`)
}

/** B21 质检问题列表 */
export function adminListQcIssues(params: PageQuery & { severity?: number; status?: 0 | 1 | 2; rule?: string }): Promise<PageResult<QcIssueVO>> {
  return httpGet(`${BASE}/admin/qc/issues`, params)
}

/** B22 处理质检问题（status: 1 已修复 / 2 已忽略） */
export function adminResolveQcIssue(id: number, status: 1 | 2): Promise<null> {
  return httpPut(`${BASE}/admin/qc/issues/${id}`, { status })
}

/* ---------- 管理端：体系（B23~B26，ADMIN） ---------- */

/** B23 新建岗位 */
export function adminCreatePosition(data: PositionSaveReq): Promise<{ id: number }> {
  return httpPost(`${BASE}/admin/positions`, data)
}

/** B23 更新岗位 */
export function adminUpdatePosition(id: number, data: PositionSaveReq): Promise<null> {
  return httpPut(`${BASE}/admin/positions/${id}`, data)
}

/** B23 岗位上下线 */
export function adminSetPositionStatus(id: number, status: 0 | 1): Promise<null> {
  return httpPut(`${BASE}/admin/positions/${id}/status`, undefined, { status })
}

/** B24 新建分类 */
export function adminCreateCategory(data: CategorySaveReq): Promise<{ id: number }> {
  return httpPost(`${BASE}/admin/categories`, data)
}

/** B24 更新分类 */
export function adminUpdateCategory(id: number, data: CategorySaveReq): Promise<null> {
  return httpPut(`${BASE}/admin/categories/${id}`, data)
}

/** B24 分类上下线 */
export function adminSetCategoryStatus(id: number, status: 0 | 1): Promise<null> {
  return httpPut(`${BASE}/admin/categories/${id}/status`, undefined, { status })
}

/** B24 删除分类（分类下有题 → 409 B4103） */
export function adminDeleteCategory(id: number): Promise<null> {
  return httpDelete(`${BASE}/admin/categories/${id}`)
}

/** B25 新建知识点（parentId=0 建根） */
export function adminCreateKnowledge(data: KnowledgeSaveReq): Promise<{ id: number }> {
  return httpPost(`${BASE}/admin/knowledge`, data)
}

/** B25 更新知识点 */
export function adminUpdateKnowledge(id: number, data: KnowledgeSaveReq): Promise<null> {
  return httpPut(`${BASE}/admin/knowledge/${id}`, data)
}

/** B25 删除知识点 */
export function adminDeleteKnowledge(id: number): Promise<null> {
  return httpDelete(`${BASE}/admin/knowledge/${id}`)
}

/** B26 新建标签 */
export function adminCreateTag(data: TagSaveReq): Promise<{ id: number }> {
  return httpPost(`${BASE}/admin/tags`, data)
}

/** B26 更新标签 */
export function adminUpdateTag(id: number, data: TagSaveReq): Promise<null> {
  return httpPut(`${BASE}/admin/tags/${id}`, data)
}

/** B26 标签列表 */
export function adminListTags(params: { type?: TagType; position?: string }): Promise<TagVO[]> {
  return httpGet(`${BASE}/admin/tags`, params)
}

/* ---------- 管理端：路线与题单（B27~B30，ADMIN） ---------- */

/** B27 新建路线 */
export function adminCreateRoute(data: RouteSaveReq): Promise<{ id: number }> {
  return httpPost(`${BASE}/admin/routes`, data)
}

/** B27 更新路线 */
export function adminUpdateRoute(id: number, data: RouteSaveReq): Promise<null> {
  return httpPut(`${BASE}/admin/routes/${id}`, data)
}

/** B27 路线上下线 */
export function adminSetRouteStatus(id: number, status: 0 | 1): Promise<null> {
  return httpPut(`${BASE}/admin/routes/${id}/status`, undefined, { status })
}

/** B28 新建阶段 */
export function adminCreateRouteStage(routeId: number, data: RouteStageSaveReq): Promise<{ id: number }> {
  return httpPost(`${BASE}/admin/routes/${routeId}/stages`, data)
}

/** B28 更新阶段 */
export function adminUpdateRouteStage(stageId: number, data: RouteStageSaveReq): Promise<null> {
  return httpPut(`${BASE}/admin/routes/stages/${stageId}`, data)
}

/** B28 删除阶段 */
export function adminDeleteRouteStage(stageId: number): Promise<null> {
  return httpDelete(`${BASE}/admin/routes/stages/${stageId}`)
}

/** B29 阶段批量追加题目 */
export function adminAddStageItems(stageId: number, questionIds: number[]): Promise<{ added: number }> {
  return httpPost(`${BASE}/admin/routes/stages/${stageId}/items`, { questionIds })
}

/** B29 移除阶段题目项 */
export function adminRemoveStageItem(itemId: number): Promise<null> {
  return httpDelete(`${BASE}/admin/routes/stages/items/${itemId}`)
}

/** B30 新建题单 */
export function adminCreateCollection(data: CollectionSaveReq): Promise<{ id: number }> {
  return httpPost(`${BASE}/admin/collections`, data)
}

/** B30 更新题单 */
export function adminUpdateCollection(id: number, data: CollectionSaveReq): Promise<null> {
  return httpPut(`${BASE}/admin/collections/${id}`, data)
}

/** B30 题单上下线 */
export function adminSetCollectionStatus(id: number, status: 0 | 1): Promise<null> {
  return httpPut(`${BASE}/admin/collections/${id}/status`, undefined, { status })
}

/** B30 题单追加题目 */
export function adminAddCollectionItems(collectionId: number, questionIds: number[]): Promise<{ added: number }> {
  return httpPost(`${BASE}/admin/collections/${collectionId}/items`, { questionIds })
}

/** B30 移除题单题目项 */
export function adminRemoveCollectionItem(itemId: number): Promise<null> {
  return httpDelete(`${BASE}/admin/collections/items/${itemId}`)
}

/** 导出类型便于页面复用（HttpRequestConfig 透传） */
export type { HttpRequestConfig }
