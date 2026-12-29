<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Refresh, RefreshRight, ArrowRight, Check } from '@element-plus/icons-vue'
import PageHeader from '@/components/PageHeader.vue'
import EmptyState from '@/components/EmptyState.vue'
import MarkdownView from '@/components/MarkdownView.vue'
import { gradeReview, reviewToday } from '@/api/learning'
import { questionDetail } from '@/api/bank'
import { ApiError } from '@/utils/http'
import type { QuestionDetail, ReviewGradeResult, ReviewItem } from '@/api/types'

const router = useRouter()

const loading = ref(true)
const errorMsg = ref('')
const items = ref<ReviewItem[]>([])
const dueTotal = ref(0)
const initialCount = ref(0)
const currentIndex = ref(0)
const flipped = ref(false)
const grading = ref(false)
const refreshing = ref(false)

const detailCache = ref<Record<number, QuestionDetail>>({})
const detailLoading = ref(false)
const detailError = ref('')
const lastResult = ref<{ title: string; rating: 0 | 1 | 2; result: ReviewGradeResult } | null>(null)
const stats = ref({ forgotten: 0, fuzzy: 0, mastered: 0, graduated: 0 })

const current = computed<ReviewItem | null>(() => items.value[currentIndex.value] ?? null)
const currentDetail = computed(() => (current.value ? detailCache.value[current.value.questionId] ?? null : null))
const doneCount = computed(() => Math.max(0, initialCount.value - items.value.length))
const progressPercent = computed(() => (initialCount.value ? Math.round((doneCount.value / initialCount.value) * 100) : 0))
const hasCompletedBatch = computed(() => initialCount.value > 0 && items.value.length === 0)

const STAGE_INTERVALS = [1, 2, 4, 7, 15, 30, 60]
function intervalHint(stage: number): string {
  const idx = Math.min(7, Math.max(1, stage)) - 1
  return `${STAGE_INTERVALS[idx]} 天`
}

function diffLabel(d: number): string {
  return d === 1 ? '简单' : d === 3 ? '困难' : '中等'
}
function diffClass(d: number): string {
  return d === 1 ? 'v2-tag-success' : d === 3 ? 'v2-tag-danger' : 'v2-tag-warning'
}
function fmtTime(iso?: string | null): string {
  if (!iso) return '永久（已毕业）'
  return iso.replace('T', ' ').slice(0, 16)
}

async function loadDetail(questionId: number, force = false): Promise<void> {
  if (!force && detailCache.value[questionId]) return
  detailLoading.value = true
  detailError.value = ''
  try {
    const detail = await questionDetail(questionId)
    detailCache.value = { ...detailCache.value, [questionId]: detail }
  } catch (err) {
    detailError.value = err instanceof ApiError ? `${err.message}（${String(err.code)}）` : '参考答案加载失败，请稍后重试'
  } finally {
    detailLoading.value = false
  }
}

async function loadQueue(silent = false): Promise<void> {
  if (silent) refreshing.value = true
  else loading.value = true
  errorMsg.value = ''
  try {
    const res = await reviewToday()
    dueTotal.value = res.dueCount
    items.value = [...res.items]
    initialCount.value = items.value.length
    currentIndex.value = 0
    flipped.value = false
    lastResult.value = null
    if (items.value[0]) void loadDetail(items.value[0].questionId)
  } catch (err) {
    errorMsg.value = err instanceof ApiError ? `${err.message}（错误码 ${String(err.code)}）` : '复习队列加载失败，请检查网络后重试'
  } finally {
    loading.value = false
    refreshing.value = false
  }
}

function selectItem(index: number): void {
  if (index < 0 || index >= items.value.length) return
  currentIndex.value = index
  flipped.value = false
  void loadDetail(items.value[index].questionId)
}

function toggleFlip(): void {
  flipped.value = !flipped.value
  if (flipped.value && current.value) void loadDetail(current.value.questionId)
}

async function submitGrade(rating: 0 | 1 | 2): Promise<void> {
  const target = current.value
  if (!target || grading.value) return
  grading.value = true
  try {
    const result = await gradeReview(target.questionId, rating)
    if (rating === 0) stats.value.forgotten++
    else if (rating === 1) stats.value.fuzzy++
    else stats.value.mastered++
    if (result.graduated) stats.value.graduated++
    lastResult.value = { title: target.title, rating, result }

    items.value = items.value.filter((it) => it.questionId !== target.questionId)
    if (currentIndex.value >= items.value.length) currentIndex.value = Math.max(0, items.value.length - 1)
    flipped.value = false

    const tips: Record<0 | 1 | 2, string> = {
      0: '已标记遗忘，重置至阶段 1（明天再见）',
      1: '已标记模糊，保持当前阶段并重复间隔',
      2: result.graduated ? '恭喜毕业！该题已完成全部 7 阶段记忆计划' : `已标记熟练，晋级至阶段 ${result.stage}`,
    }
    ElMessage.success(tips[rating])
    if (items.value[0] && !current.value) selectItem(0)
    else if (current.value) void loadDetail(current.value.questionId)
  } catch (err) {
    if (err instanceof ApiError && String(err.code) === 'L3101') {
      ElMessage.warning('该题复习计划已失效或已完成，已从当前队列移除')
      items.value = items.value.filter((it) => it.questionId !== target.questionId)
    } else {
      ElMessage.error(err instanceof ApiError ? `${err.message}（${String(err.code)}）` : '评分提交失败，请重试')
    }
  } finally {
    grading.value = false
  }
}

onMounted(() => {
  void loadQueue()
})
</script>

<template>
  <div class="review-page">
    <PageHeader
      title="今日复习"
      subtitle="基于 SRS 七级间隔算法（1 / 2 / 4 / 7 / 15 / 30 / 60 天），先回忆再翻面，诚实评分记忆效果"
    >
      <template #actions>
        <el-button :icon="RefreshRight" :loading="refreshing" @click="loadQueue(true)">刷新队列</el-button>
      </template>
    </PageHeader>

    <!-- 加载骨架 -->
    <div v-if="loading" class="review-skeleton">
      <div class="v2-card v2-card-pad"><div class="v2-skeleton sk-block" /></div>
      <div class="v2-card v2-card-pad"><div class="v2-skeleton sk-side" /></div>
    </div>

    <!-- 错误态 -->
    <div v-else-if="errorMsg" class="v2-card">
      <EmptyState glyph="!" :description="errorMsg">
        <template #action>
          <el-button type="primary" @click="loadQueue()">重新加载</el-button>
        </template>
      </EmptyState>
    </div>

    <template v-else>
      <!-- 进度与统计 -->
      <section class="v2-card v2-card-pad progress-panel">
        <div class="row-between wrap">
          <div class="row wrap">
            <span class="v2-tag v2-tag-brand">今日到期 {{ dueTotal }} 题</span>
            <span v-if="dueTotal > initialCount" class="small muted">本批展示前 {{ initialCount }} 题（单日上限 50 题）</span>
            <span v-else class="small muted">本批共 {{ initialCount }} 题</span>
          </div>
          <div class="row wrap stat-chips">
            <span class="v2-tag v2-tag-danger">遗忘 {{ stats.forgotten }}</span>
            <span class="v2-tag v2-tag-warning">模糊 {{ stats.fuzzy }}</span>
            <span class="v2-tag v2-tag-success">熟练 {{ stats.mastered }}</span>
            <span v-if="stats.graduated" class="v2-tag v2-tag-brand">毕业 {{ stats.graduated }}</span>
          </div>
        </div>
        <div class="progress-row">
          <div class="v2-progress flex1"><i :style="{ width: `${progressPercent}%` }" /></div>
          <span class="mono small progress-num">{{ doneCount }} / {{ initialCount }}（{{ progressPercent }}%）</span>
        </div>
      </section>

      <!-- 全部完成庆祝态 -->
      <div v-if="hasCompletedBatch" class="v2-card celebration-card">
        <EmptyState glyph="🎉" description="太棒了！本批到期复习已全部完成，记忆曲线已更新。">
          <template #action>
            <div class="row wrap celebrate-actions">
              <el-button type="primary" @click="router.push('/drill')">随机刷题巩固</el-button>
              <el-button @click="router.push('/analytics')">查看学习数据</el-button>
              <el-button text :icon="RefreshRight" @click="loadQueue(true)">检查是否还有到期题</el-button>
            </div>
          </template>
        </EmptyState>
        <div v-if="lastResult" class="last-result-banner">
          最近一题《{{ lastResult.title }}》：阶段 {{ lastResult.result.stage }} ·
          下次复习 {{ fmtTime(lastResult.result.nextReviewAt) }}
        </div>
      </div>

      <!-- 今日无到期题 -->
      <div v-else-if="initialCount === 0" class="v2-card">
        <EmptyState glyph="✓" description="今日暂无到期复习题目。去题库学习新题，或将题目标记为「待复习」加入 SRS 计划。">
          <template #action>
            <div class="row wrap celebrate-actions">
              <el-button type="primary" @click="router.push('/bank')">去题库选题</el-button>
              <el-button @click="router.push('/drill')">随机刷题</el-button>
            </div>
          </template>
        </EmptyState>
      </div>

      <!-- 主复习区 -->
      <div v-else class="review-layout">
        <div class="review-main">
          <!-- 翻面卡片 -->
          <section class="v2-card flashcard" :class="{ flipped }">
            <div class="card-topbar">
              <div class="row wrap">
                <span class="v2-tag v2-tag-brand">第 {{ currentIndex + 1 }} / {{ items.length }} 题</span>
                <span class="v2-tag" :class="diffClass(current!.difficulty)">{{ diffLabel(current!.difficulty) }}</span>
                <span class="v2-tag">SRS 阶段 {{ current!.stage }}（间隔 {{ intervalHint(current!.stage) }}）</span>
              </div>
              <button type="button" class="link-btn" @click="router.push(`/question/${current!.questionId}`)">
                完整题目页 <el-icon><ArrowRight /></el-icon>
              </button>
            </div>

            <!-- 正面：问题 -->
            <div v-if="!flipped" class="card-face">
              <p class="face-kicker">题目卡片 · 正面</p>
              <h2 class="q-title">{{ current!.title }}</h2>
              <div v-if="currentDetail" class="stem-preview">
                <MarkdownView :content="currentDetail.stem" />
              </div>
              <div class="recall-box">
                <p>先合上资料，在脑海中组织「结论 → 原理 → 场景/代码」的回答。</p>
                <p class="tiny muted">准备好后点击下方按钮翻面，对照 9 维分层题解自评。</p>
              </div>
              <div class="face-actions">
                <el-button type="primary" size="large" :icon="Refresh" :loading="detailLoading && !currentDetail" @click="toggleFlip">
                  翻面查看 9 维参考答案
                </el-button>
              </div>
            </div>

            <!-- 背面：9 维题解 -->
            <div v-else class="card-face back-face">
              <div class="row-between wrap back-head">
                <p class="face-kicker">参考答案 · 9 维分层题解</p>
                <el-button size="small" text :icon="Refresh" @click="flipped = false">翻回正面</el-button>
              </div>

              <div v-if="detailLoading && !currentDetail" class="detail-loading">
                <div v-for="n in 4" :key="n" class="v2-skeleton sk-line" />
              </div>
              <EmptyState v-else-if="detailError" glyph="!" :description="detailError">
                <template #action>
                  <el-button size="small" @click="current && loadDetail(current.questionId, true)">重试加载题解</el-button>
                </template>
              </EmptyState>
              <div v-else-if="currentDetail" class="nine-dims">
                <section class="dim-block">
                  <h4><span>①</span> 题目解析 / 题干</h4>
                  <MarkdownView :content="currentDetail.stem" />
                </section>
                <section class="dim-block highlight-dim">
                  <h4><span>②</span> 面试速答</h4>
                  <MarkdownView :content="currentDetail.quickAnswer" />
                </section>
                <section class="dim-block">
                  <h4><span>③</span> 深度解析</h4>
                  <MarkdownView :content="currentDetail.deepAnalysis" />
                </section>
                <section v-if="currentDetail.caseStudy" class="dim-block">
                  <h4><span>④</span> 实战案例</h4>
                  <MarkdownView :content="currentDetail.caseStudy" />
                </section>
                <section v-if="currentDetail.codeExample" class="dim-block">
                  <h4><span>⑤</span> 代码示例</h4>
                  <MarkdownView :content="currentDetail.codeExample" />
                </section>
                <section v-if="currentDetail.pitfalls" class="dim-block">
                  <h4><span>⑥</span> 常见误区</h4>
                  <MarkdownView :content="currentDetail.pitfalls" />
                </section>
                <section class="dim-block">
                  <h4><span>⑦</span> 面试官追问</h4>
                  <ul v-if="currentDetail.followUps?.length" class="follow-list">
                    <li v-for="(f, i) in currentDetail.followUps" :key="i">
                      <strong>{{ f.question }}</strong>
                      <p class="small muted">{{ f.hint }}</p>
                    </li>
                  </ul>
                  <p v-else class="small muted">暂无追问</p>
                </section>
                <section v-if="currentDetail.versionDiff" class="dim-block">
                  <h4><span>⑧</span> 版本差异</h4>
                  <MarkdownView :content="currentDetail.versionDiff" />
                </section>
                <section class="dim-block">
                  <h4><span>⑨</span> 关联知识</h4>
                  <div v-if="currentDetail.related?.length" class="row wrap">
                    <el-tag
                      v-for="r in currentDetail.related"
                      :key="r.id"
                      class="rel-tag"
                      type="info"
                      effect="plain"
                      @click="router.push(`/question/${r.id}`)"
                    >{{ r.name }}</el-tag>
                  </div>
                  <p v-else class="small muted">暂无关联题目</p>
                </section>
              </div>
            </div>
          </section>

          <!-- 评分区 -->
          <section class="v2-card v2-card-pad grade-panel">
            <div class="row-between wrap">
              <h3>这题答得怎么样？</h3>
              <span class="small muted">评分后立即更新 SRS 阶段与下次到期时间</span>
            </div>
            <div class="grade-btns">
              <button type="button" class="grade-btn g0" :disabled="grading" @click="submitGrade(0)">
                <span class="g1">0 · 遗忘</span>
                <span class="g2">完全没答上来</span>
                <span class="g3">重置阶段 1 · 1 天后</span>
              </button>
              <button type="button" class="grade-btn g1" :disabled="grading" @click="submitGrade(1)">
                <span class="g1">1 · 模糊</span>
                <span class="g2">答到部分要点</span>
                <span class="g3">保持阶段 {{ current!.stage }} · {{ intervalHint(current!.stage) }}后</span>
              </button>
              <button type="button" class="grade-btn g2" :disabled="grading" @click="submitGrade(2)">
                <span class="g1">2 · 熟练</span>
                <span class="g2">完整流畅作答</span>
                <span class="g3">{{ current!.stage >= 7 ? '毕业出队' : `晋级阶段 ${current!.stage + 1}` }}</span>
              </button>
            </div>
          </section>
        </div>

        <!-- 右侧队列 -->
        <aside class="v2-card queue-panel">
          <div class="v2-card-hd">
            <div>
              <h3>待复习队列</h3>
              <span class="sub">剩余 {{ items.length }} 题</span>
            </div>
          </div>
          <div class="queue-list">
            <button
              v-for="(item, idx) in items"
              :key="item.questionId"
              type="button"
              class="queue-item"
              :class="{ active: idx === currentIndex }"
              @click="selectItem(idx)"
            >
              <div class="row-between">
                <span class="mono tiny muted">#{{ idx + 1 }}</span>
                <span class="v2-tag" :class="diffClass(item.difficulty)">{{ diffLabel(item.difficulty) }}</span>
              </div>
              <p class="q-name">{{ item.title }}</p>
              <div class="row-between tiny muted">
                <span>阶段 {{ item.stage }}</span>
                <el-icon v-if="idx === currentIndex" class="cur-icon"><Check /></el-icon>
              </div>
            </button>
          </div>
        </aside>
      </div>
    </template>
  </div>
</template>

<style scoped>
.review-skeleton {
  display: grid;
  grid-template-columns: minmax(0, 1.8fr) minmax(0, 1fr);
  gap: var(--v2-space-5);
}
.sk-block { height: 420px; }
.sk-side { height: 320px; }

.progress-panel { margin-bottom: var(--v2-space-5); }
.progress-row {
  display: flex;
  align-items: center;
  gap: var(--v2-space-4);
  margin-top: var(--v2-space-4);
}
.progress-num { color: var(--v2-text-2); white-space: nowrap; font-variant-numeric: tabular-nums; }

.celebration-card { padding-bottom: var(--v2-space-4); }
.celebrate-actions { justify-content: center; }
.last-result-banner {
  margin: 0 var(--v2-space-6) var(--v2-space-5);
  padding: var(--v2-space-3) var(--v2-space-4);
  background: var(--v2-brand-weak);
  color: var(--v2-brand);
  border-radius: var(--v2-radius-sm);
  font-size: var(--v2-fs-2);
  text-align: center;
}

.review-layout {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 300px;
  gap: var(--v2-space-5);
  align-items: start;
}
@media (min-width: 1920px) {
  .review-layout { grid-template-columns: minmax(0, 1fr) 340px; }
}
.review-main { display: flex; flex-direction: column; gap: var(--v2-space-5); min-width: 0; }

.flashcard { overflow: hidden; border-width: 2px; transition: border-color 0.2s ease; }
.flashcard.flipped { border-color: var(--v2-brand); }
.card-topbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--v2-space-3);
  flex-wrap: wrap;
  padding: var(--v2-space-4) var(--v2-space-6);
  background: var(--v2-bg-sunken);
  border-bottom: 1px solid var(--v2-border-2);
}
.link-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  border: 0;
  background: transparent;
  color: var(--v2-brand);
  font-size: var(--v2-fs-2);
  cursor: pointer;
}

.card-face { padding: var(--v2-space-7); animation: faceIn 0.22s ease; }
@keyframes faceIn {
  from { opacity: 0; transform: translateY(6px); }
  to { opacity: 1; transform: translateY(0); }
}
.face-kicker {
  font-size: var(--v2-fs-2);
  color: var(--v2-brand);
  font-weight: 600;
  letter-spacing: 1px;
  margin-bottom: var(--v2-space-3);
}
.q-title { font-size: var(--v2-fs-6); line-height: var(--v2-lh-tight); margin-bottom: var(--v2-space-4); }
.stem-preview {
  padding: var(--v2-space-4) var(--v2-space-5);
  background: var(--v2-bg-sunken);
  border: 1px solid var(--v2-border-2);
  border-radius: var(--v2-radius-md);
  margin-bottom: var(--v2-space-5);
  max-height: 320px;
  overflow-y: auto;
}
.recall-box {
  border-left: 3px solid var(--v2-brand);
  background: var(--v2-brand-weak);
  padding: var(--v2-space-4);
  border-radius: 0 var(--v2-radius-sm) var(--v2-radius-sm) 0;
  color: var(--v2-text-2);
  display: flex;
  flex-direction: column;
  gap: var(--v2-space-1);
}
.face-actions { display: flex; justify-content: center; margin-top: var(--v2-space-6); }

.back-head { margin-bottom: var(--v2-space-4); }
.nine-dims { display: flex; flex-direction: column; gap: var(--v2-space-4); }
.dim-block {
  border: 1px solid var(--v2-border-2);
  border-radius: var(--v2-radius-md);
  padding: var(--v2-space-4) var(--v2-space-5);
}
.dim-block.highlight-dim { border-color: var(--v2-brand); background: var(--v2-bg-sunken); }
.dim-block h4 {
  font-size: var(--v2-fs-3);
  font-weight: 600;
  margin-bottom: var(--v2-space-3);
  display: flex;
  align-items: center;
  gap: var(--v2-space-2);
  color: var(--v2-text-1);
}
.dim-block h4 span { color: var(--v2-brand); }
.follow-list { padding-left: var(--v2-space-5); display: flex; flex-direction: column; gap: var(--v2-space-2); }
.follow-list strong { font-weight: 600; color: var(--v2-text-1); }
.rel-tag { cursor: pointer; }
.detail-loading { display: flex; flex-direction: column; gap: var(--v2-space-3); }
.sk-line { height: 64px; }

.grade-btns {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: var(--v2-space-4);
  margin-top: var(--v2-space-4);
}
.grade-btn {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: var(--v2-space-1);
  padding: var(--v2-space-4) var(--v2-space-3);
  border-radius: var(--v2-radius-md);
  border: 1px solid var(--v2-border-1);
  background: var(--v2-bg-card);
  color: var(--v2-text-1);
  cursor: pointer;
  transition: all 0.15s ease;
}
.grade-btn:hover:not(:disabled) { transform: translateY(-2px); box-shadow: var(--v2-shadow-md); }
.grade-btn:disabled { opacity: 0.6; cursor: not-allowed; }
.g0:hover:not(:disabled) { border-color: var(--v2-danger); background: var(--v2-danger-weak); }
.g1:hover:not(:disabled) { border-color: var(--v2-warning); background: var(--v2-warning-weak); }
.g2:hover:not(:disabled) { border-color: var(--v2-success); background: var(--v2-success-weak); }
.grade-btn .g1 { font-size: var(--v2-fs-5); font-weight: 700; }
.g0 .g1 { color: var(--v2-danger); }
.g1 .g1 { color: var(--v2-warning); }
.g2 .g1 { color: var(--v2-success); }
.grade-btn .g2 { font-size: var(--v2-fs-2); color: var(--v2-text-2); }
.grade-btn .g3 { font-size: var(--v2-fs-1); color: var(--v2-text-3); }

.queue-panel { position: sticky; top: calc(var(--v2-topbar-h) + var(--v2-space-4)); }
.queue-list { max-height: 68vh; overflow-y: auto; padding: var(--v2-space-2); display: flex; flex-direction: column; gap: 2px; }
.queue-item {
  text-align: left;
  padding: var(--v2-space-3);
  border-radius: var(--v2-radius-sm);
  border: 1px solid transparent;
  background: transparent;
  cursor: pointer;
  color: var(--v2-text-1);
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.queue-item:hover { background: var(--v2-bg-subtle); }
.queue-item.active { background: var(--v2-brand-weak); border-color: var(--v2-brand); }
.q-name {
  font-size: var(--v2-fs-3);
  line-height: 1.45;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
.cur-icon { color: var(--v2-brand); }

@media (max-width: 1365px) {
  .review-layout { grid-template-columns: minmax(0, 1fr) 260px; }
}
@media (max-width: 1023px) {
  .review-layout, .review-skeleton { grid-template-columns: minmax(0, 1fr); }
  .queue-panel { position: static; order: -1; }
  .queue-list { max-height: 180px; }
}
@media (max-width: 767px) {
  .card-face { padding: var(--v2-space-5); }
  .grade-btns { grid-template-columns: 1fr; }
}
</style>
