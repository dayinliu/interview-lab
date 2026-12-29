<script setup lang="ts">
/**
 * U15 路线详情（B9 详情 + R1 进度 + R2 阶段打勾）
 * - 分阶段时间轴：每阶段目标 + 已学/总数进度条
 * - 单题打勾 / 一键标记本阶段全部完成（R2）
 * - R1 需登录：未登录展示进度引导（路线内容本身匿名可看）
 */
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { routeDetail } from '@/api/bank'
import { listRecords, markRouteQuestionDone, routeProgress } from '@/api/learning'
import type { RouteDetailVO, RouteProgressVO, RouteStageVO } from '@/api/types'
import EmptyState from '@/components/EmptyState.vue'
import { useAuthStore } from '@/stores/auth'
import { usePositionStore } from '@/stores/position'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const pos = usePositionStore()

const slug = computed(() => String(route.params.slug ?? ''))

const loading = ref(false)
const error = ref('')
const data = ref<RouteDetailVO | null>(null)
const progress = ref<RouteProgressVO | null>(null)
const progressDenied = ref(false)
/** 正在批量标记的阶段 id 集合（按钮 loading） */
const markingStage = ref<number | null>(null)
/** 已完成题目标记（本地即时绿勾反馈 + 学习记录预填） */
const doneMap = reactive<Record<number, boolean>>({})

function isDone(id: number): boolean {
  return doneMap[id] === true
}

async function load(): Promise<void> {
  loading.value = true
  error.value = ''
  try {
    data.value = await routeDetail(slug.value)
    progress.value = null
    progressDenied.value = false
    if (auth.isLoggedIn) {
      try {
        progress.value = await routeProgress(data.value.route.id)
      } catch {
        progressDenied.value = true
      }
      try {
        const recs = await listRecords({ status: 1, page: 1, size: 100 })
        const routeQids = new Set(data.value.stages.flatMap((st) => st.items.map((it) => it.id)))
        for (const r of recs.list) if (routeQids.has(r.questionId)) doneMap[r.questionId] = true
      } catch {
        /* 学习记录预填失败不影响打勾操作 */
      }
    } else {
      progressDenied.value = true
    }
  } catch {
    error.value = '路线详情加载失败，请稍后重试'
  } finally {
    loading.value = false
  }
}

function pct(done: number, total: number): number {
  return total > 0 ? Math.round((done / total) * 100) : 0
}

function stageProg(stageId: number): { doneCount: number; total: number } {
  const hit = progress.value?.stages.find((s) => s.stageId === stageId)
  return hit ? { doneCount: hit.doneCount, total: hit.total } : { doneCount: 0, total: 0 }
}

function overallPct(): number {
  if (!progress.value) return 0
  return pct(progress.value.doneCount, progress.value.total)
}

function requireLogin(): boolean {
  if (auth.isLoggedIn) return true
  ElMessage.warning('登录后可同步路线进度')
  void router.push({ path: '/login', query: { redirect: route.fullPath } })
  return false
}

/** R2 标记单题完成 */
async function markDone(questionId: number): Promise<void> {
  if (!data.value || !requireLogin()) return
  try {
    await markRouteQuestionDone(data.value.route.id, questionId)
    doneMap[questionId] = true
    ElMessage.success('已标记完成，学习状态同步为已掌握')
    if (auth.isLoggedIn) progress.value = await routeProgress(data.value.route.id)
  } catch {
    /* 错误提示由 http 全局处理 */
  }
}

/** 一键标记本阶段全部题目完成（R2 循环调用） */
async function markStageAll(stage: RouteStageVO): Promise<void> {
  if (!data.value || !stage.items.length || !requireLogin()) return
  try {
    await ElMessageBox.confirm(
      `将把「${stage.name}」下的 ${stage.items.length} 道题全部标记为完成（学习状态同步为已掌握），确定继续？`,
      '标记本阶段完成',
      { type: 'warning', confirmButtonText: '全部标记', cancelButtonText: '再想想' },
    )
  } catch {
    return
  }
  markingStage.value = stage.id
  try {
    await Promise.all(stage.items.map((it) => markRouteQuestionDone(data.value!.route.id, it.id)))
    for (const it of stage.items) doneMap[it.id] = true
    ElMessage.success(`「${stage.name}」已全部标记完成`)
    progress.value = await routeProgress(data.value.route.id)
  } catch {
    /* 部分失败时以全局提示为准 */
  } finally {
    markingStage.value = null
  }
}

function goQuestion(id: number): void {
  void router.push({ name: 'question-detail', params: { id } })
}

onMounted(load)
</script>

<template>
  <div class="route-detail-page">
    <!-- 顶部返回 -->
    <div class="row-between back-bar">
      <el-button text @click="router.push({ name: 'routes' })">← 返回学习路线</el-button>
      <span class="v2-tag">岗位：{{ pos.current?.name ?? pos.currentCode }}</span>
    </div>

    <!-- 错误态 -->
    <div v-if="error" class="v2-card v2-card-pad error-box">
      <p class="muted">{{ error }}</p>
      <el-button size="small" type="primary" plain @click="load">重试</el-button>
    </div>

    <!-- 加载骨架 -->
    <template v-else-if="loading">
      <div class="v2-card v2-card-pad head-skeleton">
        <div class="v2-skeleton sk-h1" />
        <div class="v2-skeleton sk-line" />
        <div class="v2-skeleton sk-line short" />
      </div>
    </template>

    <!-- 空态 -->
    <EmptyState v-else-if="!data" description="路线不存在或已下线" glyph="🧭">
      <template #action>
        <el-button type="primary" @click="router.push({ name: 'routes' })">返回路线列表</el-button>
      </template>
    </EmptyState>

    <template v-else>
      <!-- 路线头卡 -->
      <header class="v2-card v2-card-pad head-card">
        <div class="row-between wrap">
          <div class="head-titles">
            <h1 class="head-name">{{ data.route.name }}</h1>
            <p v-if="data.route.description" class="muted small head-desc">{{ data.route.description }}</p>
          </div>
          <div class="head-stats">
            <div class="head-stat">
              <b>{{ data.stages.length }}</b>
              <span class="tiny muted">阶段</span>
            </div>
            <div class="head-stat">
              <b>{{ data.route.questionCount }}</b>
              <span class="tiny muted">题目</span>
            </div>
            <div class="head-stat">
              <b>{{ data.route.estDays }}</b>
              <span class="tiny muted">预计天数</span>
            </div>
          </div>
        </div>

        <!-- 总进度 -->
        <div class="overall">
          <div class="row-between small">
            <span class="muted">我的总进度</span>
            <span v-if="progress" class="progress-num">
              {{ progress.doneCount }}/{{ progress.total }} 题 · {{ overallPct() }}%
            </span>
            <span v-else class="muted small">
              {{ progressDenied ? '登录后同步我的路线进度' : '进度加载中…' }}
            </span>
          </div>
          <div class="v2-progress overall-bar">
            <i :style="{ width: `${overallPct()}%` }" />
          </div>
        </div>
      </header>

      <!-- 阶段时间轴 -->
      <ol class="timeline">
        <li v-for="(stage, si) in data.stages" :key="stage.id" class="v2-card stage-card">
          <div class="stage-head">
            <span class="stage-no" aria-hidden="true">{{ si + 1 }}</span>
            <div class="stage-titles flex1">
              <h3 class="stage-name">{{ stage.name }}</h3>
              <p v-if="stage.goal" class="muted small">{{ stage.goal }}</p>
            </div>
            <div class="stage-side">
              <span class="v2-tag" :class="stageProg(stage.id).doneCount >= stageProg(stage.id).total && stageProg(stage.id).total > 0 ? 'v2-tag-success' : ''">
                {{ stageProg(stage.id).doneCount }}/{{ stage.items.length || stageProg(stage.id).total }} 已学
              </span>
              <el-button
                size="small"
                type="primary"
                plain
                :loading="markingStage === stage.id"
                :disabled="!stage.items.length"
                @click="markStageAll(stage)"
              >
                一键标记本阶段完成
              </el-button>
            </div>
          </div>
          <div class="stage-bar-wrap">
            <div class="v2-progress" :class="{ success: stageProg(stage.id).total > 0 && stageProg(stage.id).doneCount >= stageProg(stage.id).total }">
              <i :style="{ width: `${pct(stageProg(stage.id).doneCount, stageProg(stage.id).total || stage.items.length)}%` }" />
            </div>
          </div>

          <ul class="stage-items">
            <li v-for="item in stage.items" :key="item.id" class="stage-item" @click="goQuestion(item.id)">
              <button
                type="button"
                class="ck"
                :class="{ on: isDone(item.id) }"
                :aria-label="`标记 ${item.title} 完成`"
                @click.stop="markDone(item.id)"
              >
                ✓
              </button>
              <span class="item-title flex1 truncate">{{ item.title }}</span>
              <span class="v2-tag" :class="`diff-${item.difficulty}`">{{ item.difficulty === 1 ? '简单' : item.difficulty === 2 ? '中等' : '困难' }}</span>
              <span class="v2-tag hide-sm" :class="`freq-${item.frequency}`">
                {{ item.frequency === 3 ? '高频' : item.frequency === 2 ? '常考' : '拓展' }}
              </span>
              <span class="tiny muted hide-sm">👁 {{ item.viewCount }}</span>
            </li>
          </ul>
        </li>
      </ol>
    </template>
  </div>
</template>

<style scoped>
.back-bar {
  margin-bottom: var(--v2-space-4);
}
.error-box {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--v2-space-4);
}

.head-skeleton .v2-skeleton + .v2-skeleton {
  margin-top: var(--v2-space-3);
}
.sk-h1 {
  height: 26px;
  width: 40%;
}
.sk-line {
  height: 12px;
  width: 100%;
}
.sk-line.short {
  width: 45%;
}

.head-card {
  display: flex;
  flex-direction: column;
  gap: var(--v2-space-5);
  margin-bottom: var(--v2-space-5);
}
.head-name {
  font-size: var(--v2-fs-6);
  font-weight: 700;
  color: var(--v2-text-1);
  line-height: var(--v2-lh-tight);
}
.head-desc {
  margin-top: var(--v2-space-2);
}
.head-stats {
  display: flex;
  gap: var(--v2-space-6);
}
.head-stat {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 2px;
}
.head-stat b {
  font-size: var(--v2-fs-5);
  font-weight: 700;
  color: var(--v2-text-1);
  font-variant-numeric: tabular-nums;
}

.overall {
  display: flex;
  flex-direction: column;
  gap: var(--v2-space-2);
}
.overall-bar {
  height: 8px;
}
.progress-num {
  color: var(--v2-brand);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

/* 时间轴 */
.timeline {
  list-style: none;
  position: relative;
  padding-left: var(--v2-space-5);
  display: flex;
  flex-direction: column;
  gap: var(--v2-space-4);
}
.timeline::before {
  content: '';
  position: absolute;
  left: 7px;
  top: var(--v2-space-6);
  bottom: var(--v2-space-6);
  width: 2px;
  background: var(--v2-border-2);
}
.stage-card {
  position: relative;
}
.stage-no {
  width: 28px;
  height: 28px;
  border-radius: var(--v2-radius-full);
  background: var(--v2-brand);
  color: var(--v2-on-brand);
  display: grid;
  place-items: center;
  font-weight: 700;
  font-size: var(--v2-fs-2);
  flex-shrink: 0;
  box-shadow: 0 0 0 4px var(--v2-bg-page);
}

.stage-head {
  display: flex;
  align-items: flex-start;
  gap: var(--v2-space-3);
  padding: var(--v2-space-4) var(--v2-space-5) 0;
}
.stage-name {
  font-size: var(--v2-fs-4);
  font-weight: 700;
  color: var(--v2-text-1);
}
.stage-side {
  display: flex;
  align-items: center;
  gap: var(--v2-space-3);
  flex-wrap: wrap;
  justify-content: flex-end;
}

.stage-bar-wrap {
  padding: var(--v2-space-3) var(--v2-space-5) 0;
}

.stage-items {
  list-style: none;
  padding: var(--v2-space-2) var(--v2-space-3) var(--v2-space-3);
}
.stage-item {
  display: flex;
  align-items: center;
  gap: var(--v2-space-3);
  padding: 9px var(--v2-space-3);
  border-radius: var(--v2-radius-sm);
  cursor: pointer;
  font-size: var(--v2-fs-3);
}
.stage-item:hover {
  background: var(--v2-bg-subtle);
}
.stage-item:hover .item-title {
  color: var(--v2-brand);
}
.item-title {
  color: var(--v2-text-1);
}

/* 打勾 */
.ck {
  width: 20px;
  height: 20px;
  border-radius: var(--v2-radius-sm);
  border: 1.5px solid var(--v2-border-1);
  background: var(--v2-bg-card);
  color: transparent;
  cursor: pointer;
  display: grid;
  place-items: center;
  font-size: 12px;
  flex-shrink: 0;
  padding: 0;
}
.ck:hover {
  border-color: var(--v2-success);
  color: var(--v2-text-4);
}
.ck.on {
  background: var(--v2-success);
  border-color: var(--v2-success);
  color: var(--v2-on-brand);
}

/* 难度 / 频度小标签 */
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
.freq-3 {
  color: var(--v2-frequency-high);
  font-weight: 600;
}
.freq-2 {
  color: var(--v2-frequency-mid);
}
.freq-1 {
  color: var(--v2-frequency-low);
}

@media (max-width: 767px) {
  .stage-head {
    flex-wrap: wrap;
  }
  .stage-side {
    width: 100%;
    justify-content: space-between;
  }
  .head-stats {
    gap: var(--v2-space-5);
  }
  .timeline {
    padding-left: var(--v2-space-3);
  }
}
</style>
