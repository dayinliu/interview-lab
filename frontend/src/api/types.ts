/**
 * 全量 API 类型（严格对齐 docs/v2/05-API契约设计.md）
 * 字段名与 05 契约逐字段一致（03 §8 评审机械核对项）。
 */

/* ================= 通用 ================= */

/** 分页参数（03 §3：page 从 1 起，size 默认 20、最大 100） */
export interface PageQuery {
  page?: number
  size?: number
}

/** 分页响应固定结构（03 §3.1） */
export interface PageResult<T> {
  list: T[]
  total: number
  page: number
  size: number
}

/** 难度：1 简单 / 2 中等 / 3 困难 */
export type Difficulty = 1 | 2 | 3

/** 频度：1 拓展 / 2 常考 / 3 高频 */
export type Frequency = 1 | 2 | 3

/** 学习状态：0 未学 / 1 已掌握(已学) / 2 待复习 */
export type LearnStatus = 0 | 1 | 2

/* ================= 账号（5.4.1） ================= */

export interface UserInfo {
  id: number
  username: string
  nickname: string
  role: 'USER' | 'ADMIN'
  avatar?: string
  /** A5 扩展字段 */
  createdAt?: string
  lastLoginAt?: string
  /** 01 §4：目标岗位（前端本地维护偏好） */
  targetPosition?: string
}

/** A2 登录响应 */
export interface LoginResult {
  accessToken: string
  refreshToken: string
  expiresIn: number
  user: Pick<UserInfo, 'id' | 'username' | 'nickname' | 'role' | 'avatar'>
}

/** A3 刷新响应（refreshToken 预留轮换字段：后端下发时同步替换） */
export interface RefreshResult {
  accessToken: string
  expiresIn: number
  refreshToken?: string
}

/** A12 管理端用户 VO */
export interface UserAdminVO {
  id: number
  username: string
  nickname: string
  role: 'USER' | 'ADMIN'
  status: 0 | 1
  createdAt: string
  lastLoginAt?: string
}

/* A10 微信扫码状态机 */
export type WechatState = 'WAITING' | 'SCANNED' | 'CONFIRMED' | 'EXPIRED'

/* ================= 题库（5.4.2） ================= */

/** B1 岗位 VO */
export interface PositionVO {
  id: number
  code: string
  name: string
  icon?: string
  description?: string
  questionCount: number
  questionTarget: number
  /** 1 上线 / 0 预留（test/ops 灰态） */
  status: 0 | 1
}

/** B2 分类 VO */
export interface CategoryVO {
  id: number
  slug: string
  name: string
  icon?: string
  description?: string
  questionCount: number
  questionTarget: number
}

/** B3 知识点树节点 */
export interface KnowledgeNodeVO {
  id: number
  slug: string
  name: string
  level: number
  questionCount: number
  targetCount: number
  children: KnowledgeNodeVO[]
}

/** B4/B6/B7 题目列表项（匿名/登录同构，均无答案字段） */
export interface QuestionBrief {
  id: number
  title: string
  difficulty: Difficulty
  frequency: Frequency
  tags: string[]
  enterpriseTags: string[]
  positionCode: string
  categorySlug: string
  knowledgeSlug: string
  viewCount: number
}

/** L1 按学习状态过滤题目列表项（含 learnStatus） */
export interface QuestionLearnItem extends QuestionBrief {
  learnStatus?: LearnStatus
}

/** B5 题目详情（9 维分层题解，07 §2） */
export interface QuestionDetail extends QuestionBrief {
  stem: string
  /** ② 面试速答 ≤200 字 */
  quickAnswer: string
  /** ③ 深度解析 */
  deepAnalysis: string
  /** ④ 实战案例 */
  caseStudy?: string
  /** ⑤ 代码示例 Markdown */
  codeExample?: string
  /** ⑥ 常见误区 */
  pitfalls?: string
  /** ⑦ 面试官追问 1~5 条 */
  followUps: FollowUp[]
  /** ⑧ 版本差异 */
  versionDiff?: string
  /** ⑨ 关联知识 */
  related: RelatedQuestion[]
  categoryId: number
}

export interface FollowUp {
  question: string
  hint: string
}

export interface RelatedQuestion {
  id: number
  name: string
  slug: string
}

/** B12 管理端题目列表 VO */
export interface QuestionAdminVO {
  id: number
  title: string
  categorySlug: string
  knowledgeSlug: string
  difficulty: Difficulty
  frequency: Frequency
  /** 质检状态 0 未检 / 1 通过 / 2 有问题 */
  qcStatus: 0 | 1 | 2
  /** 0 草稿 / 1 上架 / 2 待上架(下架) */
  status: 0 | 1 | 2
  qualityScore: number
  updatedAt: string
}

/** B13 管理端题目编辑详情（对齐后端 QuestionAdminDetailVO） */
export interface QuestionEditVO {
  id: number
  positionCode: string
  categorySlug: string
  knowledgeSlug?: string
  title: string
  stem?: string
  quickAnswer?: string
  deepAnalysis?: string
  caseStudy?: string
  codeExample?: string
  pitfalls?: string
  followUps?: FollowUp[]
  versionDiff?: string
  relatedKnowledge?: string[]
  difficulty: Difficulty
  frequency: Frequency
  tags?: string[]
  enterpriseTags?: string[]
  qcStatus: 0 | 1 | 2
  qualityScore: number
  status?: 0 | 1 | 2
  viewCount?: number
  sortOrder?: number
  createdAt?: string
  updatedAt?: string
}

/* ---------- 管理端写请求 DTO（严格对齐后端 *SaveReq，禁止用 Partial<VO>） ---------- */

/** B14/B15 题目创建/编辑（QuestionSaveReq） */
export interface QuestionSaveReq {
  position: string
  categorySlug: string
  knowledgeSlug?: string
  title: string
  stem?: string
  quickAnswer: string
  deepAnalysis: string
  caseStudy?: string
  codeExample?: string
  pitfalls?: string
  followUps?: FollowUp[]
  versionDiff?: string
  relatedKnowledge?: string[]
  difficulty: Difficulty
  frequency: Frequency
  tags?: string[]
  enterpriseTags?: string[]
  sortOrder?: number
}

/** B23 岗位创建/编辑（PositionSaveReq） */
export interface PositionSaveReq {
  code: string
  name: string
  icon?: string
  description?: string
  questionTarget?: number
  sortOrder?: number
}

/** B24 分类创建/编辑（CategorySaveReq） */
export interface CategorySaveReq {
  positionId: number
  name: string
  slug: string
  icon?: string
  description?: string
  questionTarget?: number
  sortOrder?: number
}

/** B25 知识点创建/编辑（KnowledgeSaveReq） */
export interface KnowledgeSaveReq {
  positionId: number
  categoryId: number
  parentId?: number
  name: string
  slug: string
  targetCount?: number
  sortOrder?: number
}

export type TagType = 'enterprise' | 'topic'

/** B26 标签创建/编辑（TagSaveReq） */
export interface TagSaveReq {
  positionId: number
  name: string
  type: TagType
  sortOrder?: number
}

/** B27 路线创建/编辑（RouteSaveReq） */
export interface RouteSaveReq {
  positionId: number
  name: string
  slug: string
  description?: string
  level?: number
  estDays?: number
  cover?: string
  sortOrder?: number
}

/** B28 阶段创建/编辑（RouteStageSaveReq） */
export interface RouteStageSaveReq {
  name: string
  description?: string
  goal?: string
  sortOrder?: number
}

/** B30 题单创建/编辑（CollectionSaveReq） */
export interface CollectionSaveReq {
  positionId: number
  name: string
  slug: string
  description?: string
  sortOrder?: number
}

/** B18 批量导入结果 */
export interface ImportResult {
  batchId: number
  fileCount: number
  inserted: number
  updated: number
  skipped: number
  errors: ImportLineError[]
}

export interface ImportLineError {
  line: number
  code: string
  message: string
}

/** B19/B20 导入批次 VO */
export interface ImportBatchVO {
  id: number
  fileName: string
  positionCode: string
  totalCount: number
  insertCount: number
  updateCount: number
  skipCount: number
  errorCount: number
  dryRun: boolean
  /** 0 处理中 / 1 完成 / 2 失败 */
  status: number
  createdAt: string
}

export type ImportErrorItem = ImportLineError

/** B20 批次详情（B19 字段 + errorReport） */
export interface ImportBatchDetailVO extends ImportBatchVO {
  errorReport?: ImportErrorItem[]
}

/** B21 质检问题 VO */
export interface QcIssueVO {
  id: number
  questionId: number
  ruleCode: string
  severity: number
  detail: string
  status: 0 | 1 | 2
  createdAt: string
}

/** B26 标签 VO（后端 TagVO：id/name/type/hotCount/status，不含 positionCode） */
export interface TagVO {
  id: number
  name: string
  /** enterprise 企业高频 / topic 主题标签 */
  type: TagType
  hotCount?: number
  status?: 0 | 1
  positionCode?: string
}

/** B8 路线 VO */
export interface RouteVO {
  id: number
  slug: string
  name: string
  description?: string
  level: number
  estDays: number
  stageCount: number
  questionCount: number
}

/** B9 路线详情 */
export interface RouteDetailVO {
  route: RouteVO
  stages: RouteStageVO[]
}

export interface RouteStageVO {
  id: number
  name: string
  goal?: string
  items: QuestionBrief[]
}

/** B10 题单 VO */
export interface CollectionVO {
  id: number
  slug: string
  name: string
  description?: string
  questionCount: number
}

/** B11 题单详情 */
export interface CollectionDetailVO {
  collection: CollectionVO
  items: QuestionBrief[]
}

/* ================= 学习（5.4.3 / 5.4.4） ================= */

/** L2 收藏 VO */
export interface FavoriteVO {
  questionId: number
  title: string
  difficulty: Difficulty
  positionCode: string
  favoritedAt: string
}

/** L5 学习记录 VO */
export interface RecordVO {
  questionId: number
  title: string
  difficulty: Difficulty
  positionCode: string
  status: LearnStatus
  readCount: number
  lastReadAt?: string
}

/** L8 错题 VO */
export interface WrongVO {
  questionId: number
  title: string
  difficulty: Difficulty
  wrongCount: number
  wrongAt: string
  resolved: 0 | 1
}

/** L11 笔记列表 VO（后端返回 content 全文，excerpt 兼容兜底） */
export interface NoteVO {
  questionId: number
  title: string
  positionCode?: string
  content?: string
  updatedAt: string
  excerpt?: string
}

/** L11 单题笔记 */
export interface NoteDetailVO {
  noteId: number
  content: string
  updatedAt: string
}

/** L14 SRS 今日队列 */
export interface ReviewTodayVO {
  dueCount: number
  items: ReviewItem[]
}

export interface ReviewItem {
  questionId: number
  title: string
  difficulty: Difficulty
  /** SRS 阶段 1~7 */
  stage: number
  lastReviewedAt?: string
}

/** L15 复习评分结果 */
export interface ReviewGradeResult {
  stage: number
  nextReviewAt: string
  graduated: boolean
}

/** L16 学习数据仪表盘（P1 图表数据源，前端不二次计算） */
export interface LearningDashboardVO {
  totalLearned: number
  reviewingCount: number
  wrongOpen: number
  favoriteCount: number
  noteCount: number
  streakDays: number
  /** 近 90 天热力图 */
  heatmap: HeatmapPoint[]
  /** 近 30 天趋势 */
  trend: TrendPoint[]
  /** 分类掌握度雷达 */
  categoryRadar: CategoryRadarPoint[]
}

export interface HeatmapPoint {
  date: string
  count: number
}

export interface TrendPoint {
  date: string
  learned: number
  reviews: number
}

export interface CategoryRadarPoint {
  categoryId: number
  categoryName: string
  masterRate: number
}

/** L17 弱项分类项（后端字段为 name，非 L16 的 categoryName；masterRate 为 0~100 百分制） */
export interface WeakCategoryItem {
  categoryId: number
  name: string
  masterRate: number
}

/** L17 工作台聚合（修复 1.0 D6） */
export interface WorkbenchVO {
  continueQuestion: { questionId: number; title: string } | null
  todayReview: { dueCount: number }
  weakCategories: WeakCategoryItem[]
  recentFavorites: FavoriteVO[]
  routeProgress: RouteProgressBrief[]
  streakDays: number
  totalLearned: number
}

export interface RouteProgressBrief {
  routeId: number
  name: string
  doneRate: number
}

/** L20 题目个人学习态（与 B5 并行请求） */
export interface QuestionLearnStateVO {
  status: LearnStatus
  readCount: number
  favorited: boolean
  inWrongBook: boolean
  hasNote: boolean
}

/** R1 路线进度 */
export interface RouteProgressVO {
  routeId: number
  doneCount: number
  total: number
  stages: { stageId: number; doneCount: number; total: number }[]
}

/* ================= 考试（5.4.5） ================= */

/** E10 组卷模式（后端仅支持 RANDOM / CUSTOM，均按 config.items 抽样） */
export type PaperMode = 'RANDOM' | 'CUSTOM'

/** E1 试卷 VO */
export interface PaperVO {
  id: number
  name: string
  mode: PaperMode
  totalCount: number
  durationMin: number
  positionCode: string
}

/** E12 管理端试卷列表项（PaperAdminVO） */
export interface PaperAdminVO {
  id: number
  name: string
  mode: PaperMode
  positionCode: string
  totalCount: number
  durationMin: number
  /** 1 上架 / 0 下架 */
  status: 0 | 1
  createdAt: string
}

/** E2 开考响应 */
export interface AttemptStartVO {
  attemptId: number
  durationMin: number
  questions: AttemptQuestion[]
}

export interface AttemptQuestion {
  questionId: number
  sortOrder: number
  title: string
  difficulty: Difficulty
}

export type AttemptStatus = 'ONGOING' | 'SUBMITTED' | 'ABANDONED'

/** E3 考试详情 */
export interface AttemptDetailVO {
  attempt: {
    id: number
    status: AttemptStatus
    score?: number
    durationMin: number
    startAt: string
    submitAt?: string
  }
  questions: AttemptQuestionFull[]
}

export interface AttemptQuestionFull {
  questionId: number
  title: string
  difficulty: Difficulty
  /** E3 后端不返回 sortOrder（后端已按 sort_order 排好序返回），E2 才有 */
  sortOrder?: number
  content: string
  selfRating?: 0 | 1 | 2
}

/** E6 交卷结果 */
export interface AttemptSubmitVO {
  attemptId: number
  score: number
  ratedCount: number
  unratedCount: number
}

/** E8 成绩报告 */
export interface AttemptReportVO {
  score: number
  byCategory: { categoryId: number; categoryName: string; rate: number }[]
  items: { questionId: number; title: string; selfRating?: 0 | 1 | 2 }[]
}

/** E9 考试历史 */
export interface AttemptBriefVO {
  id: number
  paperName: string
  status: AttemptStatus
  score?: number
  questionCount: number
  startAt: string
  submitAt?: string
}

/** E10 组卷配置 */
export interface PaperConfig {
  durationMin: number
  items: { categoryId?: number; difficulty?: Difficulty; count: number }[]
}

/* ================= AI（5.4.6） ================= */

/** I1 模型信息 */
export interface AiModelVO {
  model: string
  configured: boolean
}

/** I2 配额 */
export interface AiQuotaVO {
  chat: { used: number; limit: number }
  interview: { used: number; limit: number }
}

export type AiSessionType = 'CHAT' | 'INTERVIEW'

/** I3 会话 VO */
export interface AiSessionVO {
  id: number
  type: AiSessionType
  title: string
  questionId?: number
  updatedAt: string
}

/** I5 消息 VO */
export interface AiMessageVO {
  id: number
  role: 'user' | 'assistant'
  content: string
  createdAt: string
}

/** I7 chat 同步响应 */
export interface AiChatResult {
  sessionId: number
  content: string
  chatUsed: number
}

/** I7 stream done 事件载荷 */
export interface AiStreamDone {
  sessionId: number
  messageId: number
  chatUsed: number
}

/** I9 interview start done 事件载荷 */
export interface InterviewStartDone {
  sessionId: number
  interviewId: number
  rounds: number
  firstQuestion: string
}

/** I10 interview reply done 事件载荷 */
export interface InterviewReplyDone {
  round: number
  finished: boolean
  nextQuestion?: string
}

/** I12 面试报告（status=SCORING 时前端轮询至 DONE） */
export interface InterviewReportVO {
  status: 'SCORING' | 'DONE'
  scores?: {
    dimensions: { name: string; score: number; comment?: string }[]
    overall: number
  }
  summary?: string
}

/* ================= 管理运营（5.4.7） ================= */

/** O1 驾驶舱总览（六卡指标） */
export interface AdminOverviewVO {
  users: { total: number; newToday: number }
  bank: { total: number; byPosition: Record<string, number>; pendingQc: number }
  learning: { activeUsers7d: number; learnedTotal: number }
  exam: { attemptTotal: number; todayAttempts: number }
  ai: { todayCalls: number }
  qc: { blocking: number }
}

/** O2 驾驶舱趋势点 */
export interface AdminTrendPoint {
  date: string
  newUsers: number
  newQuestions: number
  learnOps: number
  aiCalls: number
  examAttempts: number
}

/** O3 待办项 */
export interface AdminTodoVO {
  type: 'QC_BLOCKING' | 'IMPORT_FAILED' | 'DRAFT_PENDING'
  count: number
}

/** O4 审计日志 */
export interface AuditLogVO {
  id: number
  actorName: string
  service: string
  action: string
  targetType: string
  targetId?: string
  detail?: string
  ip?: string
  createdAt: string
}

/** O5 系统配置 */
export interface ConfigVO {
  configKey: string
  configValue: string
  description?: string
  updatedAt: string
}
