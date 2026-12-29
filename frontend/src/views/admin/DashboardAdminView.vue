<script setup lang="ts">
/**
 * A1 运营驾驶舱（O1~O3）：六类核心指标卡 + 30 天五指标多序列趋势（ChartCard）+
 * 题库岗位分布图 + 运营待办清单（可点击跳转对应处理页并携带筛选参数）。
 * 图表色值全部经 theme.getCssVar 动态读取，深浅色切换自动重建换肤。
 */
import { computed, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { CaretBottom, CaretTop, Refresh } from '@element-plus/icons-vue'
import PageHeader from '@/components/PageHeader.vue'
import ChartCard from '@/components/ChartCard.vue'
import type { EChartsOption } from 'echarts'
import { adminOverview, adminTrend, adminTodos } from '@/api/admin'
import type { AdminOverviewVO, AdminTodoVO, AdminTrendPoint } from '@/api/types'
import { useThemeStore } from '@/stores/theme'

const router = useRouter()
const theme = useThemeStore()

const overview = ref<AdminOverviewVO | null>(null)
const trend = ref<AdminTrendPoint[] | null>(null)
const todos = ref<AdminTodoVO[]>([])
const loading = ref(false)
const trendDays = ref<7 | 30 | 60 | 90>(30)

async function loadTrend(): Promise<void> {
  try {
    trend.value = await adminTrend(trendDays.value)
  } catch {
    /* 错误提示已由 http 全局处理 */
  }
}

async function loadAll(): Promise<void> {
  loading.value = true
  try {
    const [ov, todo] = await Promise.all([adminOverview(), adminTodos()])
    overview.value = ov
    todos.value = todo
    await loadTrend()
  } catch {
    /* 同上 */
  } finally {
    loading.value = false
  }
}

onMounted(() => {
  void loadAll()
})

watch(trendDays, () => {
  void loadTrend()
})

/* ---------------- 指标卡 ---------------- */

interface MetricTile {
  key: string
  label: string
  value: string
  desc: string
  /** 主数值强调色（默认文本色；qc 阻断 > 0 时标红） */
  danger?: boolean
  /** 可点击跳转的管理页 */
  to?: string
}

const fmt = (n: number): string => n.toLocaleString('zh-CN')

const tiles = computed<MetricTile[]>(() => {
  const ov = overview.value
  if (!ov) return []
  const posBrief = Object.entries(ov.bank.byPosition)
    .map(([k, v]) => `${k} ${fmt(v)}`)
    .join(' / ')
  return [
    {
      key: 'users',
      label: '注册用户',
      value: fmt(ov.users.total),
      desc: `今日新增 +${fmt(ov.users.newToday)}`,
      to: '/admin/users',
    },
    {
      key: 'bank',
      label: '题库总量',
      value: fmt(ov.bank.total),
      desc: posBrief ? `分布：${posBrief}` : '暂无岗位分布',
      to: '/admin/questions',
    },
    {
      key: 'learning',
      label: '近 7 日活跃学习者',
      value: fmt(ov.learning.activeUsers7d),
      desc: `累计学习 ${fmt(ov.learning.learnedTotal)} 题`,
    },
    {
      key: 'exam',
      label: '模拟考试场次',
      value: fmt(ov.exam.attemptTotal),
      desc: `今日 +${fmt(ov.exam.todayAttempts)}`,
      to: '/admin/exams',
    },
    {
      key: 'ai',
      label: '今日 AI 调用',
      value: fmt(ov.ai.todayCalls),
      desc: '问答 + 面试合计',
      to: '/admin/settings',
    },
    {
      key: 'qc',
      label: '质检阻断',
      value: fmt(ov.qc.blocking),
      desc: ov.qc.blocking > 0 ? '存在阻断级问题，阻塞上架' : '无阻断级问题',
      danger: ov.qc.blocking > 0,
      to: '/admin/qc?status=0&severity=3',
    },
  ]
})

/* ---------------- O2 趋势图（五指标多序列） ---------------- */

const TREND_SERIES: { key: keyof AdminTrendPoint; name: string; slot: number }[] = [
  { key: 'newUsers', name: '新用户', slot: 1 },
  { key: 'newQuestions', name: '新题目', slot: 2 },
  { key: 'learnOps', name: '学习题次', slot: 3 },
  { key: 'aiCalls', name: 'AI 调用', slot: 4 },
  { key: 'examAttempts', name: '考试场次', slot: 5 },
]

const trendOption = computed<EChartsOption | null>(() => {
  void theme.theme // 建立响应依赖：深浅色切换时重算 option（ChartCard 协同重建）
  const pts = trend.value
  if (!pts || pts.length === 0) return null
  const chart = (n: number): string => theme.getCssVar(`--v2-chart-${n}`)
  const axisLabel = { color: theme.getCssVar('--v2-text-3'), fontSize: 11 }
  return {
    color: TREND_SERIES.map((s) => chart(s.slot)),
    tooltip: {
      trigger: 'axis',
      backgroundColor: theme.getCssVar('--v2-bg-card'),
      borderColor: theme.getCssVar('--v2-border-1'),
      textStyle: { color: theme.getCssVar('--v2-text-1'), fontSize: 12 },
    },
    legend: {
      top: 0,
      icon: 'roundRect',
      itemWidth: 12,
      itemHeight: 8,
      itemGap: 14,
      textStyle: { color: theme.getCssVar('--v2-text-2'), fontSize: 12 },
    },
    grid: { left: 8, right: 12, top: 34, bottom: 0, containLabel: true },
    xAxis: {
      type: 'category',
      boundaryGap: false,
      data: pts.map((p) => p.date.slice(5)),
      axisLine: { lineStyle: { color: theme.getCssVar('--v2-chart-axis') } },
      axisTick: { show: false },
      axisLabel,
    },
    yAxis: [
      {
        type: 'value',
        minInterval: 1,
        splitLine: { lineStyle: { color: theme.getCssVar('--v2-chart-grid') } },
        axisLabel,
      },
    ],
    series: TREND_SERIES.map((s) => ({
      name: s.name,
      type: 'line' as const,
      smooth: true,
      symbol: 'circle' as const,
      symbolSize: 5,
      showSymbol: false,
      data: pts.map((p) => p[s.key] as number),
    })),
  }
})

/* ---------------- 题库岗位分布（O1 byPosition） ---------------- */

const posOption = computed<EChartsOption | null>(() => {
  void theme.theme
  const by = overview.value?.bank.byPosition
  if (!by) return null
  const keys = Object.keys(by)
  if (keys.length === 0) return null
  const axisLabel = { color: theme.getCssVar('--v2-text-3'), fontSize: 11 }
  return {
    tooltip: {
      trigger: 'axis',
      backgroundColor: theme.getCssVar('--v2-bg-card'),
      borderColor: theme.getCssVar('--v2-border-1'),
      textStyle: { color: theme.getCssVar('--v2-text-1'), fontSize: 12 },
    },
    grid: { left: 8, right: 12, top: 12, bottom: 0, containLabel: true },
    xAxis: {
      type: 'category',
      data: keys,
      axisTick: { show: false },
      axisLine: { lineStyle: { color: theme.getCssVar('--v2-chart-axis') } },
      axisLabel,
    },
    yAxis: [
      {
        type: 'value',
        minInterval: 1,
        splitLine: { lineStyle: { color: theme.getCssVar('--v2-chart-grid') } },
        axisLabel,
      },
    ],
    series: [
      {
        name: '题目数',
        type: 'bar',
        barMaxWidth: 28,
        itemStyle: { color: theme.getCssVar('--v2-chart-2'), borderRadius: [4, 4, 0, 0] },
        label: { show: true, position: 'top' as const, color: theme.getCssVar('--v2-text-2'), fontSize: 11 },
        data: keys.map((k) => by[k]),
      },
    ],
  }
})

/* ---------------- O3 待办清单 ---------------- */

interface TodoMeta {
  label: string
  desc: string
  to: string
  tag: 'danger' | 'warning' | 'info'
}

const TODO_META: Record<AdminTodoVO['type'], TodoMeta> = {
  QC_BLOCKING: {
    label: '质检阻断条目',
    desc: '阻断级问题待修复，修复解除上架门禁',
    to: '/admin/qc?status=0&severity=3',
    tag: 'danger',
  },
  IMPORT_FAILED: {
    label: '导入失败批次',
    desc: '文件级 / 行级错误，修复后重新导入',
    to: '/admin/import',
    tag: 'warning',
  },
  DRAFT_PENDING: {
    label: '待完成草稿题',
    desc: '草稿未上架，补全 9 维题解后发布',
    to: '/admin/questions?qStatus=0',
    tag: 'info',
  },
}

const todoRows = computed<AdminTodoVO['type'][]>(() => {
  const known = Object.keys(TODO_META) as AdminTodoVO['type'][]
  const extra = todos.value.filter((t) => !known.includes(t.type)).map((t) => t.type)
  return [...known, ...extra]
})

function todoMeta(type: AdminTodoVO['type']): TodoMeta {
  return TODO_META[type] ?? { label: type, desc: '待处理事项', to: '/admin/dashboard', tag: 'info' }
}

function todoCount(type: AdminTodoVO['type']): number {
  return todos.value.find((t) => t.type === type)?.count ?? 0
}

function goTodo(to: string): void {
  void router.push(to)
}
</script>

<template>
  <div>
    <PageHeader title="运营驾驶舱" subtitle="SaaS 运营总览：题库 / 用户 / 学习 / 考试 / AI / 质检六维指标（O1~O3）">
      <template #actions>
        <el-select v-model="trendDays" class="days-sel" size="small">
          <el-option :value="7" label="近 7 天" />
          <el-option :value="30" label="近 30 天" />
          <el-option :value="60" label="近 60 天" />
          <el-option :value="90" label="近 90 天" />
        </el-select>
        <el-button :icon="Refresh" size="small" :loading="loading" @click="loadAll">刷新</el-button>
      </template>
    </PageHeader>

    <!-- 六类核心指标卡 -->
    <div v-if="overview" class="tile-grid">
      <component
        :is="t.to ? 'button' : 'div'"
        v-for="t in tiles"
        :key="t.key"
        class="tile v2-card"
        :class="{ clickable: !!t.to }"
        :type="t.to ? 'button' : undefined"
        @click="t.to && goTodo(t.to)"
      >
        <span class="tile-label">{{ t.label }}</span>
        <span class="tile-value" :class="{ danger: t.danger }">{{ t.value }}</span>
        <span class="tile-desc">{{ t.desc }}</span>
        <el-icon v-if="t.to" class="tile-arrow"><CaretTop /></el-icon>
      </component>
    </div>
    <div v-else class="tile-grid">
      <div v-for="i in 6" :key="i" class="tile v2-card">
        <span class="tile-label v2-skeleton">&nbsp;</span>
        <span class="tile-value v2-skeleton">&nbsp;</span>
        <span class="tile-desc v2-skeleton">&nbsp;</span>
      </div>
    </div>

    <!-- 趋势 + 待办 / 岗位分布 -->
    <div class="dash-grid">
      <ChartCard
        title="运营趋势"
        :subtitle="`近 ${trendDays} 天五指标`"
        :option="trendOption"
        :loading="loading"
        :height="340"
        empty-text="暂无趋势数据"
      />

      <div class="right-col">
        <section class="v2-card">
          <header class="v2-card-hd">
            <h3>运营待办</h3>
            <span class="sub">点击直达处理页并带筛选</span>
          </header>
          <div class="todo-list">
            <button
              v-for="type of todoRows"
              :key="type"
              type="button"
              class="todo-item"
              @click="goTodo(todoMeta(type).to)"
            >
              <span class="v2-tag" :class="`v2-tag-${todoMeta(type).tag === 'info' ? 'brand' : todoMeta(type).tag}`">
                {{ todoCount(type) }}
              </span>
              <span class="flex1 todo-text">
                <b>{{ todoMeta(type).label }}</b>
                <span class="small muted">{{ todoMeta(type).desc }}</span>
              </span>
              <el-icon class="muted"><CaretBottom /></el-icon>
            </button>
            <div v-if="todos.length === 0 && !loading" class="small muted todo-empty">所有待办已清零 🎉</div>
          </div>
        </section>

        <ChartCard
          title="题库岗位分布"
          :option="posOption"
          :loading="loading"
          :height="220"
          empty-text="暂无岗位数据"
        />
      </div>
    </div>
  </div>
</template>

<style scoped>
.days-sel {
  width: 110px;
}

/* 六卡：1920 六列 / 1366 三列 / 手机两列 */
.tile-grid {
  display: grid;
  gap: var(--v2-space-4);
  grid-template-columns: repeat(6, minmax(0, 1fr));
  margin-bottom: var(--v2-space-5);
}
@media (max-width: 1365px) {
  .tile-grid {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
}
@media (max-width: 767px) {
  .tile-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

.tile {
  position: relative;
  display: flex;
  flex-direction: column;
  gap: var(--v2-space-1);
  padding: var(--v2-space-4) var(--v2-space-5);
  text-align: left;
  min-width: 0;
}
button.tile {
  border: inherit;
  font: inherit;
  color: inherit;
  cursor: pointer;
  transition: box-shadow 0.15s ease, transform 0.15s ease;
}
button.tile.clickable:hover {
  box-shadow: var(--v2-shadow-md);
  transform: translateY(-1px);
}
.tile-label {
  font-size: var(--v2-fs-2);
  color: var(--v2-text-3);
}
.tile-value {
  font-size: var(--v2-fs-7);
  font-weight: 700;
  line-height: var(--v2-lh-tight);
  color: var(--v2-text-1);
  font-variant-numeric: tabular-nums;
}
.tile-value.danger {
  color: var(--v2-danger);
}
.tile-desc {
  font-size: var(--v2-fs-1);
  color: var(--v2-text-3);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.tile-arrow {
  position: absolute;
  right: var(--v2-space-3);
  top: var(--v2-space-3);
  color: var(--v2-text-4);
}
.tile .v2-skeleton {
  display: block;
  height: 1em;
  width: 70%;
}

.dash-grid {
  display: grid;
  gap: var(--v2-space-5);
  grid-template-columns: minmax(0, 2fr) minmax(0, 1fr);
}
@media (max-width: 1365px) {
  .dash-grid {
    grid-template-columns: minmax(0, 1fr);
  }
}
.right-col {
  display: flex;
  flex-direction: column;
  gap: var(--v2-space-5);
  min-width: 0;
}

.todo-list {
  display: flex;
  flex-direction: column;
}
.todo-item {
  display: flex;
  align-items: center;
  gap: var(--v2-space-3);
  width: 100%;
  padding: var(--v2-space-3) var(--v2-space-5);
  border: none;
  background: transparent;
  border-bottom: 1px solid var(--v2-border-2);
  cursor: pointer;
  text-align: left;
  font: inherit;
  color: inherit;
}
.todo-item:last-of-type {
  border-bottom: none;
}
.todo-item:hover {
  background: var(--v2-bg-subtle);
}
.todo-text {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.todo-text b {
  font-size: var(--v2-fs-3);
  color: var(--v2-text-1);
}
.todo-empty {
  padding: var(--v2-space-5);
  text-align: center;
}
</style>
