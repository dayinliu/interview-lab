<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Microphone, Refresh, ArrowRight, Trophy, Clock } from '@element-plus/icons-vue'
import PageHeader from '@/components/PageHeader.vue'
import EmptyState from '@/components/EmptyState.vue'
import { aiModel, aiQuota, listSessions } from '@/api/ai'
import { usePositionStore } from '@/stores/position'
import { ApiError } from '@/utils/http'
import type { AiModelVO, AiQuotaVO, AiSessionVO, Difficulty } from '@/api/types'

const router = useRouter()
const positionStore = usePositionStore()

const modelInfo = ref<AiModelVO | null>(null)
const quota = ref<AiQuotaVO | null>(null)
const quotaLoading = ref(true)

const form = reactive({ positionCode: 'java', difficulty: 2 as Difficulty, rounds: 5 })

const historyLoading = ref(true)
const historyError = ref('')
const history = ref<AiSessionVO[]>([])
const historyPage = ref(1)
const historySize = ref(10)
const historyTotal = ref(0)
const finishedIds = ref<number[]>(readFinishedIds())

const interviewRemaining = computed(() => {
  if (!quota.value) return null
  return Math.max(0, quota.value.interview.limit - quota.value.interview.used)
})
const availablePositions = computed(() => positionStore.positions.filter((p) => p.status === 1))

function readFinishedIds(): number[] {
  try {
    const raw = localStorage.getItem('v2-interview-finished')
    const arr: unknown = raw ? JSON.parse(raw) : []
    return Array.isArray(arr) ? arr.filter((x): x is number => typeof x === 'number') : []
  } catch {
    return []
  }
}

async function loadQuotaAndModel(): Promise<void> {
  quotaLoading.value = true
  try {
    const [q, m] = await Promise.allSettled([aiQuota(), aiModel()])
    if (q.status === 'fulfilled') quota.value = q.value
    if (m.status === 'fulfilled') modelInfo.value = m.value
  } finally {
    quotaLoading.value = false
  }
}

async function loadHistory(): Promise<void> {
  historyLoading.value = true
  historyError.value = ''
  finishedIds.value = readFinishedIds()
  try {
    const res = await listSessions({ page: historyPage.value, size: historySize.value, type: 'INTERVIEW' })
    history.value = res.list
    historyTotal.value = res.total
  } catch (err) {
    historyError.value = err instanceof ApiError ? err.message : '历史面试加载失败'
  } finally {
    historyLoading.value = false
  }
}

function formatTime(iso?: string): string {
  return iso ? iso.replace('T', ' ').slice(0, 16) : '—'
}

function startInterview(): void {
  if (!form.positionCode) {
    ElMessage.warning('请选择面试岗位')
    return
  }
  if (interviewRemaining.value !== null && interviewRemaining.value <= 0) {
    ElMessage.warning('今日模拟面试配额已用完（A5101），明日 0 点重置')
    return
  }
  void router.push({
    name: 'interview-session',
    params: { sessionId: 'new' },
    query: { position: form.positionCode, difficulty: String(form.difficulty), rounds: String(form.rounds) },
  })
}

function openSession(s: AiSessionVO, reportOnly = false): void {
  void router.push({
    name: 'interview-session',
    params: { sessionId: String(s.id) },
    query: reportOnly ? { report: '1' } : {},
  })
}

onMounted(() => {
  void positionStore.fetchPositions().then(() => {
    const cur = positionStore.positions.find((p) => p.code === positionStore.currentCode && p.status === 1)
    form.positionCode = cur?.code || positionStore.availablePositions[0]?.code || 'java'
  }).catch(() => {
    /* 岗位列表失败时用默认 java */
  })
  void loadQuotaAndModel()
  void loadHistory()
})
</script>

<template>
  <div class="interview-page">
    <PageHeader title="AI 模拟面试" subtitle="真实面试官出题与追问节奏，结束即产出知识深度、表达结构、应变能力、知识漏洞四维评分报告">
      <template #actions>
        <div class="quota-pill" :class="{ exhausted: interviewRemaining === 0 }">
          <span class="small">今日面试配额</span>
          <strong class="mono">{{ quota ? `${quota.interview.used} / ${quota.interview.limit}` : '-- / --' }}</strong>
          <span class="tiny muted">已用 / 上限（剩余 {{ interviewRemaining ?? '--' }} 场）</span>
        </div>
      </template>
    </PageHeader>

    <div v-if="modelInfo && !modelInfo.configured" class="v2-card offline-banner">
      <span>AI 服务当前未配置或未开放（A2101），暂时无法开启新面试。请联系管理员配置模型服务后重试。</span>
    </div>

    <div class="interview-layout">
      <!-- 左侧配置卡 -->
      <section class="v2-card config-card">
        <div class="config-hero">
          <div class="hero-icon"><el-icon :size="26"><Microphone /></el-icon></div>
          <div>
            <h3>开启一场全真模拟面试</h3>
            <p class="small muted">一场消耗 1 次面试配额，与同助教问答配额相互独立；同场多轮追问不重复扣费。</p>
          </div>
        </div>

        <el-form label-position="top" class="config-form" @submit.prevent>
          <el-form-item label="目标岗位">
            <el-select v-model="form.positionCode" size="large" style="width: 100%" placeholder="选择面试岗位">
              <template v-if="availablePositions.length">
                <el-option v-for="p in availablePositions" :key="p.code" :value="p.code" :label="`${p.name}（题源 ${p.questionCount || p.questionTarget}）`" />
              </template>
              <template v-else>
                <el-option value="java" label="Java 后端" />
                <el-option value="frontend" label="前端开发" />
              </template>
            </el-select>
          </el-form-item>

          <el-form-item label="面试难度">
            <el-radio-group v-model="form.difficulty" size="large" class="full-radio">
              <el-radio-button :value="1">简单 · 基础概念</el-radio-button>
              <el-radio-button :value="2">中等 · 原理场景</el-radio-button>
              <el-radio-button :value="3">困难 · 深挖实战</el-radio-button>
            </el-radio-group>
          </el-form-item>

          <el-form-item :label="`面试轮数（当前 ${form.rounds} 轮，约 ${Math.max(5, form.rounds * 3)}~${form.rounds * 4} 分钟）`">
            <div class="rounds-row">
              <el-slider v-model="form.rounds" :min="1" :max="10" :step="1" :marks="{ 3: '3轮', 5: '5轮', 8: '8轮' }" class="rounds-slider" />
            </div>
          </el-form-item>

          <div class="start-actions">
            <el-button
              type="primary"
              size="large"
              native-type="button"
              :disabled="interviewRemaining === 0 || (modelInfo !== null && !modelInfo.configured)"
              :loading="quotaLoading"
              @click="startInterview"
            >
              开始面试（消耗 1 次配额）
            </el-button>
            <p v-if="interviewRemaining === 0" class="error-text small">今日面试次数已用完（A5101），明日 0 点恢复配额。</p>
            <p v-else class="tiny muted">流程：面试官首问（SSE 流式）→ 你的作答 → 点评与下一问（可中途结束并生成评分报告）→ 四维报告。</p>
          </div>
        </el-form>
      </section>

      <!-- 右侧历史面试 -->
      <section class="v2-card history-panel">
        <div class="v2-card-hd">
          <div>
            <h3>历史面试</h3>
            <span class="sub">共 {{ historyTotal }} 场模拟面试</span>
          </div>
          <el-button link size="small" :icon="Refresh" :loading="historyLoading" @click="loadHistory" />
        </div>

        <div v-if="historyLoading" class="hist-skeleton">
          <div v-for="n in 4" :key="n" class="v2-skeleton sk-hist" />
        </div>
        <EmptyState v-else-if="historyError" glyph="!" :description="historyError">
          <template #action>
            <el-button size="small" @click="loadHistory">重试</el-button>
          </template>
        </EmptyState>
        <EmptyState v-else-if="!history.length" description="还没有模拟面试记录，完成左侧配置开启你的第一场模拟面试吧。">
          <template #action>
            <el-button type="primary" size="small" @click="startInterview">立即体验</el-button>
          </template>
        </EmptyState>

        <div v-else class="hist-list">
          <div v-for="item in history" :key="item.id" class="hist-item">
            <div class="hist-main">
              <div class="row wrap">
                <span class="v2-tag" :class="finishedIds.includes(item.id) ? 'v2-tag-success' : 'v2-tag-brand'">
                  <el-icon v-if="finishedIds.includes(item.id)"><Trophy /></el-icon>
                  {{ finishedIds.includes(item.id) ? '已结束评分' : '面试会话' }}
                </span>
                <span class="tiny muted"><el-icon><Clock /></el-icon> {{ formatTime(item.updatedAt) }}</span>
              </div>
              <h4 class="hist-title">{{ item.title }}</h4>
            </div>
            <div class="hist-actions">
              <el-button size="small" @click="openSession(item, false)">{{ finishedIds.includes(item.id) ? '对话复盘' : '进入 / 继续' }}</el-button>
              <el-button size="small" type="primary" plain :icon="ArrowRight" @click="openSession(item, true)">评分报告</el-button>
            </div>
          </div>
        </div>

        <div v-if="historyTotal > historySize" class="hist-pager">
          <el-pagination
            v-model:current-page="historyPage"
            :page-size="historySize"
            :total="historyTotal"
            layout="prev, pager, next"
            small
            background
            @current-change="loadHistory"
          />
        </div>
      </section>
    </div>
  </div>
</template>

<style scoped>
.quota-pill {
  display: flex;
  align-items: center;
  gap: var(--v2-space-3);
  padding: var(--v2-space-2) var(--v2-space-4);
  border-radius: var(--v2-radius-full);
  background: var(--v2-warning-weak);
  border: 1px solid var(--v2-warning);
  color: var(--v2-text-1);
}
.quota-pill strong { font-size: var(--v2-fs-4); color: var(--v2-warning); }
.quota-pill.exhausted { border-color: var(--v2-danger); background: var(--v2-danger-weak); }
.quota-pill.exhausted strong { color: var(--v2-danger); }

.offline-banner {
  padding: var(--v2-space-4) var(--v2-space-5);
  margin-bottom: var(--v2-space-5);
  border-color: var(--v2-danger);
  background: var(--v2-danger-weak);
  color: var(--v2-danger);
}

.interview-layout {
  display: grid;
  grid-template-columns: minmax(0, 1.15fr) minmax(0, 1fr);
  gap: var(--v2-space-5);
  align-items: start;
}
.config-card { padding: var(--v2-space-6); }
.config-hero { display: flex; align-items: center; gap: var(--v2-space-4); margin-bottom: var(--v2-space-5); }
.hero-icon {
  width: 54px;
  height: 54px;
  border-radius: var(--v2-radius-md);
  background: var(--v2-brand-weak);
  color: var(--v2-brand);
  display: grid;
  place-items: center;
  flex-shrink: 0;
}
.config-hero h3 { font-size: var(--v2-fs-5); margin: 0 0 4px; }
.config-form :deep(.el-radio-group) { display: flex; flex-wrap: wrap; }
.full-radio :deep(.el-radio-button) { flex: 1; }
.full-radio :deep(.el-radio-button__inner) { width: 100%; }

.rounds-row { width: 100%; padding: 0 var(--v2-space-2); }
.rounds-slider { width: 100%; }
.start-actions { margin-top: var(--v2-space-6); display: flex; flex-direction: column; gap: var(--v2-space-2); }
.error-text { color: var(--v2-danger); margin: 0; }

.history-panel { overflow: hidden; }
.hist-skeleton { padding: var(--v2-space-4); display: flex; flex-direction: column; gap: var(--v2-space-3); }
.sk-hist { height: 76px; }
.hist-list { padding: var(--v2-space-3); display: flex; flex-direction: column; gap: var(--v2-space-2); }
.hist-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--v2-space-4);
  padding: var(--v2-space-4);
  border: 1px solid var(--v2-border-2);
  border-radius: var(--v2-radius-md);
}
.hist-item:hover { border-color: var(--v2-brand); background: var(--v2-bg-sunken); }
.hist-main { min-width: 0; flex: 1; }
.hist-title { font-size: var(--v2-fs-4); font-weight: 600; margin: var(--v2-space-2) 0 0; }
.hist-actions { display: flex; gap: var(--v2-space-2); flex-shrink: 0; }
.hist-pager { display: flex; justify-content: flex-end; padding: var(--v2-space-4); }

@media (max-width: 1200px) {
  .interview-layout { grid-template-columns: minmax(0, 1fr); }
}
@media (max-width: 767px) {
  .hist-item { flex-direction: column; align-items: flex-start; }
}
</style>
