<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { onBeforeRouteLeave, onBeforeRouteUpdate, useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Clock, Check, Warning, ArrowLeft, ArrowRight } from '@element-plus/icons-vue'
import MarkdownView from '@/components/MarkdownView.vue'
import EmptyState from '@/components/EmptyState.vue'
import { abandonAttempt, attemptDetail, rateAnswer, saveAnswer, submitAttempt } from '@/api/exam'
import { questionDetail } from '@/api/bank'
import { ApiError } from '@/utils/http'
import { SaveTracker } from '@/utils/saveState'
import { registerUnsavedGuard, unregisterUnsavedGuard, type UnsavedGuard } from '@/utils/unsavedGuard'
import type { FlushReport, SaveEndState, SaveStatus } from '@/utils/saveState'
import type { AttemptDetailVO, AttemptQuestionFull, QuestionDetail } from '@/api/types'

const route = useRoute()
const router = useRouter()
const attemptId = computed(() => Number(route.params.attemptId))

const loading = ref(true)
const loadError = ref('')
const detail = ref<AttemptDetailVO | null>(null)
const questions = ref<AttemptQuestionFull[]>([])
const currentIndex = ref(0)

const answers = reactive<Record<number, string>>({})
const ratings = reactive<Record<number, 0 | 1 | 2 | undefined>>({})
/** 逐题保存状态（saved/pending/saving/failed）——答题卡按题区分待保存、已保存、保存失败（E01） */
const tracker = new SaveTracker()
const saveStates = reactive<Record<number, SaveStatus>>({})
tracker.onChange(() => {
  const snap = tracker.snapshot()
  for (const k of Object.keys(saveStates)) delete saveStates[Number(k)]
  for (const [k, v] of Object.entries(snap)) saveStates[Number(k)] = v
})
const refVisible = reactive<Record<number, boolean>>({})
const detailMap = reactive<Record<number, QuestionDetail | null>>({})
const detailLoading = reactive<Record<number, boolean>>({})
const detailFailed = reactive<Record<number, boolean>>({})

const lastSavedAt = ref('')
const remainSec = ref(0)
const submitting = ref(false)
const abandoning = ref(false)
/** 手动交卷前的暂存排空中（锁定本轮操作，等待最新答案完成暂存） */
const preFlushing = ref(false)
/** 截止时间已到（到点后禁止继续编辑） */
const deadlinePassed = ref(false)
const ratingLoading = ref<number | null>(null)
const leavingCleanly = ref(false)

const saveTimers = new Map<number, ReturnType<typeof setTimeout>>()
let clockTimer: ReturnType<typeof setInterval> | null = null
let deadlineTs = 0
let autoSubmitTriggered = false
let submitLock = false

const current = computed<AttemptQuestionFull | null>(() => questions.value[currentIndex.value] ?? null)
const currentDetail = computed<QuestionDetail | null>(() => (current.value ? detailMap[current.value.questionId] ?? null : null))
const answeredCount = computed(() => questions.value.filter((q) => (answers[q.questionId] ?? '').trim().length > 0).length)
const ratedCount = computed(() => questions.value.filter((q) => ratings[q.questionId] !== undefined).length)
const pendingCount = computed(() => Object.values(saveStates).filter((s) => s === 'pending').length)
const savingCount = computed(() => Object.values(saveStates).filter((s) => s === 'saving').length)
const failedQids = computed(() => questions.value.map((q) => q.questionId).filter((id) => saveStates[id] === 'failed'))
/** 输入锁：交卷排空中 / 交卷 / 弃考 / 截止后一律禁止继续编辑 */
const inputLock = computed(() => submitting.value || abandoning.value || preFlushing.value || deadlinePassed.value)
const anyBusy = computed(() => submitting.value || abandoning.value || preFlushing.value)

function qIndex(qid: number): number {
  const idx = questions.value.findIndex((q) => q.questionId === qid)
  return idx >= 0 ? idx + 1 : qid
}

function statusOfQ(qid: number): SaveStatus {
  return saveStates[qid] ?? 'saved'
}

const timerText = computed(() => {
  const s = Math.max(0, remainSec.value)
  const h = Math.floor(s / 3600)
  const m = Math.floor((s % 3600) / 60)
  const sec = s % 60
  const mm = String(m).padStart(2, '0')
  const ss = String(sec).padStart(2, '0')
  return h > 0 ? `${String(h).padStart(2, '0')}:${mm}:${ss}` : `${mm}:${ss}`
})

function diffLabel(d: number): string {
  return d === 1 ? '简单' : d === 3 ? '困难' : '中等'
}
function diffClass(d: number): string {
  return d === 1 ? 'v2-tag-success' : d === 3 ? 'v2-tag-danger' : 'v2-tag-warning'
}
function normRating(v: unknown): 0 | 1 | 2 | undefined {
  if (v == null) return undefined
  const n = Number(v)
  return n === 0 || n === 1 || n === 2 ? n : undefined
}
function isE4101(err: unknown): boolean {
  return err instanceof ApiError && String(err.code) === 'E4101'
}

async function ensureQuestionDetail(qid: number, force = false): Promise<void> {
  if (!force && (detailMap[qid] !== undefined || detailLoading[qid])) return
  detailLoading[qid] = true
  try {
    detailMap[qid] = await questionDetail(qid)
    detailFailed[qid] = false
  } catch {
    detailMap[qid] = null
    detailFailed[qid] = true
  } finally {
    detailLoading[qid] = false
  }
}

function initTimer(startAt: string, durationMin: number): void {
  const parsed = new Date((startAt || '').replace(' ', 'T')).getTime()
  deadlineTs = Number.isFinite(parsed) ? parsed + durationMin * 60_000 : Date.now() + durationMin * 60_000
  tickClock()
  clockTimer = setInterval(tickClock, 1000)
}

function stopClock(): void {
  if (clockTimer !== null) {
    clearInterval(clockTimer)
    clockTimer = null
  }
}

function tickClock(): void {
  if (!detail.value || detail.value.attempt.status !== 'ONGOING') return
  remainSec.value = Math.max(0, Math.floor((deadlineTs - Date.now()) / 1000))
  if (remainSec.value <= 0 && !autoSubmitTriggered) {
    autoSubmitTriggered = true
    deadlinePassed.value = true // 到点即锁输入（禁止继续编辑）
    void doSubmit(true)
  }
}

function clearSaveTimer(qid: number): void {
  const t = saveTimers.get(qid)
  if (t !== undefined) {
    clearTimeout(t)
    saveTimers.delete(qid)
  }
}

function onAnswerInput(qid: number): void {
  tracker.markDirty(qid)
  clearSaveTimer(qid)
  saveTimers.set(qid, setTimeout(() => {
    saveTimers.delete(qid)
    void enqueueSave(qid)
  }, 900))
}

function onAnswerUpdate(qid: number, val: string | number): void {
  answers[qid] = String(val)
  onAnswerInput(qid)
}

/**
 * 入队一次暂存（同题串行由 SaveTracker 保证，乱序完成不会覆盖新内容）。
 * 场次 ID 在发起前捕获；响应仅在场次仍匹配时应用（换场次后迟到的暂存不落 UI）。
 */
function enqueueSave(targetQid: number): Promise<SaveEndState> {
  clearSaveTimer(targetQid)
  const seq = loadSeq
  const targetAttemptId = attemptId.value
  return tracker.enqueue(
    targetQid,
    async () => {
      const content = answers[targetQid] ?? ''
      const res = await saveAnswer(targetAttemptId, targetQid, content, { silent: true })
      if (
        seq === loadSeq && attemptId.value === targetAttemptId &&
        detail.value?.attempt.id === targetAttemptId &&
        detail.value.attempt.status === 'ONGOING'
      ) {
        lastSavedAt.value = (res.savedAt || '').replace('T', ' ').slice(11, 19)
      }
    },
    {
      guard: () => attemptId.value === targetAttemptId && detail.value?.attempt.id === targetAttemptId,
      onError: (err) => {
        if (isE4101(err)) {
          void handleAlreadySubmitted('考试已交卷，暂存通道已关闭')
        } else {
          const label = `第 ${qIndex(targetQid)} 题`
          ElMessage.error(err instanceof ApiError ? `${label}暂存失败：${err.message}` : `${label}答案暂存失败，可稍后重试保存`)
        }
      },
    },
  )
}

/** 排空全部待保存（交卷 / 弃考 / 离开前）：只补发 pending，不自动重试 failed */
function flushAllDirty(): Promise<FlushReport> {
  return tracker.flushAll((k) => void enqueueSave(k))
}

async function jumpTo(index: number): Promise<void> {
  if (index < 0 || index >= questions.value.length || index === currentIndex.value) return
  if (inputLock.value) return
  const prevQ = current.value
  if (prevQ) void enqueueSave(prevQ.questionId)
  currentIndex.value = index
  void ensureQuestionDetail(questions.value[index].questionId)
}

function toggleRef(qid: number): void {
  refVisible[qid] = !refVisible[qid]
  if (refVisible[qid]) void ensureQuestionDetail(qid)
}

async function submitRating(qid: number, value: 0 | 1 | 2): Promise<void> {
  if (ratingLoading.value !== null || anyBusy.value) return
  ratingLoading.value = qid
  try {
    const res = await rateAnswer(attemptId.value, qid, value)
    ratings[qid] = res.selfRating
    ElMessage.success(`已记录自评：${value === 0 ? '不会' : value === 1 ? '模糊' : '掌握'}`)
  } catch (err) {
    if (isE4101(err)) {
      await handleAlreadySubmitted('本场已交卷，答题页不可再修改自评；未评题可在报告页补评')
    } else {
      ElMessage.error(err instanceof ApiError ? `自评失败：${err.message}` : '自评提交失败')
    }
  } finally {
    ratingLoading.value = null
  }
}

async function handleAlreadySubmitted(msg: string): Promise<void> {
  if (detail.value) detail.value.attempt.status = 'SUBMITTED'
  stopClock()
  leavingCleanly.value = true
  ElMessage.warning(msg)
  await router.replace({ name: 'exam-report', params: { attemptId: attemptId.value } })
}

async function confirmSubmit(): Promise<void> {
  // 截止后自动交卷若失败，仍允许手动重试交卷（submitLock 防与自动路径重复提交）
  if (anyBusy.value) return
  const seq = loadSeq
  const unAnswered = questions.value.length - answeredCount.value
  const unRated = questions.value.length - ratedCount.value
  try {
    await ElMessageBox.confirm(
      `共 ${questions.value.length} 题：已作答 ${answeredCount.value} 题（未作答 ${unAnswered} 题），已自评 ${ratedCount.value} 题（未自评 ${unRated} 题按 0 分计入，交卷后可在报告页补评一次）。确认交卷？`,
      '交卷确认',
      { confirmButtonText: '确认交卷', cancelButtonText: '继续作答', type: 'warning' },
    )
  } catch {
    return
  }
  if (seq === loadSeq && !deadlinePassed.value) await doSubmit(false)
  else if (seq === loadSeq && !submitLock) await doSubmit(true)
}

/**
 * 交卷（E01/E02）：
 * - 先锁定并等待最新答案完成暂存；仍有失败或在途时不提交——
 *   手动交卷展示失败题号 +「重试保存」「继续作答」，解除提交锁并保留输入；
 * - 自动交卷（截止到点）保持原截止规则：到点必须交卷、不重复提交，
 *   未能保存的答案如实告知，以服务端确认为准。
 */
async function doSubmit(auto: boolean, retry = false): Promise<void> {
  if (submitLock || abandoning.value || submitting.value || detail.value?.attempt.status !== 'ONGOING') return
  const seq = loadSeq
  submitLock = true
  if (retry) for (const k of tracker.failedKeys()) tracker.markRetry(k)
  saveTimers.forEach((t) => clearTimeout(t))
  saveTimers.clear()
  preFlushing.value = true
  const report = await flushAllDirty()
  if (seq !== loadSeq || detail.value?.attempt.status !== 'ONGOING') return
  preFlushing.value = false
  auto = auto || deadlinePassed.value
  if (!report.clean) {
    if (!auto) {
      // 手动交卷：不提交，解锁并保留输入
      submitLock = false
      const nums = [...report.failed, ...report.saving, ...report.pending].map(qIndex).join('、')
      if (retry) {
        ElMessage.warning(`第 ${nums} 题仍未保存，本次交卷已取消，输入已保留`)
        return
      }
      const inflightNote = report.pending.length ? `另有 ${report.pending.length} 题答案在途暂存` : ''
      try {
        await ElMessageBox.confirm(
          `第 ${nums} 题答案暂存失败${inflightNote ? `，${inflightNote}` : ''}。未保存的答案不会随本次交卷提交。可重试保存后交卷，或继续作答。`,
          '暂存未完成',
          { type: 'warning', distinguishCancelAndClose: true, confirmButtonText: '重试保存并交卷', cancelButtonText: '继续作答' },
        )
      } catch {
        return // 继续作答 / 关闭：解除提交锁，输入保留
      }
      if (seq === loadSeq && !deadlinePassed.value) await doSubmit(false, true)
      return
    }
    // 自动交卷：截止时间硬规则，到点必须交卷（未保存答案随后如实告知）
    deadlinePassed.value = true
  }
  await submitNow(auto, report)
}

/** 实际提交（仅一次；成功信息以服务端确认为准，失败保持状态可重试） */
async function submitNow(auto: boolean, report: FlushReport): Promise<void> {
  submitting.value = true
  try {
    await submitAttempt(attemptId.value)
    if (detail.value) detail.value.attempt.status = 'SUBMITTED'
    stopClock()
    leavingCleanly.value = true
    if (auto) {
      if (report && !report.clean) {
        const unsaved = Array.from(new Set([...report.failed, ...report.saving, ...report.pending])).map(qIndex).join('、')
        ElMessage.warning(
          `已到截止时间并自动交卷；${unsaved ? `第 ${unsaved} 题` : '部分题目'}最新答案未能保存，请以成绩报告为准`,
        )
      } else {
        ElMessage.success('考试时间到，已为你自动交卷')
      }
    } else {
      ElMessage.success('交卷成功，正在生成成绩报告')
    }
    await router.replace({ name: 'exam-report', params: { attemptId: attemptId.value } })
  } catch (err) {
    submitting.value = false
    submitLock = false
    if (isE4101(err)) {
      await handleAlreadySubmitted('检测到本场考试已交卷，已为你跳转至成绩报告')
    } else {
      // 失败保持页面状态：可重试交卷或核对已暂存内容
      ElMessage.error(err instanceof ApiError ? `交卷失败：${err.message}` : '交卷失败，请检查网络后重试')
    }
  }
}

async function doAbandon(): Promise<void> {
  if (abandoning.value || submitting.value) return
  try {
    await ElMessageBox.confirm('确定弃考吗？弃考后本场将立即结束，不能继续作答，也不能补评打分。', '弃考确认', {
      confirmButtonText: '确认弃考',
      cancelButtonText: '继续考试',
      type: 'error',
    })
  } catch {
    return
  }
  if (anyBusy.value || deadlinePassed.value || detail.value?.attempt.status !== 'ONGOING') return
  abandoning.value = true
  try {
    await flushAllDirty()
    if (detail.value?.attempt.status !== 'ONGOING') return
    if (deadlinePassed.value) {
      abandoning.value = false
      return doSubmit(true)
    }
    await abandonAttempt(attemptId.value)
    stopClock()
    leavingCleanly.value = true
    ElMessage.success('已弃考，本场考试已结束')
    await router.replace('/exam')
  } catch (err) {
    abandoning.value = false
    if (isE4101(err)) {
      await handleAlreadySubmitted('本场考试状态已变更（可能已交卷）')
    } else {
      ElMessage.error(err instanceof ApiError ? `弃考失败：${err.message}` : '弃考操作失败')
    }
  }
}

const examUnsavedGuard: UnsavedGuard = {
  hasUnsaved: () => !leavingCleanly.value && detail.value?.attempt.status === 'ONGOING',
  confirmLeave: async () => {
    const ok = await confirmExamLeave()
    if (ok) leavingCleanly.value = true
    return ok
  },
}

async function confirmExamLeave(): Promise<boolean> {
  if (leavingCleanly.value || !detail.value || detail.value.attempt.status !== 'ONGOING') return true
  if (anyBusy.value) return false
  // 离开前尽力暂存：清掉防抖直接补发，等待最多 2.5 秒
  saveTimers.forEach((t) => clearTimeout(t))
  saveTimers.clear()
  try {
    await Promise.race([flushAllDirty(), new Promise((r) => setTimeout(r, 2500))])
  } catch {
    /* 离开页面前尽力暂存即可 */
  }
  if (tracker.report().clean) return true
  // 保存超时/失败：明确告知风险，用户可选择留在页面（E02 不得静默放行）
  const nums = [...tracker.failedKeys(), ...tracker.pendingKeys(), ...tracker.savingKeys()].map(qIndex).join('、')
  try {
    await ElMessageBox.confirm(
      `第 ${nums} 题答案尚未确认保存成功（保存超时）。现在离开，这些最新修改可能丢失；留在页面可重试保存后再交卷。`,
      '离开确认',
      { type: 'warning', confirmButtonText: '仍要离开（未保存内容可能丢失）', cancelButtonText: '留在页面' },
    )
  } catch {
    return false
  }
  return true
}
onBeforeRouteLeave(confirmExamLeave)
onBeforeRouteUpdate((to, from) => to.params.attemptId === from.params.attemptId || confirmExamLeave())

let loadSeq = 0

function clearRecord(rec: Record<number, unknown>): void {
  for (const k of Object.keys(rec)) delete rec[Number(k)]
}

async function loadAttempt(id: number): Promise<void> {
  const seq = ++loadSeq
  stopClock()
  saveTimers.forEach((t) => clearTimeout(t))
  saveTimers.clear()
  clearRecord(answers)
  clearRecord(ratings)
  tracker.clear()
  clearRecord(refVisible)
  clearRecord(detailMap)
  clearRecord(detailLoading)
  clearRecord(detailFailed)
  detail.value = null
  questions.value = []
  currentIndex.value = 0
  loadError.value = ''
  submitting.value = false
  abandoning.value = false
  preFlushing.value = false
  deadlinePassed.value = false
  autoSubmitTriggered = false
  submitLock = false
  leavingCleanly.value = false
  loading.value = true

  if (!Number.isFinite(id) || id <= 0) {
    loadError.value = '无效的考试场次 ID'
    loading.value = false
    return
  }
  try {
    const res = await attemptDetail(id)
    if (seq !== loadSeq) return
    detail.value = res
    if (res.attempt.status === 'SUBMITTED') {
      leavingCleanly.value = true
      await router.replace({ name: 'exam-report', params: { attemptId: id } })
      return
    }
    // E3 后端已按 sort_order 排好序返回，且响应项不含 sortOrder 字段，保持原顺序
    questions.value = [...res.questions]
    for (const q of questions.value) {
      answers[q.questionId] = q.content ?? ''
      ratings[q.questionId] = normRating(q.selfRating)
    }
    // 已有草稿载入后全部视为已保存基线
    tracker.seed(questions.value.map((q) => q.questionId))
    if (res.attempt.status === 'ONGOING') {
      initTimer(res.attempt.startAt, res.attempt.durationMin)
      if (questions.value[0]) void ensureQuestionDetail(questions.value[0].questionId)
    }
  } catch (err) {
    if (seq !== loadSeq) return
    loadError.value = err instanceof ApiError ? `${err.message}（错误码 ${String(err.code)}）` : '考试详情加载失败'
  } finally {
    if (seq === loadSeq) loading.value = false
  }
}

onMounted(() => {
  registerUnsavedGuard(examUnsavedGuard)
  void loadAttempt(attemptId.value)
})

watch(
  () => route.params.attemptId,
  (next, prev) => {
    if (next === prev) return
    void loadAttempt(Number(next))
  },
)

onBeforeUnmount(() => {
  loadSeq++
  tracker.clear()
  stopClock()
  saveTimers.forEach((t) => clearTimeout(t))
  saveTimers.clear()
  unregisterUnsavedGuard(examUnsavedGuard)
})
</script>

<template>
  <div class="exam-run-page">
    <div v-if="loading" class="v2-card v2-card-pad"><div class="v2-skeleton sk-main" /></div>

    <div v-else-if="loadError" class="v2-card">
      <EmptyState glyph="!" :description="loadError">
        <template #action>
          <el-button type="primary" @click="router.push('/exam')">返回试卷列表</el-button>
        </template>
      </EmptyState>
    </div>

    <!-- 已弃考 -->
    <div v-else-if="detail && detail.attempt.status === 'ABANDONED'" class="v2-card">
      <EmptyState glyph="■" description="本场考试已弃考，无法继续作答。">
        <template #action>
          <div class="row wrap center-btns">
            <el-button type="primary" @click="router.push('/exam')">返回试卷列表</el-button>
            <el-button @click="router.push({ name: 'exam-report', params: { attemptId } })">查看留档记录</el-button>
          </div>
        </template>
      </EmptyState>
    </div>

    <template v-else-if="detail && current">
      <!-- 顶栏 -->
      <header class="v2-card run-header">
        <div class="row wrap">
          <el-button text :icon="ArrowLeft" :disabled="anyBusy" @click="router.push('/exam')">试卷列表</el-button>
          <h1 class="run-title">在线考试 · 场次 #{{ attemptId }}</h1>
          <span class="v2-tag v2-tag-brand">{{ answeredCount }} / {{ questions.length }} 已作答</span>
          <span class="v2-tag">已自评 {{ ratedCount }}</span>
        </div>
        <div class="row wrap">
          <span
            class="save-indicator small"
            :class="{ saving: savingCount > 0 || pendingCount > 0, danger: failedQids.length > 0 }"
          >
            <template v-if="submitting">正在交卷…</template>
            <template v-else-if="preFlushing">交卷前正在暂存…</template>
            <template v-else-if="failedQids.length > 0">第 {{ failedQids.map(qIndex).join('、') }} 题暂存失败</template>
            <template v-else-if="savingCount > 0 || pendingCount > 0">暂存中…</template>
            <template v-else-if="lastSavedAt">已自动暂存 {{ lastSavedAt }}</template>
            <template v-else>作答自动暂存已开启</template>
          </span>
          <div class="timer-chip" :class="{ danger: remainSec <= 300 }">
            <el-icon><Clock /></el-icon>
            <span class="mono timer-text">{{ timerText }}</span>
          </div>
          <el-button type="danger" text :disabled="anyBusy" :loading="abandoning" @click="doAbandon">弃考</el-button>
          <el-button type="primary" :loading="submitting" :disabled="anyBusy" @click="confirmSubmit">交卷</el-button>
        </div>
      </header>

      <div class="run-layout">
        <!-- 左侧题号导航卡 -->
        <aside class="v2-card nav-card">
          <div class="nav-card-head">
            <h3>答题卡</h3>
            <span class="tiny muted">点击题号跳转</span>
          </div>
          <div class="nav-legend tiny muted">
            <span class="lg-item"><i class="sw done" />已保存</span>
            <span class="lg-item"><i class="sw pend" />待保存</span>
            <span class="lg-item"><i class="sw fail" />保存失败</span>
            <span class="lg-item"><i class="sw rated" />已自评</span>
            <span class="lg-item"><i class="sw cur" />当前题</span>
          </div>
          <div class="q-grid">
            <button
              v-for="(q, idx) in questions"
              :key="q.questionId"
              type="button"
              class="q-cell"
              :class="{
                done: statusOfQ(q.questionId) === 'saved' && (answers[q.questionId] ?? '').trim().length > 0,
                pending: statusOfQ(q.questionId) === 'pending',
                saving: statusOfQ(q.questionId) === 'saving',
                failed: statusOfQ(q.questionId) === 'failed',
                rated: ratings[q.questionId] !== undefined,
                cur: idx === currentIndex,
              }"
              :disabled="inputLock"
              @click="jumpTo(idx)"
            >{{ idx + 1 }}</button>
          </div>
          <div class="nav-summary">
            <div class="sum-row"><span class="muted">已作答</span><b>{{ answeredCount }} / {{ questions.length }}</b></div>
            <div class="sum-row"><span class="muted">已自评</span><b>{{ ratedCount }} / {{ questions.length }}</b></div>
            <div class="sum-row"><span class="muted">剩余时间</span><b class="mono">{{ timerText }}</b></div>
            <el-button type="primary" style="width: 100%" :loading="submitting" :disabled="anyBusy" @click="confirmSubmit">
              交卷
            </el-button>
          </div>
        </aside>

        <!-- 右侧题目与作答区 -->
        <div class="q-main">
          <section class="v2-card q-card">
            <div class="q-head">
              <div class="row wrap">
                <span class="v2-tag v2-tag-brand">第 {{ currentIndex + 1 }} / {{ questions.length }} 题</span>
                <span class="v2-tag" :class="diffClass(current.difficulty)">{{ diffLabel(current.difficulty) }}</span>
                <span v-if="ratings[current.questionId] !== undefined" class="v2-tag v2-tag-success">
                  已自评：{{ ratings[current.questionId] === 2 ? '掌握 (100%)' : ratings[current.questionId] === 1 ? '模糊 (60%)' : '不会 (0)' }}
                </span>
              </div>
              <router-link :to="`/question/${current.questionId}`" target="_blank" class="small">新窗口打开题目</router-link>
            </div>

            <h2 class="q-title">{{ current.title }}</h2>

            <div v-if="detailLoading[current.questionId]" class="v2-skeleton sk-stem" />
            <MarkdownView v-else-if="currentDetail?.stem" :content="currentDetail.stem" />
            <div v-else-if="detailFailed[current.questionId]" class="stem-fallback tiny muted">
              题目详情暂不可用（题目可能已下架），本场快照标题与作答不受影响。
            </div>

            <!-- 作答区 -->
            <div class="answer-box">
              <div class="row-between answer-bar">
                <label :for="`ans-${current.questionId}`" class="ans-label">我的作答（支持 Markdown / 代码块，自动暂存）</label>
                <span class="tiny muted">{{ (answers[current.questionId] ?? '').length }} / 3000 字</span>
              </div>
              <el-input
                :id="`ans-${current.questionId}`"
                :model-value="answers[current.questionId] ?? ''"
                type="textarea"
                :rows="10"
                maxlength="3000"
                :disabled="inputLock"
                placeholder="请在此输入你的答案要点、原理说明或代码示例（支持 Markdown 语法）…"
                class="ans-textarea"
                @update:model-value="(v: string | number) => onAnswerUpdate(current!.questionId, v)"
                @blur="enqueueSave(current!.questionId)"
              />
              <div class="preview-toggle">
                <el-collapse accordion>
                  <el-collapse-item title="预览 Markdown 作答效果" :name="current.questionId">
                    <MarkdownView :content="answers[current.questionId] || '（暂未填写内容）'" />
                  </el-collapse-item>
                </el-collapse>
              </div>
            </div>

            <!-- 自评面板 -->
            <div class="self-rate-box">
              <div class="row-between wrap">
                <div>
                  <h4>本卷自评（可选，交卷前可自由调整）</h4>
                  <p class="tiny muted">交卷后未评题可在成绩报告页补评一次；已评题交卷后不可更改。</p>
                </div>
                <el-button size="small" :type="refVisible[current.questionId] ? 'primary' : 'default'" plain @click="toggleRef(current.questionId)">
                  {{ refVisible[current.questionId] ? '收起参考速答' : '对照参考速答自评' }}
                </el-button>
              </div>

              <div v-if="refVisible[current.questionId]" class="ref-answer">
                <h5>参考速答（② 维）</h5>
                <MarkdownView
                  v-if="currentDetail"
                  :content="currentDetail.quickAnswer"
                  empty-text="参考速答为空"
                />
                <p v-else class="small muted">参考答案暂不可用（题目可能已下架），可凭记忆要点自评。</p>
                <router-link :to="`/question/${current.questionId}`" target="_blank" class="tiny">查看完整 9 维解析 →</router-link>
              </div>

              <div class="rate-btns">
                <el-button :type="ratings[current.questionId] === 0 ? 'danger' : 'default'" :loading="ratingLoading === current.questionId" :disabled="inputLock" @click="submitRating(current.questionId, 0)">
                  0 · 不会（0 分）
                </el-button>
                <el-button :type="ratings[current.questionId] === 1 ? 'warning' : 'default'" :loading="ratingLoading === current.questionId" :disabled="inputLock" @click="submitRating(current.questionId, 1)">
                  1 · 模糊（60%）
                </el-button>
                <el-button :type="ratings[current.questionId] === 2 ? 'success' : 'default'" :loading="ratingLoading === current.questionId" :disabled="inputLock" @click="submitRating(current.questionId, 2)">
                  2 · 掌握（100%）
                </el-button>
              </div>
            </div>
          </section>

          <!-- 上下题切换 -->
          <div class="prev-next">
            <el-button :icon="ArrowLeft" :disabled="currentIndex === 0 || inputLock" @click="jumpTo(currentIndex - 1)">上一题</el-button>
            <span class="small muted"><el-icon v-if="savingCount || pendingCount" class="is-loading"><Warning /></el-icon> <el-icon v-else><Check /></el-icon> 切换题目自动保存当前作答</span>
            <el-button v-if="currentIndex < questions.length - 1" type="primary" :disabled="inputLock" @click="jumpTo(currentIndex + 1)">
              下一题 <el-icon class="el-icon--right"><ArrowRight /></el-icon>
            </el-button>
            <el-button v-else type="success" :loading="submitting" :disabled="anyBusy" @click="confirmSubmit">完成作答并交卷</el-button>
          </div>
        </div>
      </div>
    </template>
  </div>
</template>

<style scoped>
.sk-main { height: 460px; }
.center-btns { justify-content: center; }

.run-header {
  position: sticky;
  top: var(--v2-topbar-h);
  z-index: 20;
  padding: var(--v2-space-3) var(--v2-space-5);
  margin-bottom: var(--v2-space-5);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--v2-space-3);
  flex-wrap: wrap;
  box-shadow: var(--v2-shadow-md);
}
.run-title { font-size: var(--v2-fs-5); margin: 0; }
.save-indicator { color: var(--v2-text-3); }
.save-indicator.saving { color: var(--v2-warning); }
.save-indicator.danger { color: var(--v2-danger); font-weight: 600; }
.timer-chip {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 5px 12px;
  border-radius: var(--v2-radius-full);
  background: var(--v2-brand-weak);
  color: var(--v2-brand);
}
.timer-chip.danger { background: var(--v2-danger-weak); color: var(--v2-danger); }
.timer-text { font-size: var(--v2-fs-5); font-weight: 700; font-variant-numeric: tabular-nums; }

.run-layout {
  display: grid;
  grid-template-columns: 240px minmax(0, 1fr);
  gap: var(--v2-space-5);
  align-items: start;
}
.nav-card { position: sticky; top: calc(var(--v2-topbar-h) + 76px); }
.nav-card-head { padding: var(--v2-space-4) var(--v2-space-4) var(--v2-space-2); display: flex; align-items: baseline; justify-content: space-between; }
.nav-card-head h3 { font-size: var(--v2-fs-4); }
.nav-legend { padding: 0 var(--v2-space-4) var(--v2-space-3); display: flex; flex-wrap: wrap; gap: 8px; }
.lg-item { display: inline-flex; align-items: center; gap: 3px; }
.sw { width: 10px; height: 10px; border-radius: 2px; display: inline-block; border: 1px solid var(--v2-border-1); background: var(--v2-bg-card); }
.sw.done { background: var(--v2-brand-weak); }
.sw.pend { background: var(--v2-warning-weak); border-color: var(--v2-warning); }
.sw.fail { background: var(--v2-danger-weak); border-color: var(--v2-danger); }
.sw.rated { background: var(--v2-success-weak); border-color: var(--v2-success); }
.sw.cur { border: 2px solid var(--v2-brand); }

.q-grid { display: grid; grid-template-columns: repeat(5, 1fr); gap: 6px; padding: 0 var(--v2-space-4) var(--v2-space-4); }
.q-cell {
  aspect-ratio: 1;
  border-radius: var(--v2-radius-sm);
  border: 1px solid var(--v2-border-1);
  background: var(--v2-bg-card);
  color: var(--v2-text-2);
  font-size: var(--v2-fs-2);
  font-variant-numeric: tabular-nums;
  cursor: pointer;
}
.q-cell:disabled { cursor: not-allowed; opacity: 0.6; }
.q-cell.done { background: var(--v2-brand-weak); color: var(--v2-brand); border-color: transparent; }
.q-cell.pending { background: var(--v2-warning-weak); color: var(--v2-warning); border-color: var(--v2-warning); }
.q-cell.saving { background: var(--v2-warning-weak); color: var(--v2-warning); border-style: dashed; }
.q-cell.failed { background: var(--v2-danger-weak); color: var(--v2-danger); border-color: var(--v2-danger); font-weight: 700; }
.q-cell.rated { background: var(--v2-success-weak); color: var(--v2-success); border-color: var(--v2-success); }
.q-cell.cur { border: 2px solid var(--v2-brand); box-shadow: 0 0 0 2px var(--v2-brand-weak); font-weight: 700; }

.nav-summary { border-top: 1px solid var(--v2-border-2); padding: var(--v2-space-4); display: flex; flex-direction: column; gap: var(--v2-space-2); }
.sum-row { display: flex; justify-content: space-between; font-size: var(--v2-fs-2); color: var(--v2-text-2); }

.q-main { display: flex; flex-direction: column; gap: var(--v2-space-4); min-width: 0; }
.q-card { padding: var(--v2-space-6); }
.q-head { display: flex; align-items: center; justify-content: space-between; gap: var(--v2-space-3); flex-wrap: wrap; margin-bottom: var(--v2-space-4); }
.q-title { font-size: var(--v2-fs-6); line-height: var(--v2-lh-tight); margin: 0 0 var(--v2-space-4); }
.sk-stem { height: 80px; margin-bottom: var(--v2-space-4); }
.stem-fallback { margin-bottom: var(--v2-space-4); }

.answer-box { margin-top: var(--v2-space-5); }
.answer-bar { margin-bottom: var(--v2-space-2); }
.ans-label { font-size: var(--v2-fs-3); font-weight: 600; color: var(--v2-text-1); }
.ans-textarea :deep(.el-textarea__inner) {
  font-family: var(--v2-font-mono);
  line-height: 1.65;
  background: var(--v2-bg-sunken);
}
.preview-toggle { margin-top: var(--v2-space-2); }

.self-rate-box {
  margin-top: var(--v2-space-5);
  padding: var(--v2-space-4);
  border: 1px dashed var(--v2-border-1);
  border-radius: var(--v2-radius-md);
  background: var(--v2-bg-sunken);
}
.self-rate-box h4 { font-size: var(--v2-fs-3); margin: 0 0 2px; }
.ref-answer {
  margin-top: var(--v2-space-3);
  padding: var(--v2-space-4);
  background: var(--v2-bg-card);
  border: 1px solid var(--v2-border-2);
  border-radius: var(--v2-radius-sm);
}
.ref-answer h5 { font-size: var(--v2-fs-2); color: var(--v2-brand); margin: 0 0 var(--v2-space-2); }
.rate-btns { display: flex; flex-wrap: wrap; gap: var(--v2-space-3); margin-top: var(--v2-space-3); }

.prev-next { display: flex; align-items: center; justify-content: space-between; gap: var(--v2-space-3); flex-wrap: wrap; }

@media (min-width: 1920px) {
  .run-layout { grid-template-columns: 280px minmax(0, 1fr); }
}
@media (max-width: 1023px) {
  .run-layout { grid-template-columns: minmax(0, 1fr); }
  .nav-card { position: static; order: 2; }
}
</style>
