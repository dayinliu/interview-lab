<script setup lang="ts">
/**
 * U4 多岗位学习工作台（L17 聚合 + L5 最近记录）
 * 六卡片：① 继续学习 hero ② 今日复习待办 ③ 快捷入口 ④ 最近学习记录 ⑤ 推荐路线 ⑥ 掌握度概览
 * 外加连续学习/累计进度指标条与最近收藏，宽屏 1366/1440/1920 栅格自适应。
 */
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { listRecords, workbench } from '@/api/learning'
import type { RecordVO, WorkbenchVO } from '@/api/types'
import EmptyState from '@/components/EmptyState.vue'
import { useAuthStore } from '@/stores/auth'
import { usePositionStore } from '@/stores/position'

const router = useRouter()
const auth = useAuthStore()
const pos = usePositionStore()

const loading = ref(true)
const error = ref('')
const wb = ref<WorkbenchVO | null>(null)
const recentRecords = ref<RecordVO[]>([])

const QUICK_ENTRIES: { path: string; icon: string; label: string; desc: string }[] = [
  { path: '/bank', icon: '📚', label: '题库中心', desc: '多维筛选刷题' },
  { path: '/drill', icon: '🎲', label: '随机刷题', desc: '沉浸式练习' },
  { path: '/review', icon: '⟳', label: '今日复习', desc: 'SRS 间隔记忆' },
  { path: '/exam', icon: '📝', label: '模拟考试', desc: '自评制组卷' },
  { path: '/ai', icon: '🤖', label: 'AI 助教', desc: '流式追问' },
  { path: '/interview', icon: '🎤', label: '模拟面试', desc: 'AI 多轮评分' },
]

const masteryRows = computed(() => (wb.value?.weakCategories ?? []).slice(0, 5))

function masteryCls(rate: number): string {
  if (rate >= 80) return 'v2-progress success'
  if (rate >= 55) return 'v2-progress warning'
  return 'v2-progress'
}

function clampPct(rate: number): number {
  return Math.max(0, Math.min(100, Math.round(rate)))
}

async function load(): Promise<void> {
  loading.value = true
  error.value = ''
  try {
    const [w, recs] = await Promise.all([
      workbench(),
      listRecords({ page: 1, size: 6 }).catch(() => null),
    ])
    wb.value = w
    if (recs) recentRecords.value = recs.list
  } catch {
    error.value = '工作台数据加载失败，请稍后重试'
  } finally {
    loading.value = false
  }
}

function go(path: string): void {
  void router.push(path)
}

function goQuestion(id: number): void {
  void router.push({ name: 'question-detail', params: { id } })
}

const diffLabel = (d: number): string => (d === 1 ? '简单' : d === 2 ? '中等' : '困难')
const statusLabel = (s: number): string => (s === 1 ? '已掌握' : s === 2 ? '待复习' : '未学')

function fmtTime(iso?: string): string {
  if (!iso) return '—'
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return iso
  const p = (n: number): string => String(n).padStart(2, '0')
  return `${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`
}

onMounted(() => {
  void pos.fetchPositions()
  void load()
})
</script>

<template>
  <div class="wb-page">
    <!-- 错误态 -->
    <div v-if="error" class="v2-card v2-card-pad error-box">
      <p class="muted">{{ error }}</p>
      <el-button size="small" type="primary" plain @click="load">重试</el-button>
    </div>

    <!-- 加载骨架 -->
    <template v-else-if="loading">
      <div class="wb-hero">
        <div class="v2-card wb-continue"><div class="v2-skeleton sk-hero" /><div class="v2-skeleton sk-line" /></div>
        <div class="v2-card v2-card-pad"><div class="v2-skeleton sk-hero" /><div class="v2-skeleton sk-line" /></div>
      </div>
      <div class="wb-stats">
        <div v-for="i in 4" :key="i" class="v2-card stat-tile"><div class="v2-skeleton sk-line" /><div class="v2-skeleton sk-num" /></div>
      </div>
    </template>

    <template v-else-if="wb">
      <!-- ===== Hero 行：继续学习 + 今日复习待办 ===== -->
      <div class="wb-hero">
        <!-- ① 继续学习 -->
        <div class="v2-card wb-continue" role="button" tabindex="0" @click="wb.continueQuestion ? goQuestion(wb.continueQuestion.questionId) : go('/bank')" @keyup.enter="wb.continueQuestion ? goQuestion(wb.continueQuestion.questionId) : go('/bank')">
          <template v-if="wb.continueQuestion">
            <p class="ct">上次学到</p>
            <h2 class="cq-title">{{ wb.continueQuestion.title }}</h2>
            <p class="p">接着上次的进度，把这道题吃透</p>
            <span class="cq-btn">继续学习 →</span>
          </template>
          <template v-else>
            <p class="ct">{{ auth.nickname ? `${auth.nickname}，欢迎回来` : '欢迎回来' }}</p>
            <h2 class="cq-title">今天从哪道题开始？</h2>
            <p class="p">还没有学习记录，去题库挑一道感兴趣的题目开始吧</p>
            <span class="cq-btn">去题库逛逛 →</span>
          </template>
        </div>

        <!-- ② 今日复习待办 -->
        <div class="v2-card v2-card-pad review-card">
          <div class="row-between" style="margin-bottom: var(--v2-space-4)">
            <h3 class="card-t">今日复习待办</h3>
            <el-button size="small" type="primary" plain @click="go('/review')">去复习</el-button>
          </div>
          <p class="review-num" :class="{ 'is-zero': !wb.todayReview.dueCount }">
            {{ wb.todayReview.dueCount }} <span class="review-unit">题到期</span>
          </p>
          <p class="muted small" style="margin-top: var(--v2-space-2)">
            {{ wb.todayReview.dueCount ? '按 SRS 间隔记忆安排，先复习再刷新题效率更高' : '今日暂无到期复习，保持节奏' }}
          </p>
        </div>
      </div>

      <!-- ===== 指标条：连续学习 / 累计进度 / 待复习 / 收藏 ===== -->
      <div class="wb-stats xxl-cols-4">
        <div class="v2-card stat-tile">
          <p class="lb">连续学习</p>
          <p class="num">{{ wb.streakDays }} <span class="num-unit">天</span></p>
          <p class="sub">{{ wb.streakDays > 0 ? '🔥 别断了节奏，今天再学一题' : '今天学一题，点燃第一天的火苗' }}</p>
        </div>
        <div class="v2-card stat-tile">
          <p class="lb">累计已学</p>
          <p class="num">{{ wb.totalLearned }} <span class="num-unit">题</span></p>
          <p class="sub">学习进度页可按状态筛选回顾</p>
        </div>
        <div class="v2-card stat-tile">
          <p class="lb">待复习</p>
          <p class="num" :class="wb.todayReview.dueCount ? 'c-warning' : ''">{{ wb.todayReview.dueCount }} <span class="num-unit">题</span></p>
          <p class="sub">到期题目进入今日复习队列</p>
        </div>
        <div class="v2-card stat-tile">
          <p class="lb">最近收藏</p>
          <p class="num">{{ wb.recentFavorites.length }} <span class="num-unit">条</span></p>
          <p class="sub">
            <button type="button" class="link-btn" @click="go('/favorites')">查看全部收藏 →</button>
          </p>
        </div>
      </div>

      <!-- ===== 三卡行：快捷入口 / 掌握度概览 / 推荐路线 ===== -->
      <div class="grid wb-grid3">
        <!-- ③ 快捷入口 -->
        <div class="v2-card">
          <div class="v2-card-hd"><h3>快捷入口</h3></div>
          <div class="quick-grid">
            <button v-for="q in QUICK_ENTRIES" :key="q.path" type="button" class="quick-item" @click="go(q.path)">
              <span class="q-ico" aria-hidden="true">{{ q.icon }}</span>
              <span class="q-label">{{ q.label }}</span>
              <span class="tiny muted">{{ q.desc }}</span>
            </button>
          </div>
        </div>

        <!-- ⑥ 掌握度概览 -->
        <div class="v2-card">
          <div class="v2-card-hd">
            <h3>掌握度概览</h3>
            <el-button text size="small" type="primary" @click="go('/analytics')">查看全部 →</el-button>
          </div>
          <div class="card-bd">
            <template v-if="masteryRows.length">
              <div v-for="c in masteryRows" :key="c.categoryId" class="mini-item">
                <span class="v2-tag" :class="c.masterRate >= 80 ? 'v2-tag-success' : c.masterRate >= 55 ? 'v2-tag-warning' : 'v2-tag-danger'">
                  {{ clampPct(c.masterRate) }}%
                </span>
                <span class="flex1 truncate mi-label">{{ c.name }}</span>
                <div class="v2-progress mi-bar" :class="masteryCls(c.masterRate)">
                  <i :style="{ width: `${clampPct(c.masterRate)}%` }" />
                </div>
              </div>
              <p class="tiny muted" style="margin-top: var(--v2-space-3)">薄弱分类优先补齐，配合 AI 助教追问攻坚</p>
            </template>
            <EmptyState v-else description="学几道题后这里会给出分类掌握度" glyph="📈" />
          </div>
        </div>

        <!-- ⑤ 推荐路线 -->
        <div class="v2-card">
          <div class="v2-card-hd">
            <h3>我的学习路线</h3>
            <el-button text size="small" type="primary" @click="go('/routes')">管理 →</el-button>
          </div>
          <div class="card-bd">
            <template v-if="wb.routeProgress.length">
              <button
                v-for="r in wb.routeProgress.slice(0, 5)"
                :key="r.routeId"
                type="button"
                class="mini-item mini-btn"
                @click="go('/routes')"
              >
                <span class="flex1 truncate mi-label">{{ r.name }}</span>
                <div class="v2-progress mi-bar" :class="{ success: r.doneRate >= 100 }">
                  <i :style="{ width: `${clampPct(r.doneRate)}%` }" />
                </div>
                <span class="muted tiny mi-num">{{ clampPct(r.doneRate) }}%</span>
              </button>
            </template>
            <EmptyState v-else description="还没有进行中的路线，挑一条官方路线开始" glyph="🧭">
              <template #action>
                <el-button type="primary" plain size="small" @click="go('/routes')">浏览学习路线</el-button>
              </template>
            </EmptyState>
          </div>
        </div>
      </div>

      <!-- ===== 两卡行：最近学习记录 / 最近收藏 ===== -->
      <div class="grid wb-grid2">
        <!-- ④ 最近学习记录 -->
        <div class="v2-card">
          <div class="v2-card-hd">
            <h3>最近学习记录</h3>
            <el-button text size="small" type="primary" @click="go('/records')">全部记录 →</el-button>
          </div>
          <div class="card-bd">
            <template v-if="recentRecords.length">
              <button
                v-for="r in recentRecords"
                :key="r.questionId"
                type="button"
                class="rec-item"
                @click="goQuestion(r.questionId)"
              >
                <span class="flex1 truncate rec-title">{{ r.title }}</span>
                <span class="v2-tag" :class="r.status === 1 ? 'v2-tag-success' : r.status === 2 ? 'v2-tag-warning' : ''">
                  {{ statusLabel(r.status) }}
                </span>
                <span class="tiny muted hide-sm">读过 {{ r.readCount }} 次 · {{ fmtTime(r.lastReadAt) }}</span>
                <span class="v2-tag hide-sm" :class="`diff-${r.difficulty}`">{{ diffLabel(r.difficulty) }}</span>
              </button>
            </template>
            <EmptyState v-else description="还没有学习记录" glyph="📖">
              <template #action>
                <el-button type="primary" plain size="small" @click="go('/bank')">去题库开始第一题</el-button>
              </template>
            </EmptyState>
          </div>
        </div>

        <!-- 最近收藏 -->
        <div class="v2-card">
          <div class="v2-card-hd">
            <h3>最近收藏</h3>
            <el-button text size="small" type="primary" @click="go('/favorites')">全部收藏 →</el-button>
          </div>
          <div class="card-bd">
            <template v-if="wb.recentFavorites.length">
              <button
                v-for="f in wb.recentFavorites.slice(0, 6)"
                :key="f.questionId"
                type="button"
                class="rec-item"
                @click="goQuestion(f.questionId)"
              >
                <span class="fav-star" aria-hidden="true">★</span>
                <span class="flex1 truncate rec-title">{{ f.title }}</span>
                <span class="v2-tag hide-sm" :class="`diff-${f.difficulty}`">{{ diffLabel(f.difficulty) }}</span>
              </button>
            </template>
            <EmptyState v-else description="还没有收藏，看到好题随手标星" glyph="⭐">
              <template #action>
                <el-button type="primary" plain size="small" @click="go('/bank')">进入题库</el-button>
              </template>
            </EmptyState>
          </div>
        </div>
      </div>
    </template>
  </div>
</template>

<style scoped>
.error-box {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--v2-space-4);
}

/* ---------- Hero ---------- */
.wb-hero {
  display: grid;
  grid-template-columns: 1.6fr 1fr;
  gap: var(--v2-space-5);
  margin-bottom: var(--v2-space-5);
}
@media (max-width: 1365px) {
  .wb-hero {
    grid-template-columns: minmax(0, 1fr);
  }
}

.wb-continue {
  padding: var(--v2-space-6);
  display: flex;
  flex-direction: column;
  gap: var(--v2-space-4);
  cursor: pointer;
  background: linear-gradient(135deg, var(--v2-brand) 0%, var(--v2-brand-hover) 100%);
  border: 0;
  color: var(--v2-on-brand);
}
[data-theme='dark'] .wb-continue {
  background: linear-gradient(135deg, var(--v2-brand-weak), var(--v2-bg-subtle));
  color: var(--v2-text-1);
}
.wb-continue .ct {
  font-size: var(--v2-fs-2);
  opacity: 0.85;
}
.wb-continue .cq-title {
  font-size: var(--v2-fs-6);
  font-weight: 700;
  line-height: var(--v2-lh-tight);
}
.wb-continue .p {
  opacity: 0.9;
  font-size: var(--v2-fs-2);
}
.wb-continue .cq-btn {
  align-self: flex-start;
  padding: 8px 18px;
  border-radius: var(--v2-radius-full);
  background: var(--v2-bg-card);
  color: var(--v2-brand);
  font-weight: 600;
  font-size: var(--v2-fs-2);
}
[data-theme='dark'] .wb-continue .cq-btn {
  background: var(--v2-brand);
  color: var(--v2-on-brand);
}

.review-card {
  display: flex;
  flex-direction: column;
}
.card-t {
  font-size: var(--v2-fs-4);
  font-weight: 700;
  color: var(--v2-text-1);
}
.review-num {
  font-size: var(--v2-fs-7);
  font-weight: 700;
  color: var(--v2-warning);
  font-variant-numeric: tabular-nums;
  line-height: var(--v2-lh-tight);
}
.review-num.is-zero {
  color: var(--v2-text-3);
}
.review-unit {
  font-size: var(--v2-fs-3);
  font-weight: 400;
  color: var(--v2-text-3);
}

/* ---------- 指标条 ---------- */
.wb-stats {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: var(--v2-space-5);
  margin-bottom: var(--v2-space-5);
}
@media (max-width: 1365px) {
  .wb-stats {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
@media (max-width: 599px) {
  .wb-stats {
    grid-template-columns: minmax(0, 1fr);
  }
}
.stat-tile {
  padding: var(--v2-space-5);
}
.stat-tile .lb {
  color: var(--v2-text-3);
  font-size: var(--v2-fs-2);
  margin-bottom: var(--v2-space-2);
}
.stat-tile .num {
  font-size: var(--v2-fs-7);
  font-weight: 700;
  color: var(--v2-text-1);
  font-variant-numeric: tabular-nums;
  line-height: var(--v2-lh-tight);
}
.stat-tile .num-unit {
  font-size: var(--v2-fs-4);
  font-weight: 400;
  color: var(--v2-text-3);
}
.stat-tile .sub {
  color: var(--v2-text-3);
  font-size: var(--v2-fs-1);
  margin-top: var(--v2-space-2);
}
.c-warning {
  color: var(--v2-warning);
}
.link-btn {
  border: 0;
  background: transparent;
  padding: 0;
  cursor: pointer;
  color: var(--v2-brand);
  font-size: var(--v2-fs-1);
  font-family: inherit;
}
.link-btn:hover {
  color: var(--v2-brand-hover);
}

/* ---------- 三卡 / 两卡行 ---------- */
.wb-grid3 {
  grid-template-columns: repeat(3, minmax(0, 1fr));
  margin-bottom: var(--v2-space-5);
}
.wb-grid2 {
  grid-template-columns: repeat(2, minmax(0, 1fr));
}
@media (max-width: 1365px) {
  .wb-grid3,
  .wb-grid2 {
    grid-template-columns: minmax(0, 1fr);
  }
}

.card-bd {
  padding: var(--v2-space-3) var(--v2-space-5) var(--v2-space-4);
}

/* 快捷入口 */
.quick-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: var(--v2-space-3);
  padding: var(--v2-space-4);
}
@media (max-width: 599px) {
  .quick-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
.quick-item {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: var(--v2-space-1);
  padding: var(--v2-space-4) var(--v2-space-2);
  border: 1px solid var(--v2-border-2);
  border-radius: var(--v2-radius-md);
  background: var(--v2-bg-card);
  cursor: pointer;
  font-family: inherit;
  transition: border-color 0.15s ease, background 0.15s ease;
}
.quick-item:hover {
  border-color: var(--v2-brand);
  background: var(--v2-brand-weak);
}
.q-ico {
  width: 34px;
  height: 34px;
  border-radius: var(--v2-radius-sm);
  background: var(--v2-bg-subtle);
  display: grid;
  place-items: center;
  font-size: var(--v2-fs-4);
}
.quick-item:hover .q-ico {
  background: var(--v2-bg-card);
}
.q-label {
  font-size: var(--v2-fs-3);
  font-weight: 600;
  color: var(--v2-text-1);
}

/* mini 行（掌握度 / 路线） */
.mini-item {
  display: flex;
  align-items: center;
  gap: var(--v2-space-3);
  padding: 9px 0;
  border-bottom: 1px solid var(--v2-border-2);
  width: 100%;
}
.mini-item:last-child {
  border-bottom: 0;
}
.mini-btn {
  background: transparent;
  border: 0;
  cursor: pointer;
  font-family: inherit;
  border-radius: var(--v2-radius-sm);
  text-align: left;
}
.mini-btn:hover .mi-label {
  color: var(--v2-brand);
}
.mi-label {
  font-size: var(--v2-fs-3);
  color: var(--v2-text-1);
  width: 40%;
  flex-shrink: 0;
}
.mi-bar {
  flex: 1;
}
.mi-num {
  width: 36px;
  text-align: right;
  flex-shrink: 0;
  font-variant-numeric: tabular-nums;
}

/* 记录 / 收藏行 */
.rec-item {
  display: flex;
  align-items: center;
  gap: var(--v2-space-3);
  padding: 9px 0;
  border-bottom: 1px solid var(--v2-border-2);
  background: transparent;
  border-left: 0;
  border-right: 0;
  border-top: 0;
  cursor: pointer;
  font-family: inherit;
  text-align: left;
  width: 100%;
}
.rec-item:last-child {
  border-bottom: 0;
}
.rec-item:hover .rec-title {
  color: var(--v2-brand);
}
.rec-title {
  color: var(--v2-text-1);
  font-size: var(--v2-fs-3);
}
.fav-star {
  color: var(--v2-warning);
  flex-shrink: 0;
}

/* 骨架 */
.wb-continue .v2-skeleton + .v2-skeleton,
.v2-card .v2-skeleton + .v2-skeleton {
  margin-top: var(--v2-space-3);
}
.sk-hero {
  height: 24px;
  width: 55%;
}
.sk-line {
  height: 12px;
  width: 100%;
}
.sk-num {
  height: 30px;
  width: 40%;
}
.stat-tile .v2-skeleton + .v2-skeleton {
  margin-top: var(--v2-space-3);
}

.diff-1 {
  background: var(--v2-success-weak);
  color: var(--v2-success);
  border-color: transparent;
}
.diff-2 {
  background: var(--v2-warning-weak);
  color: var(--v2-warning);
  border-color: transparent;
}
.diff-3 {
  background: var(--v2-danger-weak);
  color: var(--v2-danger);
  border-color: transparent;
}
</style>
