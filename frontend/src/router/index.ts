/**
 * 路由表：22 个用户端路由 + 11 个管理端路由（懒加载）
 * meta 约定：{ title, requiresAuth?, requiresAdmin? }
 * 守卫：requiresAuth 未登录 → /login?redirect=...；管理端需登录且 ADMIN（网关后端仍强制校验）
 * 全部业务页面与 Layout 壳均使用动态 import 懒加载；守卫统一按 to.matched meta 判定。
 */
import { createRouter, createWebHistory, type RouteLocationNormalized, type RouteRecordRaw } from 'vue-router'
import { useAuthStore } from '@/stores/auth'
import { resolveSafeRedirect } from '@/utils/redirect'

declare module 'vue-router' {
  interface RouteMeta {
    title: string
    requiresAuth?: boolean
    requiresAdmin?: boolean
  }
}

/* ================= 用户端（22 条路由，UserLayout 壳） ================= */
/* 登录页独立于布局壳（无顶部导航）；其余 21 条为 UserLayout children。 */

const userChildRoutes: RouteRecordRaw[] = [
  // U4 多岗位工作台
  {
    path: '',
    name: 'workbench',
    component: () => import('@/views/user/WorkbenchView.vue'),
    meta: { title: '工作台', requiresAuth: true },
  },
  // U3 个人资料 / 改密
  {
    path: 'profile',
    name: 'profile',
    component: () => import('@/views/user/ProfileView.vue'),
    meta: { title: '个人资料', requiresAuth: true },
  },
  // U5/U6/U20 题库中心（多维筛选 / 全文搜索 / 企业高频标签）
  {
    path: 'bank',
    name: 'bank',
    component: () => import('@/views/user/BankView.vue'),
    meta: { title: '题库中心' },
  },
  // U7 题目详情三栏页
  {
    path: 'question/:id',
    name: 'question-detail',
    component: () => import('@/views/user/QuestionDetailView.vue'),
    meta: { title: '题目详情', requiresAuth: true },
  },
  // U8 随机抽题刷题
  {
    path: 'drill',
    name: 'drill',
    component: () => import('@/views/user/DrillView.vue'),
    meta: { title: '随机刷题', requiresAuth: true },
  },
  // U9 收藏
  {
    path: 'favorites',
    name: 'favorites',
    component: () => import('@/views/user/FavoritesView.vue'),
    meta: { title: '我的收藏', requiresAuth: true },
  },
  // U10 学习进度
  {
    path: 'records',
    name: 'records',
    component: () => import('@/views/user/RecordsView.vue'),
    meta: { title: '学习进度', requiresAuth: true },
  },
  // U11 错题本
  {
    path: 'wrong',
    name: 'wrong',
    component: () => import('@/views/user/WrongView.vue'),
    meta: { title: '错题本', requiresAuth: true },
  },
  // U12 题目笔记
  {
    path: 'notes',
    name: 'notes',
    component: () => import('@/views/user/NotesView.vue'),
    meta: { title: '我的笔记', requiresAuth: true },
  },
  // U13 SRS 间隔复习
  {
    path: 'review',
    name: 'review',
    component: () => import('@/views/user/ReviewView.vue'),
    meta: { title: '今日复习', requiresAuth: true },
  },
  // U14 学习数据图表
  {
    path: 'analytics',
    name: 'analytics',
    component: () => import('@/views/user/AnalyticsView.vue'),
    meta: { title: '学习数据', requiresAuth: true },
  },
  // U15 学习路线
  {
    path: 'routes',
    name: 'routes',
    component: () => import('@/views/user/RoutesView.vue'),
    meta: { title: '学习路线' },
  },
  {
    path: 'routes/:slug',
    name: 'route-detail',
    component: () => import('@/views/user/RouteDetailView.vue'),
    meta: { title: '路线详情' },
  },
  // U15 专题题单
  {
    path: 'collections',
    name: 'collections',
    component: () => import('@/views/user/CollectionsView.vue'),
    meta: { title: '专题题单' },
  },
  {
    path: 'collections/:slug',
    name: 'collection-detail',
    component: () => import('@/views/user/CollectionDetailView.vue'),
    meta: { title: '题单详情' },
  },
  // U16 模拟考试：列表 / 答题 / 报告
  {
    path: 'exam',
    name: 'exam',
    component: () => import('@/views/user/ExamListView.vue'),
    meta: { title: '模拟考试', requiresAuth: true },
  },
  {
    path: 'exam/attempt/:attemptId',
    name: 'exam-run',
    component: () => import('@/views/user/ExamRunView.vue'),
    meta: { title: '考试进行中', requiresAuth: true },
  },
  {
    path: 'exam/report/:attemptId',
    name: 'exam-report',
    component: () => import('@/views/user/ExamReportView.vue'),
    meta: { title: '成绩报告', requiresAuth: true },
  },
  // U17/U19 AI 助教（含配额展示）
  {
    path: 'ai',
    name: 'ai',
    component: () => import('@/views/user/AiChatView.vue'),
    meta: { title: 'AI 助教', requiresAuth: true },
  },
  // U18 AI 模拟面试：配置 / 会话（进行与报告）
  {
    path: 'interview',
    name: 'interview',
    component: () => import('@/views/user/InterviewView.vue'),
    meta: { title: 'AI 模拟面试', requiresAuth: true },
  },
  {
    path: 'interview/:sessionId',
    name: 'interview-session',
    component: () => import('@/views/user/InterviewSessionView.vue'),
    meta: { title: '面试会话', requiresAuth: true },
  },
]

/* ================= 管理端（A1~A11，ADMIN，AdminLayout 壳） ================= */

const adminRoutes: RouteRecordRaw = {
  path: '/admin',
  component: () => import('@/layouts/AdminLayout.vue'),
  meta: { title: '管理端', requiresAuth: true, requiresAdmin: true },
  children: [
    { path: '', redirect: '/admin/dashboard' },
    // A1 驾驶舱
    { path: 'dashboard', name: 'admin-dashboard', component: () => import('@/views/admin/DashboardAdminView.vue'), meta: { title: '驾驶舱', requiresAdmin: true } },
    // A2 题目管理
    { path: 'questions', name: 'admin-questions', component: () => import('@/views/admin/QuestionsAdminView.vue'), meta: { title: '题目管理', requiresAdmin: true } },
    // A3 双栏 Markdown 编辑器
    { path: 'questions/editor/:id?', name: 'admin-question-editor', component: () => import('@/views/admin/QuestionEditorAdminView.vue'), meta: { title: '题目编辑器', requiresAdmin: true } },
    // A4 批量导入
    { path: 'import', name: 'admin-import', component: () => import('@/views/admin/ImportAdminView.vue'), meta: { title: '批量导入', requiresAdmin: true } },
    // A5 质检工作台
    { path: 'qc', name: 'admin-qc', component: () => import('@/views/admin/QcAdminView.vue'), meta: { title: '质检工作台', requiresAdmin: true } },
    // A6 体系管理（岗位/分类/知识点/标签）
    { path: 'taxonomy', name: 'admin-taxonomy', component: () => import('@/views/admin/TaxonomyAdminView.vue'), meta: { title: '体系管理', requiresAdmin: true } },
    // A7 路线与题单管理
    { path: 'routes', name: 'admin-routes', component: () => import('@/views/admin/RoutesAdminView.vue'), meta: { title: '路线与题单', requiresAdmin: true } },
    // A8 试卷管理
    { path: 'exams', name: 'admin-exams', component: () => import('@/views/admin/ExamsAdminView.vue'), meta: { title: '试卷管理', requiresAdmin: true } },
    // A9 用户管理
    { path: 'users', name: 'admin-users', component: () => import('@/views/admin/UsersAdminView.vue'), meta: { title: '用户管理', requiresAdmin: true } },
    // A10 AI 配额与系统设置
    { path: 'settings', name: 'admin-settings', component: () => import('@/views/admin/SettingsAdminView.vue'), meta: { title: '系统设置', requiresAdmin: true } },
    // A11 审计日志
    { path: 'audit', name: 'admin-audit', component: () => import('@/views/admin/AuditAdminView.vue'), meta: { title: '审计日志', requiresAdmin: true } },
  ],
}

const router = createRouter({
  history: createWebHistory(),
  routes: [
    // 登录（独立壳）
    { path: '/login', name: 'login', component: () => import('@/views/user/LoginView.vue'), meta: { title: '登录' } },
    // 用户端布局壳
    { path: '/', component: () => import('@/layouts/UserLayout.vue'), children: userChildRoutes },
    // 管理端布局壳
    adminRoutes,
    // 404
    { path: '/:pathMatch(.*)*', name: 'not-found', component: () => import('@/views/NotFoundView.vue'), meta: { title: '页面不存在' } },
  ],
  scrollBehavior: () => ({ top: 0 }),
})

/* ================= 导航守卫 ================= */

export function authGuard(to: RouteLocationNormalized): boolean | { path: string; query?: Record<string, string> } {
  const auth = useAuthStore()
  const requiresAdmin = to.matched.some((r) => r.meta.requiresAdmin)
  const requiresAuth = requiresAdmin || to.matched.some((r) => r.meta.requiresAuth)

  if (requiresAuth && !auth.isLoggedIn) {
    return { path: '/login', query: { redirect: resolveSafeRedirect(to.fullPath) } }
  }
  if (requiresAdmin && !auth.isAdmin) {
    return { path: '/' }
  }
  return true
}

router.beforeEach(authGuard)

router.afterEach((to) => {
  const title = to.meta.title ? `${to.meta.title} · 面试修炼场 v2` : '面试修炼场 v2'
  document.title = title
})

export default router
