<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { Refresh } from '@element-plus/icons-vue'
import type { EChartsOption } from 'echarts'
import PageHeader from '@/components/PageHeader.vue'
import EmptyState from '@/components/EmptyState.vue'
import ChartCard from '@/components/ChartCard.vue'
import { learningDashboard } from '@/api/learning'
import { useThemeStore } from '@/stores/theme'
import { ApiError } from '@/utils/http'
import type { LearningDashboardVO } from '@/api/types'

const router = useRouter()
const theme = useThemeStore()

const loading = ref(true)
const refreshing = ref(false)
const errorMsg = ref('')
const data = ref<LearningDashboardVO | null>(null)

function localDateStr(d: Date): string {
  const y = d.getFullYear()
  const m = String(d.getMonth() + 1).padStart(2, '0')
  const day = String(d.getDate()).padStart(2, '0')
  return `${y}-${m}-${day}`
}

const range = computed(() => {
  const end = new Date()
  const start = new Date(end)
  start.setDate(start.getDate() - 89)
  return { start: localDateStr(start), end: localDateStr(end) }
})

const totalMasterRate = computed(() => {
  const radar = data.value?.categoryRadar ?? []
  if (!radar.length) return 0
  const sum = radar.reduce((acc, item) => acc + (Number(item.masterRate) || 0), 0)
  return Math.round((sum / radar.length) * 10) / 10
})

const maxHeatCount = computed(() => {
  const points = data.value?.heatmap ?? []
  return points.reduce((max, p) => Math.max(max, p.count), 0)
})

const heatmapOption = computed<EChartsOption | null>(() => {
  void theme.theme
  const points = data.value?.heatmap ?? []
  if (!points.length) return null
  const cText3 = theme.getCssVar('--v2-text-3')
  const cText2 = theme.getCssVar('--v2-text-2')
  const cBorder = theme.getCssVar('--v2-border-2')
  const cBg = theme.getCssVar('--v2-bg-card')
  const cZero = theme.getCssVar('--v2-bg-subtle')
  const seq1 = theme.getCssVar('--v2-seq-1')
  const seq2 = theme.getCssVar('--v2-seq-2')
  const seq3 = theme.getCssVar('--v2-seq-3')
  const seq4 = theme.getCssVar('--v2-seq-4')
  const seq5 = theme.getCssVar('--v2-seq-5')

  // 依据最大活跃量动态切分 5 档顺序色阶
  const peak = Math.max(5, maxHeatCount.value)
  const s1Max = Math.max(1, Math.round(peak * 0.2))
  const s2Max = Math.max(s1Max + 1, Math.round(peak * 0.4))
  const s3Max = Math.max(s2Max + 1, Math.round(peak * 0.6))
  const s4Max = Math.max(s3Max + 1, Math.round(peak * 0.8))

  return {
    animationDuration: 300,
    tooltip: {
      backgroundColor: cBg,
      borderColor: cBorder,
      textStyle: { color: cText2 },
      formatter: (params) => {
        const p = params as { value?: [string, number] }
        const pair = p.value
        return pair ? `${pair[0]}<br/>学习动作：<b>${pair[1]}</b> 次` : ''
      },
    },
    visualMap: {
      show: false,
      type: 'piecewise',
      dimension: 1,
      pieces: [
        { value: 0, color: cZero },
        { min: 1, max: s1Max, color: seq1 },
        { min: s1Max + 1, max: s2Max, color: seq2 },
        { min: s2Max + 1, max: s3Max, color: seq3 },
        { min: s3Max + 1, max: s4Max, color: seq4 },
        { min: s4Max + 1, color: seq5 },
      ],
    },
    calendar: {
      top: 34,
      left: 42,
      right: 16,
      bottom: 12,
      range: [range.value.start, range.value.end],
      cellSize: ['auto', 16],
      splitLine: { lineStyle: { color: cBg, width: 3 } },
      itemStyle: { color: cZero, borderColor: cBg, borderWidth: 2, borderRadius: 3 },
      dayLabel: { color: cText3, fontSize: 11, firstDay: 1, nameMap: ['日', '一', '二', '三', '四', '五', '六'] },
      monthLabel: { color: cText3, fontSize: 11 },
      yearLabel: { show: false },
    },
    series: [
      {
        type: 'heatmap',
        coordinateSystem: 'calendar',
        data: points.map((p) => [p.date, p.count]),
        itemStyle: { borderRadius: 3 },
      },
    ],
  } as EChartsOption
})

const radarOption = computed<EChartsOption | null>(() => {
  void theme.theme
  const radar = data.value?.categoryRadar ?? []
  if (!radar.length) return null
  const cText2 = theme.getCssVar('--v2-text-2')
  const cGrid = theme.getCssVar('--v2-chart-grid')
  const cAxis = theme.getCssVar('--v2-chart-axis')
  const cBrand = theme.getCssVar('--v2-chart-1')
  const cBg = theme.getCssVar('--v2-bg-card')
  const cBorder = theme.getCssVar('--v2-border-2')

  return {
    tooltip: {
      backgroundColor: cBg,
      borderColor: cBorder,
      textStyle: { color: cText2 },
    },
    radar: {
      center: ['50%', '52%'],
      radius: '68%',
      indicator: radar.map((r) => ({ name: r.categoryName, max: 100 })),
      axisName: { color: cText2, fontSize: 12 },
      splitArea: { areaStyle: { color: ['transparent', 'transparent'] } },
      splitLine: { lineStyle: { color: cGrid } },
      axisLine: { lineStyle: { color: cAxis } },
    },
    series: [
      {
        type: 'radar',
        data: [
          {
            value: radar.map((r) => Number(r.masterRate) || 0),
            name: '掌握度（%）',
            areaStyle: { color: cBrand, opacity: 0.18 },
            lineStyle: { color: cBrand, width: 2 },
            itemStyle: { color: cBrand },
            symbolSize: 5,
          },
        ],
      },
    ],
  } as EChartsOption
})

const trendOption = computed<EChartsOption | null>(() => {
  void theme.theme
  const trend = data.value?.trend ?? []
  if (!trend.length) return null
  const cText2 = theme.getCssVar('--v2-text-2')
  const cText3 = theme.getCssVar('--v2-text-3')
  const cGrid = theme.getCssVar('--v2-chart-grid')
  const cBg = theme.getCssVar('--v2-bg-card')
  const cBorder = theme.getCssVar('--v2-border-2')
  const c1 = theme.getCssVar('--v2-chart-1')
  const c2 = theme.getCssVar('--v2-chart-3')

  return {
    grid: { left: 40, right: 20, top: 48, bottom: 34 },
    legend: { top: 4, right: 8, textStyle: { color: cText2 }, itemWidth: 14 },
    tooltip: {
      trigger: 'axis',
      backgroundColor: cBg,
      borderColor: cBorder,
      textStyle: { color: cText2 },
    },
    xAxis: {
      type: 'category',
      data: trend.map((t) => t.date.slice(5)),
      axisLabel: { color: cText3, fontSize: 11 },
      axisLine: { lineStyle: { color: cGrid } },
    },
    yAxis: {
      type: 'value',
      minInterval: 1,
      axisLabel: { color: cText3, fontSize: 11 },
      splitLine: { lineStyle: { color: cGrid } },
    },
    series: [
      {
        name: '新学题目',
        type: 'bar',
        barMaxWidth: 18,
        itemStyle: { color: c1, borderRadius: [3, 3, 0, 0] },
        data: trend.map((t) => t.learned),
      },
      {
        name: '复习次数',
        type: 'line',
        smooth: true,
        symbolSize: 6,
        lineStyle: { color: c2, width: 2 },
        itemStyle: { color: c2 },
        data: trend.map((t) => t.reviews),
      },
    ],
  } as EChartsOption
})

const sortedRadar = computed(() =>
  [...(data.value?.categoryRadar ?? [])].sort((a, b) => a.masterRate - b.masterRate),
)

async function loadData(silent = false): Promise<void> {
  if (silent) refreshing.value = true
  else loading.value = true
  errorMsg.value = ''
  try {
    data.value = await learningDashboard()
  } catch (err) {
    errorMsg.value = err instanceof ApiError ? `${err.message}（错误码 ${String(err.code)}）` : '学习数据加载失败，请稍后重试'
  } finally {
    loading.value = false
    refreshing.value = false
  }
}

onMounted(() => {
  void loadData()
})
</script>

<template>
  <div class="analytics-page">
    <PageHeader title="学习数据" subtitle="90 天学习热力 · 近 30 天新学与复习趋势 · 分类掌握度全景">
      <template #actions>
        <el-button :icon="Refresh" :loading="refreshing || loading" @click="loadData(true)">刷新数据</el-button>
      </template>
    </PageHeader>

    <div v-if="loading" class="loading-wrap">
      <div class="grid grid-4 kpi-skeleton">
        <div v-for="n in 4" :key="n" class="v2-card v2-card-pad"><div class="v2-skeleton sk-kpi" /></div>
      </div>
      <div class="v2-card v2-card-pad"><div class="v2-skeleton sk-chart" /></div>
    </div>

    <div v-else-if="errorMsg" class="v2-card">
      <EmptyState glyph="!" :description="errorMsg">
        <template #action>
          <el-button type="primary" @click="loadData()">重新加载</el-button>
        </template>
      </EmptyState>
    </div>

    <template v-else-if="data">
      <!-- KPI 卡 -->
      <section class="grid grid-4 kpi-grid">
        <div class="v2-card kpi-card">
          <span class="kpi-label">连续学习天数</span>
          <div class="kpi-value streak">{{ data.streakDays }} <small>天</small></div>
          <span class="kpi-sub">坚持每日学习，点亮热力日历</span>
        </div>
        <div class="v2-card kpi-card">
          <span class="kpi-label">总掌握率</span>
          <div class="kpi-value master">{{ totalMasterRate }}<small>%</small></div>
          <div class="v2-progress success"><i :style="{ width: `${Math.min(100, totalMasterRate)}%` }" /></div>
        </div>
        <div class="v2-card kpi-card">
          <span class="kpi-label">累计已学题目</span>
          <div class="kpi-value">{{ data.totalLearned }} <small>题</small></div>
          <span class="kpi-sub">复习队列中 {{ data.reviewingCount }} 题</span>
        </div>
        <div class="v2-card kpi-card">
          <span class="kpi-label">待攻克错题</span>
          <div class="kpi-value wrong">{{ data.wrongOpen }} <small>题</small></div>
          <span class="kpi-sub">收藏 {{ data.favoriteCount }} · 笔记 {{ data.noteCount }}</span>
        </div>
      </section>

      <!-- 热力图整行 -->
      <div class="heatmap-row">
        <ChartCard
          title="近 90 天学习热力日历"
          subtitle="按每日学习动作次数着色，颜色越深代表投入越多"
          :option="heatmapOption"
          :height="230"
          empty-text="暂无近 90 天学习数据"
        >
          <template #footer>
            <div class="row-between wrap legend-row">
              <span>区间：{{ range.start }} 至 {{ range.end }} · 单日最高 {{ maxHeatCount }} 次</span>
              <div class="row hm-legend">
                <span>少</span>
                <i style="background: var(--v2-bg-subtle)" />
                <i style="background: var(--v2-seq-1)" />
                <i style="background: var(--v2-seq-2)" />
                <i style="background: var(--v2-seq-3)" />
                <i style="background: var(--v2-seq-4)" />
                <i style="background: var(--v2-seq-5)" />
                <span>多</span>
              </div>
            </div>
          </template>
        </ChartCard>
      </div>

      <!-- 趋势 + 雷达 -->
      <div class="chart-grid">
        <ChartCard
          title="近 30 天学习趋势"
          subtitle="新学题目（柱）与复习动作（线）对照"
          :option="trendOption"
          :height="320"
          empty-text="近 30 天暂无学习记录，去刷题打卡吧"
        />
        <ChartCard
          title="分类掌握度雷达"
          :subtitle="`共 ${data.categoryRadar.length} 个分类 · 平均掌握率 ${totalMasterRate}%`"
          :option="radarOption"
          :height="320"
          empty-text="暂无分类掌握度数据"
        />
      </div>

      <!-- 掌握明细 + 快捷行动 -->
      <div class="bottom-grid">
        <section class="v2-card">
          <div class="v2-card-hd">
            <div>
              <h3>分类掌握度明细</h3>
              <span class="sub">按掌握率从低到高排序，优先补强薄弱项</span>
            </div>
          </div>
          <div v-if="sortedRadar.length" class="mastery-list">
            <div v-for="c in sortedRadar" :key="c.categoryId" class="mastery-item">
              <div class="row-between">
                <span class="m-name">{{ c.categoryName }}</span>
                <span class="mono small m-val">{{ c.masterRate }}%</span>
              </div>
              <div class="v2-progress" :class="c.masterRate >= 80 ? 'success' : c.masterRate >= 60 ? 'warning' : ''">
                <i :style="{ width: `${Math.min(100, Math.max(0, Number(c.masterRate) || 0))}%` }" />
              </div>
            </div>
          </div>
          <EmptyState v-else description="暂无分类数据" />
        </section>

        <section class="v2-card action-card">
          <div class="v2-card-hd"><h3>针对性提升建议</h3></div>
          <div class="action-body">
            <div class="tip-block">
              <span class="v2-tag v2-tag-danger">薄弱突破</span>
              <p v-if="sortedRadar[0]">当前最薄弱分类为「{{ sortedRadar[0].categoryName }}」（{{ sortedRadar[0].masterRate }}%），建议集中攻克。</p>
              <p v-else>多完成题目学习后，这里会为你定位最薄弱的分类。</p>
            </div>
            <div class="tip-block">
              <span class="v2-tag v2-tag-warning">间隔复习</span>
              <p>有 {{ data.reviewingCount }} 道题处于复习周期中，按时完成 SRS 复习可显著提升长期记忆留存。</p>
            </div>
            <div class="action-links">
              <el-button type="primary" @click="router.push('/review')">今日复习</el-button>
              <el-button @click="router.push('/wrong')">错题本</el-button>
              <el-button @click="router.push('/drill')">随机刷题</el-button>
            </div>
          </div>
        </section>
      </div>
    </template>
  </div>
</template>

<style scoped>
.loading-wrap { display: flex; flex-direction: column; gap: var(--v2-space-5); }
.sk-kpi { height: 88px; }
.sk-chart { height: 280px; }

.kpi-grid { margin-bottom: var(--v2-space-5); }
.kpi-card { padding: var(--v2-space-5); display: flex; flex-direction: column; gap: var(--v2-space-2); }
.kpi-label { font-size: var(--v2-fs-2); color: var(--v2-text-3); }
.kpi-value {
  font-size: var(--v2-fs-7);
  font-weight: 700;
  line-height: var(--v2-lh-tight);
  font-variant-numeric: tabular-nums;
  color: var(--v2-text-1);
}
.kpi-value small { font-size: var(--v2-fs-3); font-weight: 400; color: var(--v2-text-3); }
.kpi-value.streak { color: var(--v2-chart-2); }
.kpi-value.master { color: var(--v2-brand); }
.kpi-value.wrong { color: var(--v2-danger); }
.kpi-sub { font-size: var(--v2-fs-1); color: var(--v2-text-3); }

.heatmap-row { margin-bottom: var(--v2-space-5); }
.legend-row { gap: var(--v2-space-2); }
.hm-legend { gap: 4px; }
.hm-legend i { width: 12px; height: 12px; border-radius: 3px; display: inline-block; border: 1px solid var(--v2-border-2); }

.chart-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.25fr) minmax(0, 1fr);
  gap: var(--v2-space-5);
  margin-bottom: var(--v2-space-5);
}

.bottom-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.5fr) minmax(0, 1fr);
  gap: var(--v2-space-5);
}
.mastery-list {
  padding: var(--v2-space-4) var(--v2-space-6);
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  column-gap: var(--v2-space-6);
  row-gap: var(--v2-space-4);
}
.mastery-item { display: flex; flex-direction: column; gap: 6px; }
.m-name { font-size: var(--v2-fs-3); color: var(--v2-text-1); }
.m-val { color: var(--v2-text-2); }

.action-body { padding: var(--v2-space-5); display: flex; flex-direction: column; gap: var(--v2-space-4); }
.tip-block { display: flex; flex-direction: column; align-items: flex-start; gap: var(--v2-space-2); }
.tip-block p { font-size: var(--v2-fs-2); color: var(--v2-text-2); margin: 0; }
.action-links { display: flex; flex-wrap: wrap; gap: var(--v2-space-2); margin-top: var(--v2-space-2); }

@media (max-width: 1365px) {
  .chart-grid, .bottom-grid { grid-template-columns: minmax(0, 1fr); }
}
@media (max-width: 767px) {
  .mastery-list { grid-template-columns: minmax(0, 1fr); }
}
</style>
