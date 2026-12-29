<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { ArrowLeft, CircleClose, Promotion, Microphone, Refresh } from '@element-plus/icons-vue'
import type { EChartsOption } from 'echarts'
import PageHeader from '@/components/PageHeader.vue'
import EmptyState from '@/components/EmptyState.vue'
import MarkdownView from '@/components/MarkdownView.vue'
import ChartCard from '@/components/ChartCard.vue'
import { interviewFinish, interviewReport, interviewReply, interviewStart, listSessions, sessionMessages } from '@/api/ai'
import { useThemeStore } from '@/stores/theme'
import { usePositionStore } from '@/stores/position'
import { ApiError } from '@/utils/http'
import type { SseHandle } from '@/utils/sse'
import type { AiMessageVO, InterviewReportVO } from '@/api/types'

interface SessionMessage {
  key: string
  role: 'user' | 'assistant'
  content: string
  streaming?: boolean
  errorText?: string
}

interface InterviewMeta {
  rounds: number
  positionCode: string
  difficulty: number
}

const route = useRoute()
const router = useRouter()
const theme = useThemeStore()
const positionStore = usePositionStore()

const META_KEY = 'v2-interview-meta'
const FINISHED_KEY = 'v2-interview-finished'

const sessionId = ref(0)
const plannedRounds = ref(5)
const positionCode = ref('java')
const difficulty = ref<1 | 2 | 3>(2)
const sessionTitle = ref('')

const messages = ref<SessionMessage[]>([])
const input = ref('')
const streaming = ref(false)
const starting = ref(false)
const finishing = ref(false)
const isFinished = ref(false)
const fatalError = ref('')
const bannerText = ref('')
const mode = ref<'chat' | 'report'>('chat')

const reportState = ref<'NONE' | 'SCORING' | 'DONE' | 'TIMEOUT'>('NONE')
const reportData = ref<InterviewReportVO | null>(null)
const reportError = ref('')

const chatBodyRef = ref<HTMLDivElement | null>(null)
const activeHandle = shallowRef<SseHandle | null>(null)
let msgSeq = 0
let pollTimer: ReturnType<typeof setTimeout> | null = null
let pollCount = 0
let disposed = false
let finishLock = false

const answeredRounds = computed(() => messages.value.filter((m) => m.role === 'user').length)
const currentRoundLabel = computed(() => {
  const cur = Math.min(plannedRounds.value, answeredRounds.value + (answeredRounds.value >= plannedRounds.value ? 0 : 1))
  return `第 ${Math.max(1, cur)} / ${plannedRounds.value} 轮`
})
const allRoundsDone = computed(() => answeredRounds.value >= plannedRounds.value)
const positionName = computed(() => {
  const p = positionStore.positions.find((x) => x.code === positionCode.value)
  return p?.name || positionCode.value
})

const dimensions = computed(() => reportData.value?.scores?.dimensions ?? [])
const overallScore = computed(() => reportData.value?.scores?.overall ?? 0)

const radarOption = computed<EChartsOption | null>(() => {
  void theme.theme
  if (!dimensions.value.length) return null
  const cBrand = theme.getCssVar('--v2-chart-1')
  const cText2 = theme.getCssVar('--v2-text-2')
  const cGrid = theme.getCssVar('--v2-chart-grid')
  const cAxis = theme.getCssVar('--v2-chart-axis')
  const cBg = theme.getCssVar('--v2-bg-card')
  const cBorder = theme.getCssVar('--v2-border-2')
  return {
    tooltip: { backgroundColor: cBg, borderColor: cBorder, textStyle: { color: cText2 } },
    radar: {
      center: ['50%', '52%'],
      radius: '66%',
      indicator: dimensions.value.map((d) => ({ name: d.name, max: 100 })),
      axisName: { color: cText2, fontSize: 13, fontWeight: 600 },
      splitLine: { lineStyle: { color: cGrid } },
      axisLine: { lineStyle: { color: cAxis } },
    },
    series: [
      {
        type: 'radar',
        data: [
          {
            value: dimensions.value.map((d) => Number(d.score) || 0),
            name: '面试维度评分',
            areaStyle: { color: cBrand, opacity: 0.2 },
            lineStyle: { color: cBrand, width: 2 },
            itemStyle: { color: cBrand },
            symbolSize: 6,
          },
        ],
      },
    ],
  } as EChartsOption
})

interface QaPair {
  question: string
  answer: string
}
const qaPairs = computed<QaPair[]>(() => {
  const pairs: QaPair[] = []
  let pendingQ: string | null = null
  for (const m of messages.value) {
    if (m.role === 'assistant') {
      if (pendingQ !== null) pairs.push({ question: pendingQ, answer: '（本轮未作答）' })
      pendingQ = m.content
    } else if (m.role === 'user') {
      pairs.push({ question: pendingQ ?? '（面试开场）', answer: m.content })
      pendingQ = null
    }
  }
  if (pendingQ !== null) pairs.push({ question: pendingQ, answer: '（尚未作答）' })
  return pairs
})

function nextKey(): string {
  msgSeq += 1
  return `iv-${Date.now()}-${msgSeq}`
}

function parseParam(): string {
  return typeof route.params.sessionId === 'string' ? route.params.sessionId : ''
}

function queryNum(key: string, fallback: number): number {
  const raw = route.query[key]
  const n = typeof raw === 'string' ? Number(raw) : NaN
  return Number.isFinite(n) && n > 0 ? n : fallback
}

function readMetaMap(): Record<string, InterviewMeta> {
  try {
    const raw = localStorage.getItem(META_KEY)
    return raw ? (JSON.parse(raw) as Record<string, InterviewMeta>) : {}
  } catch {
    return {}
  }
}

function saveMeta(id: number, meta: InterviewMeta): void {
  try {
    const map = readMetaMap()
    map[String(id)] = meta
    localStorage.setItem(META_KEY, JSON.stringify(map))
  } catch {
    /* 忽略本地存储异常 */
  }
}

function readFinishedSet(): number[] {
  try {
    const raw = localStorage.getItem(FINISHED_KEY)
    const arr: unknown = raw ? JSON.parse(raw) : []
    return Array.isArray(arr) ? arr.filter((x): x is number => typeof x === 'number') : []
  } catch {
    return []
  }
}

function markFinishedLocal(id: number): void {
  try {
    const list = readFinishedSet()
    if (!list.includes(id)) {
      list.push(id)
      localStorage.setItem(FINISHED_KEY, JSON.stringify(list.slice(-200)))
    }
  } catch {
    /* 忽略 */
  }
}

function isMarkedFinished(id: number): boolean {
  return readFinishedSet().includes(id)
}

function fromDbMessages(list: AiMessageVO[]): SessionMessage[] {
  return list
    .filter((m) => m.role === 'user' || m.role === 'assistant')
    .map((m) => ({ key: `db-${m.id}`, role: m.role, content: m.content }))
}

async function scrollBottom(): Promise<void> {
  await nextTick()
  const el = chatBodyRef.value
  if (el) el.scrollTop = el.scrollHeight
}

function isCode(err: unknown, code: string): boolean {
  return err instanceof ApiError && String(err.code) === code
}

function streamErrorTip(err: unknown): string {
  if (isCode(err, 'A5101') || (err instanceof ApiError && err.status === 429)) {
    return '今日模拟面试配额已用完（A5101），明日 0 点自动重置。已生成的面试仍可继续作答与查看报告。'
  }
  if (isCode(err, 'A2101') || (err instanceof ApiError && err.status === 403)) {
    return 'AI 模拟面试功能暂未开放（A2101），请联系管理员配置并开启模型服务。'
  }
  if (isCode(err, 'A5201') || (err instanceof ApiError && err.status === 502)) {
    return 'AI 服务暂时不可用（A5201），请稍后重试。'
  }
  if (isCode(err, 'A3101')) {
    return '面试会话不存在或已结束（A3101），如轮次已全部完成请结束面试并生成报告。'
  }
  return err instanceof ApiError ? `${err.message}（${String(err.code)}）` : '网络连接异常，面试流式响应中断。'
}

async function startNewInterview(): Promise<void> {
  starting.value = true
  streaming.value = true
  fatalError.value = ''
  bannerText.value = ''
  messages.value = [{ key: nextKey(), role: 'assistant', content: '', streaming: true }]
  const firstMsg = messages.value[0]
  void scrollBottom()

  try {
    const handle = interviewStart(
      { positionCode: positionCode.value, difficulty: difficulty.value, rounds: plannedRounds.value },
      {
        onDelta: (text) => {
          firstMsg.content += text
          void scrollBottom()
        },
        onDone: (done) => {
          firstMsg.streaming = false
          if (!firstMsg.content.trim() && done.firstQuestion) firstMsg.content = done.firstQuestion
          sessionId.value = done.sessionId
          plannedRounds.value = done.rounds || plannedRounds.value
          sessionTitle.value = `模拟面试 · ${positionName.value}`
          saveMeta(done.sessionId, { rounds: plannedRounds.value, positionCode: positionCode.value, difficulty: difficulty.value })
          void router.replace({
            name: 'interview-session',
            params: { sessionId: String(done.sessionId) },
            query: { position: positionCode.value, rounds: String(plannedRounds.value) },
          })
        },
        onAbort: () => {
          firstMsg.streaming = false
        },
      },
    )
    activeHandle.value = handle
    await handle.promise
  } catch (err) {
    firstMsg.streaming = false
    if (!firstMsg.content.trim()) {
      messages.value = []
      fatalError.value = streamErrorTip(err)
      if (isCode(err, 'A5201')) fatalError.value += '（开流前上游失败不会扣除面试配额，可放心重试）'
    } else {
      firstMsg.errorText = streamErrorTip(err)
    }
  } finally {
    starting.value = false
    streaming.value = false
    activeHandle.value = null
    firstMsg.streaming = false
  }
}

async function loadExistingSession(id: number): Promise<void> {
  sessionId.value = id
  starting.value = true
  fatalError.value = ''
  try {
    const meta = readMetaMap()[String(id)]
    plannedRounds.value = queryNum('rounds', meta?.rounds ?? 5)
    positionCode.value = (typeof route.query.position === 'string' && route.query.position) || meta?.positionCode || 'java'
    const diff = meta?.difficulty ?? 2
    difficulty.value = (diff === 1 || diff === 3 ? diff : 2) as 1 | 2 | 3

    const msgs = await sessionMessages(id)
    messages.value = fromDbMessages(msgs)

    try {
      const res = await listSessions({ page: 1, size: 50, type: 'INTERVIEW' })
      sessionTitle.value = res.list.find((s) => s.id === id)?.title || `模拟面试 · 会话 #${id}`
    } catch {
      sessionTitle.value = `模拟面试 · 会话 #${id}`
    }

    if (isMarkedFinished(id)) isFinished.value = true

    let initialReport: InterviewReportVO | null = null
    try {
      initialReport = await interviewReport(id)
    } catch {
      initialReport = null
    }

    if (initialReport?.status === 'DONE') {
      reportData.value = initialReport
      reportState.value = 'DONE'
      isFinished.value = true
      markFinishedLocal(id)
      mode.value = 'report'
    } else if (isMarkedFinished(id)) {
      mode.value = 'report'
      reportState.value = 'SCORING'
      startPollingReport()
    } else if (route.query.report === '1') {
      mode.value = 'report'
      reportState.value = 'NONE'
    }
  } catch (err) {
    fatalError.value = err instanceof ApiError ? `${err.message}（错误码 ${String(err.code)}）` : '面试会话加载失败'
  } finally {
    starting.value = false
  }
}

async function resyncMessages(): Promise<void> {
  if (!sessionId.value) return
  try {
    const list = await sessionMessages(sessionId.value)
    messages.value = fromDbMessages(list)
  } catch {
    /* 保留本地内容 */
  }
}

async function sendReply(): Promise<void> {
  const text = input.value.trim()
  const sid = sessionId.value
  if (!text || !sid || streaming.value || starting.value) return
  if (isFinished.value) {
    ElMessage.info('本场面试已结束，可在「评分报告」中查看结果')
    mode.value = 'report'
    return
  }
  if (allRoundsDone.value) {
    ElMessage.info('计划轮次已全部完成，正在进入评分报告流程')
    void finishAndScore(false)
    return
  }
  if (text.length > 2000) {
    ElMessage.warning('单次作答不能超过 2000 字（A1101）')
    return
  }

  bannerText.value = ''
  input.value = ''
  messages.value.push({ key: nextKey(), role: 'user', content: text })
  const aiMsg: SessionMessage = { key: nextKey(), role: 'assistant', content: '', streaming: true }
  messages.value.push(aiMsg)
  void scrollBottom()

  streaming.value = true
  let wasAborted = false
  try {
    const handle = interviewReply(
      sid,
      text,
      {
        onDelta: (chunk) => {
          aiMsg.content += chunk
          void scrollBottom()
        },
        onDone: (done) => {
          aiMsg.streaming = false
          if (!aiMsg.content.trim() && done.nextQuestion) aiMsg.content = done.nextQuestion
          if (done.finished) {
            isFinished.value = true
          }
        },
        onAbort: () => {
          wasAborted = true
          aiMsg.streaming = false
        },
      },
    )
    activeHandle.value = handle
    await handle.promise
  } catch (err) {
    aiMsg.streaming = false
    aiMsg.errorText = streamErrorTip(err)
    if (!aiMsg.content.trim()) {
      messages.value = messages.value.filter((m) => m.key !== aiMsg.key)
    }
    await resyncMessages()
  } finally {
    streaming.value = false
    activeHandle.value = null
    aiMsg.streaming = false
    if (wasAborted) {
      await resyncMessages()
      bannerText.value = '已停止本轮生成（已产出内容已保存到面试记录）。'
    }
    await scrollBottom()
  }

  if (isFinished.value && !disposed) {
    ElMessage.success('全部面试轮次已完成，正在生成四维评分报告…')
    void finishAndScore(true)
  }
}

function stopGenerate(): void {
  activeHandle.value?.abort()
}

async function finishAndScore(auto = false): Promise<void> {
  const sid = sessionId.value
  if (!sid || finishLock || starting.value || streaming.value) return
  if (!isFinished.value && !auto) {
    try {
      await ElMessageBox.confirm(
        `当前已作答 ${answeredRounds.value} 轮（计划共 ${plannedRounds.value} 轮）。提前结束将基于已完成的作答进行评分，是否继续？`,
        '结束面试确认',
        { confirmButtonText: '结束并评分', cancelButtonText: '继续面试', type: 'warning' },
      )
    } catch {
      return
    }
  }

  finishLock = true
  finishing.value = true
  bannerText.value = ''
  try {
    if (!isFinished.value) {
      await interviewFinish(sid)
    }
    isFinished.value = true
    markFinishedLocal(sid)
    mode.value = 'report'
    reportState.value = 'SCORING'
    reportError.value = ''
    startPollingReport()
  } catch (err) {
    finishLock = false
    ElMessage.error(err instanceof ApiError ? `结束面试失败：${err.message}` : '结束面试请求失败')
  } finally {
    finishing.value = false
  }
}

function stopPolling(): void {
  if (pollTimer !== null) {
    clearTimeout(pollTimer)
    pollTimer = null
  }
}

function startPollingReport(): void {
  stopPolling()
  pollCount = 0
  reportError.value = ''
  void pollOnce()
}

async function pollOnce(): Promise<void> {
  if (disposed || reportState.value !== 'SCORING') return
  pollCount += 1
  try {
    const res = await interviewReport(sessionId.value)
    if (disposed) return
    if (res.status === 'DONE') {
      reportData.value = res
      reportState.value = 'DONE'
      stopPolling()
      return
    }
  } catch (err) {
    if (pollCount >= 5) {
      reportError.value = err instanceof ApiError ? err.message : '查询报告状态失败，请手动刷新'
      reportState.value = 'TIMEOUT'
      stopPolling()
      return
    }
  }

  if (pollCount >= 90) {
    reportState.value = 'TIMEOUT'
    reportError.value = '评分生成时间较长，请稍后点击「刷新评分报告」手动获取。'
    return
  }
  pollTimer = setTimeout(() => {
    void pollOnce()
  }, 2000)
}

async function manualFetchReport(): Promise<void> {
  try {
    const res = await interviewReport(sessionId.value)
    if (res.status === 'DONE') {
      reportData.value = res
      reportState.value = 'DONE'
      isFinished.value = true
      markFinishedLocal(sessionId.value)
      stopPolling()
    } else if (reportState.value !== 'SCORING') {
      reportState.value = 'NONE'
      ElMessage.info('评分报告尚未生成，可点击「结束面试并评分」触发')
    }
  } catch (err) {
    ElMessage.error(err instanceof ApiError ? err.message : '获取报告失败')
  }
}

function switchMode(next: 'chat' | 'report'): void {
  mode.value = next
  if (next === 'report' && reportState.value === 'NONE') void manualFetchReport()
}

function onInputKeydown(e: KeyboardEvent): void {
  if (e.key === 'Enter' && !e.shiftKey && !e.isComposing) {
    e.preventDefault()
    void sendReply()
  }
}

function initFromRoute(): void {
  activeHandle.value?.abort()
  activeHandle.value = null
  stopPolling()
  streaming.value = false
  starting.value = false
  finishing.value = false
  isFinished.value = false
  reportData.value = null
  reportState.value = 'NONE'
  reportError.value = ''
  mode.value = 'chat'
  messages.value = []
  input.value = ''
  fatalError.value = ''
  bannerText.value = ''
  sessionId.value = 0

  const raw = parseParam()
  if (raw === 'new') {
    positionCode.value = typeof route.query.position === 'string' && route.query.position ? route.query.position : positionStore.currentCode || 'java'
    const diff = queryNum('difficulty', 2)
    difficulty.value = (diff === 1 || diff === 3 ? diff : 2) as 1 | 2 | 3
    plannedRounds.value = Math.min(10, Math.max(1, queryNum('rounds', 5)))
    sessionTitle.value = `模拟面试 · ${positionName.value}`
    void startNewInterview()
  } else {
    const id = Number(raw)
    if (!Number.isFinite(id) || id <= 0) {
      fatalError.value = '无效的面试会话 ID'
      starting.value = false
      return
    }
    void loadExistingSession(id)
  }
}

onMounted(() => {
  void positionStore.fetchPositions()
  initFromRoute()
})

watch(
  () => route.params.sessionId,
  (next, prev) => {
    if (next === prev) return
    // startNewInterview 开流完成后自动 replace 到真实 sessionId：会话状态已是最新，不重复重载
    const nextId = Number(next)
    if (next !== 'new' && Number.isFinite(nextId) && nextId > 0 && nextId === sessionId.value && messages.value.length > 0) return
    initFromRoute()
  },
)

onBeforeUnmount(() => {
  disposed = true
  stopPolling()
  activeHandle.value?.abort()
})
</script>

<template>
  <div class="iv-session-page">
    <PageHeader
      :title="sessionTitle || (sessionId ? `模拟面试 · 会话 #${sessionId}` : '模拟面试进行中')"
      subtitle="面试官基于你的岗位与作答进行点评与追问，结束后生成结构化四维评分报告"
    >
      <template #actions>
        <el-button :icon="ArrowLeft" @click="router.push('/interview')">面试首页</el-button>
        <template v-if="sessionId && !fatalError">
          <el-radio-group :model-value="mode" size="default" @change="(v: string | number | boolean | undefined) => switchMode(v === 'report' ? 'report' : 'chat')">
            <el-radio-button value="chat">面试对话</el-radio-button>
            <el-radio-button value="report">评分报告</el-radio-button>
          </el-radio-group>
        </template>
      </template>
    </PageHeader>

    <div v-if="starting && !messages.length" class="v2-card v2-card-pad"><div class="v2-skeleton sk-iv" /></div>

    <div v-else-if="fatalError" class="v2-card">
      <EmptyState glyph="!" :description="fatalError">
        <template #action>
          <div class="row wrap center-row">
            <el-button type="primary" @click="router.push('/interview')">返回重新配置面试</el-button>
            <el-button v-if="!sessionId" @click="router.go(0)">重试本场</el-button>
          </div>
        </template>
      </EmptyState>
    </div>

    <template v-else>
      <!-- 对话模式 -->
      <section v-show="mode === 'chat'" class="v2-card chat-card">
        <div class="chat-status-bar">
          <div class="row wrap">
            <span class="v2-tag v2-tag-brand">{{ currentRoundLabel }}</span>
            <span v-if="starting" class="v2-tag v2-tag-warning">面试官准备首问中…</span>
            <span v-else-if="isFinished" class="v2-tag v2-tag-success">面试已结束</span>
            <span v-else class="v2-tag v2-tag-success">面试进行中</span>
            <span class="small muted">{{ positionName }} · 难度 {{ difficulty === 1 ? '简单' : difficulty === 3 ? '困难' : '中等' }} · 已作答 {{ answeredRounds }} 轮</span>
          </div>
          <div class="row wrap">
            <el-button v-if="streaming" size="small" type="warning" plain :icon="CircleClose" @click="stopGenerate">停止生成</el-button>
            <el-button
              v-if="!isFinished"
              type="danger"
              size="small"
              plain
              :loading="finishing"
              :disabled="starting || streaming || !sessionId"
              @click="finishAndScore(false)"
            >结束面试并生成评分</el-button>
          </div>
        </div>

        <div v-if="bannerText" class="iv-banner">{{ bannerText }}</div>

        <div ref="chatBodyRef" class="iv-chat-body">
          <div v-for="m in messages" :key="m.key" class="msg-row" :class="m.role">
            <div class="bubble" :class="m.role">
              <p class="who tiny">{{ m.role === 'assistant' ? '面试官' : '候选人（我）' }}</p>
              <template v-if="m.role === 'assistant'">
                <MarkdownView v-if="m.content" :content="m.content" />
                <span v-else-if="m.streaming" class="small muted">面试官正在出题…</span>
                <span v-if="m.streaming && m.content" class="cursor">▍</span>
              </template>
              <p v-else class="user-ans">{{ m.content }}</p>
              <p v-if="m.errorText" class="err-line small">{{ m.errorText }}</p>
            </div>
          </div>
        </div>

        <footer class="iv-input-bar">
          <template v-if="!isFinished">
            <el-input
              v-model="input"
              type="textarea"
              :autosize="{ minRows: 2, maxRows: 5 }"
              maxlength="2000"
              resize="none"
              :disabled="starting || streaming"
              :placeholder="starting || streaming ? '面试官发言中，请稍候…' : `请作答第 ${Math.min(plannedRounds, answeredRounds + 1)} 轮问题（Enter 发送，Shift+Enter 换行）…`"
              @keydown="onInputKeydown"
            />
            <div class="send-btns">
              <el-button
                type="primary"
                :icon="Promotion"
                :loading="streaming"
                :disabled="!input.trim() || starting || streaming || !sessionId"
                @click="sendReply"
              >回答</el-button>
            </div>
          </template>
          <div v-else class="finished-bar">
            <span class="small muted">本场面试已结束，可切换查看四维评分报告与逐轮复盘。</span>
            <el-button size="small" type="primary" :icon="Microphone" @click="router.push('/interview')">再来一场</el-button>
          </div>
        </footer>
      </section>

      <!-- 报告模式 -->
      <section v-if="mode === 'report'">
        <!-- 评分中 -->
        <div v-if="reportState === 'SCORING'" class="v2-card">
          <div class="scoring-box">
            <div class="v2-skeleton scoring-ring" />
            <h3>面试官正在评阅本场面试…</h3>
            <p class="muted small">AI 正在综合分析 {{ answeredRounds }} 轮问答的知识深度、表达结构、应变能力与知识漏洞，通常需要 10~40 秒。</p>
            <div class="row wrap center-row">
              <el-button size="small" :icon="Refresh" @click="manualFetchReport">手动刷新一次</el-button>
              <el-button size="small" text @click="mode = 'chat'">查看面试转写</el-button>
            </div>
          </div>
        </div>

        <!-- 未生成 / 超时 -->
        <div v-else-if="reportState === 'NONE' || reportState === 'TIMEOUT'" class="v2-card">
          <EmptyState :glyph="reportState === 'TIMEOUT' ? '⏱' : '📋'" :description="reportError || (isFinished ? '评分报告正在排队生成，点击下方按钮查询最新进度。' : '本场面试尚未生成评分报告。结束后 AI 将自动产出四维评分与评语。')">
            <template #action>
              <div class="row wrap center-row">
                <el-button v-if="isFinished || reportState === 'TIMEOUT'" type="primary" @click="startPollingReport">查询评分报告</el-button>
                <el-button v-else type="primary" :loading="finishing" :disabled="!sessionId || starting || streaming" @click="finishAndScore(false)">结束面试并评分</el-button>
                <el-button @click="mode = 'chat'">返回对话</el-button>
              </div>
            </template>
          </EmptyState>
        </div>

        <!-- 报告主体 -->
        <template v-else-if="reportData && reportState === 'DONE'">
          <div class="report-top">
            <ChartCard
              title="四维能力雷达"
              :subtitle="`综合评分 ${overallScore} / 100`"
              :option="radarOption"
              :height="340"
              empty-text="暂无维度评分数据"
            />

            <section class="v2-card comment-card">
              <div class="v2-card-hd">
                <div>
                  <h3>维度评语与提升建议</h3>
                  <span class="sub">综合得分 {{ overallScore }} / 100</span>
                </div>
                <el-button size="small" :icon="Refresh" @click="manualFetchReport">刷新</el-button>
              </div>
              <div class="overall-banner">
                <span class="small muted">综合评分</span>
                <strong class="overall-num">{{ overallScore }}</strong>
                <span class="muted">/ 100</span>
              </div>
              <div class="dim-comments">
                <div v-for="(d, i) in dimensions" :key="i" class="dim-c">
                  <div class="row-between">
                    <span class="v2-tag v2-tag-brand">{{ d.name }}</span>
                    <b class="mono">{{ d.score }} 分</b>
                  </div>
                  <p class="dim-comment-text">{{ d.comment || '表现良好，继续保持。' }}</p>
                </div>
              </div>
            </section>
          </div>

          <section v-if="reportData.summary" class="v2-card v2-card-pad summary-card">
            <h3>面试官总评</h3>
            <MarkdownView :content="reportData.summary" />
          </section>

          <section class="v2-card review-card">
            <div class="v2-card-hd">
              <div>
                <h3>逐轮面试复盘</h3>
                <span class="sub">共 {{ qaPairs.length }} 组问答（含未作答轮次补位）</span>
              </div>
              <el-button size="small" type="primary" plain :icon="Microphone" @click="router.push('/interview')">再来一场</el-button>
            </div>
            <div class="qa-list">
              <div v-for="(pair, idx) in qaPairs" :key="idx" class="qa-item">
                <div class="qa-q">
                  <span class="v2-tag v2-tag-brand">第 {{ idx + 1 }} 轮 · 面试官提问</span>
                  <MarkdownView :content="pair.question" />
                </div>
                <div class="qa-a">
                  <span class="v2-tag v2-tag-success">候选人作答</span>
                  <p class="qa-ans-text">{{ pair.answer }}</p>
                </div>
              </div>
            </div>
          </section>
        </template>
      </section>
    </template>
  </div>
</template>

<style scoped>
.sk-iv { height: 460px; }
.center-row { justify-content: center; }

.chat-card { display: flex; flex-direction: column; overflow: hidden; }
.chat-status-bar {
  padding: var(--v2-space-3) var(--v2-space-5);
  border-bottom: 1px solid var(--v2-border-2);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--v2-space-3);
  flex-wrap: wrap;
  background: var(--v2-bg-sunken);
}
.iv-banner {
  margin: var(--v2-space-3) var(--v2-space-5) 0;
  padding: var(--v2-space-2) var(--v2-space-4);
  border-radius: var(--v2-radius-sm);
  background: var(--v2-warning-weak);
  color: var(--v2-text-1);
  font-size: var(--v2-fs-2);
}
.iv-chat-body {
  height: 52vh;
  min-height: 380px;
  max-height: 680px;
  overflow-y: auto;
  padding: var(--v2-space-5);
  display: flex;
  flex-direction: column;
  gap: var(--v2-space-4);
}
.msg-row { display: flex; }
.msg-row.user { justify-content: flex-end; }
.bubble {
  max-width: 84%;
  padding: var(--v2-space-3) var(--v2-space-4);
  border-radius: var(--v2-radius-md);
  line-height: var(--v2-lh-base);
}
.bubble.assistant { background: var(--v2-bg-sunken); border: 1px solid var(--v2-border-2); border-bottom-left-radius: 2px; }
.bubble.user { background: var(--v2-brand); color: var(--v2-on-brand); border-bottom-right-radius: 2px; }
.who { margin: 0 0 4px; font-size: 11px; }
.bubble.assistant .who { color: var(--v2-brand); font-weight: 600; }
.bubble.user .who { color: var(--v2-on-brand); opacity: 0.78; text-align: right; }
.user-ans { margin: 0; white-space: pre-wrap; word-break: break-word; }
.cursor { color: var(--v2-brand); animation: ivBlink 1s steps(1) infinite; font-weight: 700; }
@keyframes ivBlink { 50% { opacity: 0; } }
.err-line { color: var(--v2-danger); margin: var(--v2-space-2) 0 0; }

.iv-input-bar {
  border-top: 1px solid var(--v2-border-2);
  padding: var(--v2-space-4);
  display: flex;
  gap: var(--v2-space-3);
  align-items: flex-end;
}
.iv-input-bar > .el-textarea { flex: 1; }
.send-btns { flex-shrink: 0; }
.finished-bar { width: 100%; display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: var(--v2-space-3); }

.scoring-box { padding: var(--v2-space-8) var(--v2-space-6); display: flex; flex-direction: column; align-items: center; text-align: center; gap: var(--v2-space-4); }
.scoring-ring { width: 72px; height: 72px; border-radius: var(--v2-radius-full); }
.scoring-box h3 { margin: 0; font-size: var(--v2-fs-5); }

.report-top {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1.2fr);
  gap: var(--v2-space-5);
  margin-bottom: var(--v2-space-5);
}
.comment-card { display: flex; flex-direction: column; }
.overall-banner {
  margin: var(--v2-space-4) var(--v2-space-5) 0;
  padding: var(--v2-space-3) var(--v2-space-4);
  background: var(--v2-brand-weak);
  border-radius: var(--v2-radius-md);
  display: flex;
  align-items: baseline;
  gap: 6px;
}
.overall-num { font-size: var(--v2-fs-7); color: var(--v2-brand); margin-left: auto; font-variant-numeric: tabular-nums; }
.dim-comments { padding: var(--v2-space-4) var(--v2-space-5); display: flex; flex-direction: column; gap: var(--v2-space-4); }
.dim-c { display: flex; flex-direction: column; gap: 6px; }
.dim-comment-text { margin: 0; font-size: var(--v2-fs-2); color: var(--v2-text-2); line-height: 1.6; }

.summary-card { margin-bottom: var(--v2-space-5); }
.summary-card h3 { font-size: var(--v2-fs-4); margin: 0 0 var(--v2-space-3); }

.qa-list { padding: var(--v2-space-4) var(--v2-space-5); display: flex; flex-direction: column; gap: var(--v2-space-4); }
.qa-item { border: 1px solid var(--v2-border-2); border-radius: var(--v2-radius-md); overflow: hidden; }
.qa-q { padding: var(--v2-space-4); background: var(--v2-bg-sunken); border-bottom: 1px solid var(--v2-border-2); display: flex; flex-direction: column; gap: var(--v2-space-2); }
.qa-a { padding: var(--v2-space-4); display: flex; flex-direction: column; gap: var(--v2-space-2); }
.qa-ans-text { margin: 0; white-space: pre-wrap; color: var(--v2-text-2); line-height: 1.65; }
.qa-q :deep(.md-view p:last-child) { margin-bottom: 0; }

@media (max-width: 1200px) {
  .report-top { grid-template-columns: minmax(0, 1fr); }
}
@media (max-width: 767px) {
  .bubble { max-width: 94%; }
}
</style>
