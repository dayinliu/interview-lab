<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Refresh, ArrowLeft, Check } from '@element-plus/icons-vue'
import type { EChartsOption } from 'echarts'
import PageHeader from '@/components/PageHeader.vue'
import EmptyState from '@/components/EmptyState.vue'
import ChartCard from '@/components/ChartCard.vue'
import MarkdownView from '@/components/MarkdownView.vue'
import { attemptDetail, attemptReport, listAttempts, rateAnswer, submitAttempt } from '@/api/exam'
import { addWrong } from '@/api/learning'
import { questionDetail } from '@/api/bank'
import { useThemeStore } from '@/stores/theme'
import { ApiError } from '@/utils/http'
import type { AttemptReportVO, AttemptStatus, QuestionDetail } from '@/api/types'

interface ReportRow {
  questionId: number
  title: string
  content: string
  selfRating?: 0 | 1 | 2
  detail: QuestionDetail | null
  detailLoaded: boolean
  detailLoading: boolean
  ratingLoading: boolean
  expanded: boolean
}

const route = useRoute()
const router = useRouter()
const theme = useThemeStore()
const attemptId = computed(() => Number(route.params.attemptId))

const loading = ref(true)
const refreshing = ref(false)
const errorMsg = ref('')
const paperName = ref('')
const status = ref<AttemptStatus>('SUBMITTED')
const score = ref(0)
const startAt = ref('')
const submitAt = ref('')
const rows = ref<ReportRow[]>([])
const byCategory = ref<AttemptReportVO['byCategory']>([])
const expandedUnratedInit = ref(false)

const submittingExam = ref(false)
const addingWrong = ref(false)
const filterTab = ref<'all' | 'unrated' | 'weak' | 'mastered'>('all')

function normRating(v: unknown): 0 | 1 | 2 | undefined {
  const n = Number(v)
  return n === 0 || n === 1 || n === 2 ? n : undefined
}

const unratedCount = computed(() => rows.value.filter((r) => r.selfRating === undefined).length)
const ratedCount = computed(() => rows.value.length - unratedCount.value)
const weakCount = computed(() => rows.value.filter((r) => r.selfRating === 0 || r.selfRating === 1).length)
const masteredCount = computed(() => rows.value.filter((r) => r.selfRating === 2).length)

const filteredRows = computed(() => {
  if (filterTab.value === 'unrated') return rows.value.filter((r) => r.selfRating === undefined)
  if (filterTab.value === 'weak') return rows.value.filter((r) => r.selfRating === 0 || r.selfRating === 1)
  if (filterTab.value === 'mastered') return rows.value.filter((r) => r.selfRating === 2)
  return rows.value
})

function canRate(row: ReportRow): boolean {
  if (status.value === 'ABANDONED') return false
  if (status.value === 'SUBMITTED') return row.selfRating === undefined
  return true
}

function ratingLabel(r?: 0 | 1 | 2): string {
  if (r === undefined) return '未自评'
  return r === 2 ? '掌握 100%' : r === 1 ? '模糊 60%' : '不会 0'
}
function ratingTagClass(r?: 0 | 1 | 2): string {
  if (r === undefined) return 'v2-tag-warning'
  return r === 2 ? 'v2-tag-success' : r === 1 ? 'v2-tag-warning' : 'v2-tag-danger'
}
function formatTime(s?: string): string {
  return s ? s.replace('T', ' ').slice(0, 16) : '—'
}

const gaugeOption = computed<EChartsOption>(() => {
  void theme.theme
  const brand = theme.getCssVar('--v2-chart-1')
  const success = theme.getCssVar('--v2-chart-6')
  const warn = theme.getCssVar('--v2-chart-4')
  const track = theme.getCssVar('--v2-bg-subtle')
  const text1 = theme.getCssVar('--v2-text-1')
  const text3 = theme.getCssVar('--v2-text-3')
  const activeColor = score.value >= 80 ? success : score.value >= 60 ? brand : warn

  return {
    series: [
      {
        type: 'gauge',
        startAngle: 210,
        endAngle: -30,
        min: 0,
        max: 100,
        radius: '94%',
        progress: { show: true, width: 16, itemStyle: { color: activeColor } },
        axisLine: { lineStyle: { width: 16, color: [[1, track]] } },
        axisTick: { show: false },
        splitLine: { show: false },
        axisLabel: { show: false },
        pointer: { show: false },
        anchor: { show: false },
        detail: {
          valueAnimation: true,
          offsetCenter: [0, '-4%'],
          fontSize: 34,
          fontWeight: 700,
          formatter: (v: number) => v.toFixed(1),
          color: text1,
        },
        title: {
          offsetCenter: [0, '32%'],
          fontSize: 13,
          color: text3,
        },
        data: [{ value: Math.round(score.value * 10) / 10, name: '自评加权总分（百分制）' }],
      },
    ],
  } as EChartsOption
})

const categoryOption = computed<EChartsOption | null>(() => {
  void theme.theme
  if (!byCategory.value.length) return null
  const text2 = theme.getCssVar('--v2-text-2')
  const text3 = theme.getCssVar('--v2-text-3')
  const grid = theme.getCssVar('--v2-chart-grid')
  const c1 = theme.getCssVar('--v2-chart-1')
  const c2 = theme.getCssVar('--v2-chart-2')
  const c3 = theme.getCssVar('--v2-chart-3')
  const bg = theme.getCssVar('--v2-bg-card')
  const border = theme.getCssVar('--v2-border-2')

  return {
    grid: { left: 12, right: 46, top: 12, bottom: 12, containLabel: true },
    tooltip: {
      trigger: 'axis',
      axisPointer: { type: 'shadow' },
      backgroundColor: bg,
      borderColor: border,
      textStyle: { color: text2 },
      formatter: (params) => {
        const arr = params as { name: string; value: number }[]
        return arr?.[0] ? `${arr[0].name}<br/>得分率：<b>${arr[0].value}%</b>` : ''
      },
    },
    xAxis: { type: 'value', min: 0, max: 100, axisLabel: { color: text3, formatter: '{value}%' }, splitLine: { lineStyle: { color: grid } } },
    yAxis: {
      type: 'category',
      inverse: true,
      data: byCategory.value.map((c) => c.categoryName),
      axisLabel: { color: text2 },
      axisLine: { lineStyle: { color: grid } },
      axisTick: { show: false },
    },
    series: [
      {
        type: 'bar',
        barWidth: 18,
        data: byCategory.value.map((c) => ({
          value: Math.round(Number(c.rate) * 10) / 10,
          itemStyle: { color: Number(c.rate) >= 80 ? c3 : Number(c.rate) >= 60 ? c1 : c2, borderRadius: [0, 4, 4, 0] },
        })),
        label: { show: true, position: 'right', formatter: '{c}%', color: text2, fontSize: 12 },
      },
    ],
  } as EChartsOption
})

async function loadAll(silent = false): Promise<void> {
  if (silent) refreshing.value = true
  else loading.value = true
  errorMsg.value = ''
  try {
    const [detailRes, reportRes] = await Promise.all([
      attemptDetail(attemptId.value),
      attemptReport(attemptId.value),
    ])
    status.value = detailRes.attempt.status
    score.value = Number(reportRes.score ?? detailRes.attempt.score ?? 0)
    startAt.value = detailRes.attempt.startAt
    submitAt.value = detailRes.attempt.submitAt ?? ''
    byCategory.value = reportRes.byCategory ?? []

    const detailMap = new Map(detailRes.questions.map((q) => [q.questionId, q]))
    const prevRows = new Map(rows.value.map((r) => [r.questionId, r]))
    const merged: ReportRow[] = reportRes.items.map((item, idx) => {
      const dq = detailMap.get(item.questionId)
      const prev = prevRows.get(item.questionId)
      return {
        questionId: item.questionId,
        title: item.title || dq?.title || `题目 #${item.questionId}`,
        content: dq?.content ?? '',
        selfRating: normRating(item.selfRating ?? dq?.selfRating),
        detail: prev?.detail ?? null,
        detailLoaded: prev?.detailLoaded ?? false,
        detailLoading: false,
        ratingLoading: prev?.ratingLoading ?? false,
        expanded: prev?.expanded ?? (!expandedUnratedInit.value && (normRating(item.selfRating ?? dq?.selfRating) === undefined) && idx < 3),
      }
    })
    rows.value = merged
    expandedUnratedInit.value = true
    void loadQuestionDetails()

    // 尝试获取试卷名
    try {
      const hist = await listAttempts({ page: 1, size: 50 })
      paperName.value = hist.list.find((h) => h.id === attemptId.value)?.paperName ?? ''
    } catch {
      /* 可选信息，忽略失败 */
    }
  } catch (err) {
    errorMsg.value = err instanceof ApiError ? `${err.message}（错误码 ${String(err.code)}）` : '成绩报告加载失败'
  } finally {
    loading.value = false
    refreshing.value = false
  }
}

async function loadQuestionDetails(): Promise<void> {
  const queue = rows.value.filter((r) => !r.detailLoaded && !r.detailLoading)
  const worker = async (): Promise<void> => {
    for (;;) {
      const item = queue.shift()
      if (!item) return
      item.detailLoading = true
      try {
        item.detail = await questionDetail(item.questionId)
      } catch {
        item.detail = null
      } finally {
        item.detailLoading = false
        item.detailLoaded = true
      }
    }
  }
  await Promise.all(Array.from({ length: Math.min(4, queue.length) }, () => worker()))
}

async function refreshReportOnly(): Promise<void> {
  const res = await attemptReport(attemptId.value)
  score.value = Number(res.score)
  byCategory.value = res.byCategory ?? []
  const ratingMap = new Map(res.items.map((it) => [it.questionId, normRating(it.selfRating)]))
  for (const row of rows.value) {
    row.selfRating = ratingMap.get(row.questionId)
  }
}

async function rateRow(row: ReportRow, value: 0 | 1 | 2): Promise<void> {
  if (row.ratingLoading) return
  row.ratingLoading = true
  try {
    await rateAnswer(attemptId.value, row.questionId, value)
    await refreshReportOnly()
    ElMessage.success(`《${row.title}》补评成功，总分与分类得分已实时更新`)
  } catch (err) {
    if (err instanceof ApiError && String(err.code) === 'E4101') {
      ElMessage.warning('该题已评分或本场已冻结（交卷后仅未评题可补评一次），已同步最新报告')
      await loadAll(true)
    } else {
      ElMessage.error(err instanceof ApiError ? `评分失败：${err.message}（${String(err.code)}）` : '评分提交失败')
    }
  } finally {
    row.ratingLoading = false
  }
}

async function submitOngoing(): Promise<void> {
  if (submittingExam.value) return
  submittingExam.value = true
  try {
    await submitAttempt(attemptId.value)
    status.value = 'SUBMITTED'
    ElMessage.success('交卷成功')
    await loadAll(true)
  } catch (err) {
    if (err instanceof ApiError && String(err.code) === 'E4101') {
      status.value = 'SUBMITTED'
      await loadAll(true)
    } else {
      ElMessage.error(err instanceof ApiError ? err.message : '交卷失败')
    }
  } finally {
    submittingExam.value = false
  }
}

async function addWeakToWrong(): Promise<void> {
  const targets = rows.value.filter((r) => r.selfRating === 0 || r.selfRating === 1)
  if (!targets.length || addingWrong.value) return
  addingWrong.value = true
  try {
    const results = await Promise.allSettled(targets.map((r) => addWrong(r.questionId)))
    const ok = results.filter((r) => r.status === 'fulfilled').length
    const dup = results.filter((r) => r.status === 'rejected' && String((r.reason as ApiError)?.code) === 'L4102').length
    ElMessage.success(`错题同步完成：新增 ${ok} 题${dup ? `，${dup} 题已在错题本` : ''}`)
  } finally {
    addingWrong.value = false
  }
}

onMounted(() => {
  if (!Number.isFinite(attemptId.value) || attemptId.value <= 0) {
    errorMsg.value = '无效的考试场次 ID'
    loading.value = false
    return
  }
  void loadAll()
})

watch(
  () => route.params.attemptId,
  (next, prev) => {
    if (next === prev) return
    const id = Number(next)
    if (!Number.isFinite(id) || id <= 0) {
      errorMsg.value = '无效的考试场次 ID'
      loading.value = false
      return
    }
    rows.value = []
    paperName.value = ''
    filterTab.value = 'all'
    expandedUnratedInit.value = false
    errorMsg.value = ''
    void loadAll()
  },
)
</script>

<template>
  <div class="report-page">
    <PageHeader
      :title="paperName ? `成绩报告 · ${paperName}` : '考试成绩报告'"
      :subtitle="`场次 #${attemptId} · 开考 ${formatTime(startAt)} · 交卷 ${formatTime(submitAt)}`"
    >
      <template #actions>
        <el-button :icon="ArrowLeft" @click="router.push('/exam')">返回考试列表</el-button>
        <el-button :icon="Refresh" :loading="refreshing" @click="loadAll(true)">刷新成绩</el-button>
      </template>
    </PageHeader>

    <div v-if="loading" class="v2-card v2-card-pad"><div class="v2-skeleton sk-block" /></div>

    <div v-else-if="errorMsg" class="v2-card">
      <EmptyState glyph="!" :description="errorMsg">
        <template #action>
          <el-button type="primary" @click="loadAll()">重新加载</el-button>
        </template>
      </EmptyState>
    </div>

    <template v-else>
      <!-- 状态提示条 -->
      <div v-if="status === 'ONGOING'" class="v2-card state-banner warning">
        <span>本场考试尚未交卷，当前展示的是临时预估成绩。交卷后才能正式生成报告并进入补评流程。</span>
        <div class="row">
          <el-button size="small" @click="router.push({ name: 'exam-run', params: { attemptId } })">继续作答</el-button>
          <el-button size="small" type="primary" :loading="submittingExam" @click="submitOngoing">立即交卷</el-button>
        </div>
      </div>
      <div v-else-if="status === 'ABANDONED'" class="v2-card state-banner info">
        <span>本场考试已弃考，以下作答与分数仅供留档回顾，不支持补评打分。</span>
        <el-button size="small" type="primary" @click="router.push('/exam')">再考一场</el-button>
      </div>
      <div v-else-if="unratedCount > 0" class="v2-card state-banner brand">
        <span>本卷还有 <strong>{{ unratedCount }}</strong> 道题未自评（当前按 0 分计入）。对照参考答案补评后，总分将实时重算（每道未评题仅可补评一次）。</span>
        <el-button size="small" type="primary" @click="filterTab = 'unrated'">只看未评题</el-button>
      </div>
      <div v-else-if="status === 'SUBMITTED'" class="v2-card state-banner success">
        <span><el-icon><Check /></el-icon> 全部 {{ rows.length }} 题均已完成自评，成绩已归档。</span>
      </div>

      <!-- 分数与分类分布 -->
      <div class="summary-grid">
        <ChartCard title="总分仪表盘" subtitle="权重：不会 0 / 模糊 0.6 / 掌握 1" :option="gaugeOption" :height="250" />

        <div class="kpi-side">
          <div class="kpi-box v2-card">
            <span class="k-label">题目总数</span>
            <b class="k-val">{{ rows.length }}</b>
          </div>
          <div class="kpi-box v2-card">
            <span class="k-label">已评 / 未评</span>
            <b class="k-val">{{ ratedCount }} <small>/ {{ unratedCount }}</small></b>
          </div>
          <div class="kpi-box v2-card">
            <span class="k-label">掌握题数</span>
            <b class="k-val success-text">{{ masteredCount }}</b>
          </div>
          <div class="kpi-box v2-card">
            <span class="k-label">薄弱题（0/1 档）</span>
            <b class="k-val danger-text">{{ weakCount }}</b>
          </div>
        </div>

        <ChartCard
          title="分类得分分布"
          subtitle="各分类实际自评得分率（%）"
          :option="categoryOption"
          :height="Math.max(250, byCategory.length * 40 + 70)"
          empty-text="暂无分类得分数据"
        />
      </div>

      <!-- 逐题回顾 -->
      <section class="v2-card items-section">
        <div class="v2-card-hd wrap items-head">
          <div>
            <h3>逐题回顾与补评</h3>
            <span class="sub">左侧为你的作答，右侧为 9 维题解参考速答与深度解析</span>
          </div>
          <div class="row wrap">
            <el-button
              v-if="weakCount > 0"
              size="small"
              type="warning"
              plain
              :loading="addingWrong"
              @click="addWeakToWrong"
            >将 {{ weakCount }} 道未掌握题加入错题本</el-button>
          </div>
        </div>

        <div class="filter-bar">
          <el-radio-group v-model="filterTab" size="small">
            <el-radio-button value="all">全部（{{ rows.length }}）</el-radio-button>
            <el-radio-button value="unrated">未自评（{{ unratedCount }}）</el-radio-button>
            <el-radio-button value="weak">未掌握（{{ weakCount }}）</el-radio-button>
            <el-radio-button value="mastered">已掌握（{{ masteredCount }}）</el-radio-button>
          </el-radio-group>
        </div>

        <EmptyState v-if="!filteredRows.length" description="当前筛选条件下没有题目">
          <template #action>
            <el-button size="small" @click="filterTab = 'all'">查看全部题目</el-button>
          </template>
        </EmptyState>

        <div v-else class="review-list">
          <article v-for="(row, idx) in filteredRows" :key="row.questionId" class="review-item">
            <div class="ri-head" @click="row.expanded = !row.expanded">
              <div class="ri-title-row">
                <span class="mono tiny muted">Q{{ rows.indexOf(row) + 1 }}</span>
                <h4 class="ri-title">{{ row.title }}</h4>
              </div>
              <div class="row wrap" @click.stop>
                <span class="v2-tag" :class="ratingTagClass(row.selfRating)">{{ ratingLabel(row.selfRating) }}</span>
                <el-button size="small" text @click="row.expanded = !row.expanded">
                  {{ row.expanded ? '收起' : '展开对照' }}
                </el-button>
              </div>
              <span class="ri-index-hidden">{{ idx }}</span>
            </div>

            <!-- 评分操作条 -->
            <div class="ri-rate-bar">
              <template v-if="canRate(row)">
                <span class="small muted">{{ row.selfRating === undefined ? '为这道题补评：' : '重新自评（未交卷场次可改）：' }}</span>
                <el-button size="small" :type="row.selfRating === 0 ? 'danger' : 'default'" :loading="row.ratingLoading" @click="rateRow(row, 0)">0 不会</el-button>
                <el-button size="small" :type="row.selfRating === 1 ? 'warning' : 'default'" :loading="row.ratingLoading" @click="rateRow(row, 1)">1 模糊</el-button>
                <el-button size="small" :type="row.selfRating === 2 ? 'success' : 'default'" :loading="row.ratingLoading" @click="rateRow(row, 2)">2 掌握</el-button>
              </template>
              <span v-else class="tiny muted">
                {{ status === 'ABANDONED' ? '已弃考场次不可评分' : '交卷后已评题不可修改（未评题可补评一次）' }}
              </span>
            </div>

            <!-- 作答对照 -->
            <div v-if="row.expanded" class="compare-grid">
              <div class="cmp-col mine">
                <h5>我的作答</h5>
                <MarkdownView v-if="row.content && row.content.trim()" :content="row.content" />
                <p v-else class="small muted empty-ans">（本场未作答）</p>
              </div>
              <div class="cmp-col ref">
                <h5>参考速答与解析</h5>
                <div v-if="row.detailLoading" class="ref-sk">
                  <div class="v2-skeleton sk-line" />
                  <div class="v2-skeleton sk-line" />
                </div>
                <template v-else-if="row.detail">
                  <p class="ref-sub">② 面试速答</p>
                  <MarkdownView :content="row.detail.quickAnswer" />
                  <el-collapse class="deep-collapse">
                    <el-collapse-item title="展开 ③ 深度解析 / ④ 案例 / ⑥ 误区" name="deep">
                      <MarkdownView :content="row.detail.deepAnalysis" />
                      <template v-if="row.detail.caseStudy">
                        <p class="ref-sub">④ 实战案例</p>
                        <MarkdownView :content="row.detail.caseStudy" />
                      </template>
                      <template v-if="row.detail.pitfalls">
                        <p class="ref-sub">⑥ 常见误区</p>
                        <MarkdownView :content="row.detail.pitfalls" />
                      </template>
                    </el-collapse-item>
                  </el-collapse>
                  <router-link :to="`/question/${row.questionId}`" target="_blank" class="small">打开完整 9 维题目详情 →</router-link>
                </template>
                <p v-else class="small muted">原题已下架或详情暂不可用，展示快照作答供回顾。</p>
              </div>
            </div>
          </article>
        </div>
      </section>
    </template>
  </div>
</template>

<style scoped>
.sk-block { height: 460px; }

.state-banner {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--v2-space-4);
  flex-wrap: wrap;
  padding: var(--v2-space-4) var(--v2-space-5);
  margin-bottom: var(--v2-space-5);
  font-size: var(--v2-fs-3);
}
.state-banner.warning { border-color: var(--v2-warning); background: var(--v2-warning-weak); color: var(--v2-text-1); }
.state-banner.info { border-color: var(--v2-border-1); color: var(--v2-text-2); }
.state-banner.brand { border-color: var(--v2-brand); background: var(--v2-brand-weak); color: var(--v2-text-1); }
.state-banner.success { border-color: var(--v2-success); background: var(--v2-success-weak); color: var(--v2-success); }

.summary-grid {
  display: grid;
  grid-template-columns: 320px minmax(0, 1fr) minmax(0, 1.4fr);
  gap: var(--v2-space-5);
  margin-bottom: var(--v2-space-5);
  align-items: stretch;
}
.kpi-side {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: var(--v2-space-3);
}
.kpi-box { padding: var(--v2-space-4); display: flex; flex-direction: column; justify-content: center; gap: 4px; }
.k-label { font-size: var(--v2-fs-1); color: var(--v2-text-3); }
.k-val { font-size: var(--v2-fs-6); color: var(--v2-text-1); font-variant-numeric: tabular-nums; }
.k-val small { font-size: var(--v2-fs-3); font-weight: 400; color: var(--v2-text-3); }
.success-text { color: var(--v2-success); }
.danger-text { color: var(--v2-danger); }

.items-section { overflow: hidden; }
.items-head { flex-wrap: wrap; }
.filter-bar { padding: var(--v2-space-4) var(--v2-space-5) 0; }
.review-list { padding: var(--v2-space-4); display: flex; flex-direction: column; gap: var(--v2-space-3); }

.review-item { border: 1px solid var(--v2-border-2); border-radius: var(--v2-radius-md); overflow: hidden; }
.ri-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--v2-space-4);
  padding: var(--v2-space-3) var(--v2-space-4);
  background: var(--v2-bg-sunken);
  cursor: pointer;
  flex-wrap: wrap;
}
.ri-title-row { display: flex; align-items: center; gap: var(--v2-space-3); min-width: 0; flex: 1; }
.ri-title { font-size: var(--v2-fs-4); font-weight: 600; margin: 0; }
.ri-index-hidden { display: none; }
.ri-rate-bar {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: var(--v2-space-2);
  padding: var(--v2-space-3) var(--v2-space-4);
  border-top: 1px solid var(--v2-border-2);
}

.compare-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: var(--v2-space-4);
  padding: 0 var(--v2-space-4) var(--v2-space-4);
}
.cmp-col { border: 1px solid var(--v2-border-2); border-radius: var(--v2-radius-sm); padding: var(--v2-space-4); }
.cmp-col.mine { background: var(--v2-bg-sunken); }
.cmp-col.ref { background: var(--v2-bg-card); }
.cmp-col h5 { font-size: var(--v2-fs-3); margin: 0 0 var(--v2-space-3); color: var(--v2-text-2); }
.empty-ans { margin: 0; }
.ref-sub { font-size: var(--v2-fs-2); font-weight: 600; color: var(--v2-brand); margin: var(--v2-space-2) 0; }
.deep-collapse { margin: var(--v2-space-3) 0; }
.ref-sk { display: flex; flex-direction: column; gap: var(--v2-space-2); }
.sk-line { height: 44px; }

@media (min-width: 1920px) {
  .summary-grid { grid-template-columns: 360px 360px minmax(0, 1fr); }
}
@media (max-width: 1365px) {
  .summary-grid { grid-template-columns: 300px minmax(0, 1fr); }
  .summary-grid > :last-child { grid-column: 1 / -1; }
}
@media (max-width: 900px) {
  .summary-grid, .compare-grid { grid-template-columns: minmax(0, 1fr); }
  .summary-grid > :last-child { grid-column: auto; }
}
</style>
