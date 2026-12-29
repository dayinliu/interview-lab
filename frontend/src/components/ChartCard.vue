<script setup lang="ts">
/**
 * ECharts 图表容器卡片
 * - 自动 ResizeObserver 响应容器尺寸
 * - 监听主题 store：深/浅色切换时销毁重建（option 中的色值来自 theme.getCssVar，重建后自然换肤）
 * - 传入 option 即渲染；loading 态显示骨架
 */
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import * as echarts from 'echarts'
import type { EChartsOption } from 'echarts'
import { useThemeStore } from '@/stores/theme'

const props = withDefaults(
  defineProps<{
    title?: string
    subtitle?: string
    option: EChartsOption | null
    height?: number
    loading?: boolean
    /** option 为空时的占位文案 */
    emptyText?: string
  }>(),
  { height: 280, loading: false, emptyText: '暂无数据', subtitle: '' },
)

const theme = useThemeStore()
const chartEl = ref<HTMLDivElement | null>(null)
let chart: echarts.ECharts | null = null
let resizeObserver: ResizeObserver | null = null

function createChart(): void {
  if (!chartEl.value) return
  chart = echarts.init(chartEl.value)
  if (props.option) chart.setOption(props.option)
}

function disposeChart(): void {
  chart?.dispose()
  chart = null
}

function applyOption(option: EChartsOption | null): void {
  if (!chart || !option) return
  chart.setOption(option, { notMerge: true })
}

// 容器尺寸变化 → 自适应
onMounted(() => {
  createChart()
  if (chartEl.value && typeof ResizeObserver !== 'undefined') {
    resizeObserver = new ResizeObserver(() => chart?.resize())
    resizeObserver.observe(chartEl.value)
  }
})

// 深浅色切换：销毁重建（父组件 watch theme 重算 option，两步协同完成换肤）
watch(
  () => theme.theme,
  () => {
    disposeChart()
    createChart()
  },
)

// 数据/option 更新
watch(
  () => props.option,
  (opt) => {
    if (chart && opt) applyOption(opt)
    else if (!chart && opt) createChart()
  },
  { deep: true },
)

onBeforeUnmount(() => {
  resizeObserver?.disconnect()
  resizeObserver = null
  disposeChart()
})

defineExpose({
  /** 拿到原生实例（导出图片等特殊场景） */
  getInstance: () => chart,
})
</script>

<template>
  <section class="v2-card chart-card">
    <header v-if="title" class="v2-card-hd">
      <div>
        <h3>{{ title }}</h3>
        <span v-if="subtitle" class="sub">{{ subtitle }}</span>
      </div>
      <slot name="extra" />
    </header>
    <div class="chart-body" :style="{ height: `${height}px` }">
      <div v-show="!loading && option" ref="chartEl" class="chart-canvas" />
      <div v-if="loading" class="chart-loading v2-skeleton" />
      <div v-else-if="!option" class="chart-empty muted small">{{ emptyText }}</div>
    </div>
    <footer v-if="$slots.footer" class="chart-footer">
      <slot name="footer" />
    </footer>
  </section>
</template>

<style scoped>
.chart-card {
  min-width: 0;
}
.chart-body {
  position: relative;
  padding: var(--v2-space-4);
}
.chart-canvas {
  width: 100%;
  height: 100%;
}
.chart-loading {
  width: 100%;
  height: 100%;
}
.chart-empty {
  height: 100%;
  display: grid;
  place-items: center;
}
.chart-footer {
  padding: var(--v2-space-2) var(--v2-space-6) var(--v2-space-4);
  border-top: 1px solid var(--v2-border-2);
  font-size: var(--v2-fs-1);
  color: var(--v2-text-3);
}
</style>
