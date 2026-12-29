<script setup lang="ts">
/**
 * U7 题目详情（B5 详情 + L20 个人学习态 并行；进入自动 L7 阅读计数）
 * - 三栏高密度：左侧 9 维目录 TOC / 中间题干+分层题解 / 右侧学习动作栏
 * - 动作：标记已掌握·待复习（L6）/ 收藏（L3/L4）/ 加入错题本（L9）/ 进入刷题 / AI 追问本题
 * - Markdown 个人笔记（L11 读取 / L12 保存 / L13 删除），双主题全兼容
 */
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { onBeforeRouteLeave, onBeforeRouteUpdate, useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { questionDetail } from '@/api/bank'
import {
  addFavorite,
  addWrong,
  deleteNote,
  markRead,
  myNote,
  questionLearnState,
  removeFavorite,
  saveNote,
  updateLearnStatus,
} from '@/api/learning'
import type { LearnStatus, QuestionDetail, QuestionLearnStateVO } from '@/api/types'
import EmptyState from '@/components/EmptyState.vue'
import MarkdownView from '@/components/MarkdownView.vue'
import { registerUnsavedGuard, unregisterUnsavedGuard } from '@/utils/unsavedGuard'
import { ApiError } from '@/utils/http'
import { SaveTracker, createRequestSequence } from '@/utils/saveState'
import type { SaveStatus } from '@/utils/saveState'
import { useAuthStore } from '@/stores/auth'

const route = useRoute()
const router = useRouter()

const qid = computed(() => Number(route.params.id))

const loading = ref(false)
const error = ref('')
const detail = ref<QuestionDetail | null>(null)
const state = ref<QuestionLearnStateVO | null>(null)
const readCount = ref(0)

/* ---------- TOC（只列出存在的维度） ---------- */
interface TocItem {
  anchor: string
  label: string
}
const toc = computed<TocItem[]>(() => {
  const d = detail.value
  if (!d) return []
  const arr: TocItem[] = [{ anchor: 'dim-stem', label: '① 题目题干' }]
  if (d.quickAnswer) arr.push({ anchor: 'dim-quick', label: '② 面试速答' })
  if (d.deepAnalysis) arr.push({ anchor: 'dim-deep', label: '③ 深度解析' })
  if (d.caseStudy) arr.push({ anchor: 'dim-case', label: '④ 实战案例' })
  if (d.codeExample) arr.push({ anchor: 'dim-code', label: '⑤ 代码示例' })
  if (d.pitfalls) arr.push({ anchor: 'dim-pitfalls', label: '⑥ 常见误区' })
  if (d.followUps?.length) arr.push({ anchor: 'dim-followups', label: '⑦ 面试官追问' })
  if (d.versionDiff) arr.push({ anchor: 'dim-version', label: '⑧ 版本差异' })
  if (d.related?.length) arr.push({ anchor: 'dim-related', label: '⑨ 关联知识' })
  return arr
})

const activeAnchor = ref('')

function jumpTo(anchor: string): void {
  activeAnchor.value = anchor
  document.getElementById(anchor)?.scrollIntoView({ behavior: 'smooth', block: 'start' })
}

/* ---------- 加载（B5 + L20 并行，随后 L7 计数） ---------- */

const detailSeq = createRequestSequence()
async function load(): Promise<void> {
  const seq = detailSeq.next()
  const id = qid.value
  const epoch = authEpoch()
  const current = () => detailSeq.isCurrent(seq) && qid.value === id && authEpoch() === epoch
  loading.value = true
  error.value = ''
  activeAnchor.value = ''
  try {
    const [d, s] = await Promise.all([
      questionDetail(qid.value),
      questionLearnState(qid.value).catch(() => null),
    ])
    if (!current()) return
    detail.value = d
    state.value = s
    readCount.value = s?.readCount ?? 0
    // L7 阅读计数（唯一计数入口），返回最新次数
    void markRead(qid.value)
      .then((r) => {
        if (current()) readCount.value = r.readCount
      })
      .catch(() => {})
  } catch {
    if (!current()) return
    error.value = '题目加载失败，请稍后重试'
    detail.value = null
    state.value = null
  } finally {
    if (current()) loading.value = false
  }
}

/* ---------- 学习动作 ---------- */

async function setStatus(next: LearnStatus): Promise<void> {
  if (!detail.value || state.value?.status === next) return
  const prev = state.value?.status ?? 0
  if (state.value) state.value.status = next
  try {
    await updateLearnStatus(qid.value, next)
    ElMessage.success(next === 1 ? '已标记为已掌握' : next === 2 ? '已标记为待复习' : '已标记为未学')
  } catch {
    if (state.value) state.value.status = prev
  }
}

async function toggleFav(): Promise<void> {
  if (!state.value) return
  const next = !state.value.favorited
  state.value.favorited = next
  try {
    if (next) {
      await addFavorite(qid.value)
      ElMessage.success('已加入收藏')
    } else {
      await removeFavorite(qid.value)
      ElMessage.success('已取消收藏')
    }
  } catch {
    state.value.favorited = !next
  }
}

async function addToWrong(): Promise<void> {
  if (!state.value) return
  if (state.value.inWrongBook) {
    ElMessage.info('本题已在错题本中，可去错题本管理')
    void router.push('/wrong')
    return
  }
  try {
    await addWrong(qid.value)
    state.value.inWrongBook = true
    state.value.status = 2 // L9 服务端同步 learn_record.status=2
    ElMessage.success('已加入错题本，学习状态同步为待复习')
  } catch {
    /* 错误提示由 http 全局处理 */
  }
}

function goDrill(): void {
  void router.push({ name: 'drill' })
}

function askAi(): void {
  void router.push({ path: '/ai', query: { questionId: String(qid.value) } })
}

function goRelated(id: number): void {
  void router.push({ name: 'question-detail', params: { id } })
}

/* ---------- 个人笔记（Markdown，N01~N03） ----------
 * - 按题目 ID 隔离加载与草稿（内存，不写浏览器持久存储）；
 * - 读取/保存响应仅在「请求序号 + 题目 + 账号」均匹配时应用（N01 慢请求乱序）；
 * - 仅 404 + 业务码 L3101 视为无笔记开空白新稿；其他读取失败显示重试并禁止写入（N02 防覆盖）；
 * - 未保存修改在切题 / 收起 / 离开页面时三选一：保存后继续 / 放弃修改 / 继续编辑（N03）。
 */

const auth = useAuthStore()

const noteOpen = ref(false)
const noteLoading = ref(false)
const noteLoadFailed = ref(false)
const noteSaving = ref(false)
const noteMode = ref<'edit' | 'preview'>('edit')
/** 当前题草稿（仅供编辑器展示，真实草稿按题隔离在 drafts） */
const noteContent = ref('')
/** 服务端最近一次确认的内容（「放弃修改」的回滚基准） */
const noteServerContent = ref('')

/** 按题目 ID 隔离的草稿（仅内存，不写 localStorage/sessionStorage） */
const drafts = new Map<number, string>()

/** 逐题保存状态机：saved=已保存 / pending=未保存 / saving=保存中 / failed=保存失败 */
const noteTracker = new SaveTracker()
const noteStatus = ref<SaveStatus>('saved')
noteTracker.onChange(() => {
  noteStatus.value = noteTracker.statusOf(qid.value)
})

const noteLoadSeq = createRequestSequence()

/** 账号上下文：会话代数 + 用户 ID 任一变化即视为响应过期 */
function authEpoch(): string {
  return `${auth.sessionGen}:${auth.userInfo?.id ?? 0}`
}

function onNoteInput(v: string): void {
  noteContent.value = v
  drafts.set(qid.value, v)
  noteTracker.markDirty(qid.value)
}

/** 读取指定题目笔记（仅最新序号 + 题目 + 账号匹配时应用；仅 L3101 允许空白新稿） */
async function loadNote(targetQid: number): Promise<void> {
  const epoch = authEpoch()
  const seq = noteLoadSeq.next()
  noteLoading.value = true
  noteLoadFailed.value = false
  noteMode.value = 'edit'
  try {
    const n = await myNote(targetQid, { silent: true })
    if (!noteLoadSeq.isCurrent(seq) || qid.value !== targetQid || authEpoch() !== epoch) return
    noteContent.value = n.content
    noteServerContent.value = n.content
    drafts.set(targetQid, n.content)
    noteTracker.seed([targetQid])
  } catch (err) {
    if (!noteLoadSeq.isCurrent(seq) || qid.value !== targetQid || authEpoch() !== epoch) return
    if (err instanceof ApiError && err.status === 404 && String(err.code) === 'L3101') {
      // 契约规定的「无笔记」：允许写入空白新稿
      noteContent.value = ''
      noteServerContent.value = ''
      drafts.delete(targetQid)
      noteTracker.seed([targetQid])
    } else {
      // 断网 / 服务异常：不开放可写的空白编辑器，禁止可能覆盖已有内容的保存请求
      noteLoadFailed.value = true
    }
  } finally {
    if (noteLoadSeq.isCurrent(seq)) noteLoading.value = false
  }
}

async function openNote(): Promise<void> {
  if (noteOpen.value) {
    // 收起（N03）：有未保存修改时先过三选一保护
    if (!(await askBeforeLeaving('保存并收起'))) return
    noteLoadSeq.next()
    noteOpen.value = false
    return
  }
  noteOpen.value = true
  await loadNote(qid.value)
}

/** 保存指定题目笔记（发起前捕获题目 ID 与账号；guard 之外的迟到响应一律不应用） */
async function saveNoteNow(targetQid: number): Promise<boolean> {
  if (noteSaving.value || targetQid !== qid.value) return false
  const content = noteContent.value
  if (!content.trim() || content.length > 5000) {
    ElMessage.warning(content.trim() ? '笔记最长 5000 字' : '笔记内容不能为空，要清空请用删除')
    return false
  }
  noteSaving.value = true
  noteTracker.markRetry(targetQid)
  try {
    return await persistNote(targetQid)
  } finally {
    noteSaving.value = false
  }
}

async function persistNote(targetQid: number): Promise<boolean> {
  const epoch = authEpoch()
  const stillHere = (): boolean => qid.value === targetQid && authEpoch() === epoch
  const end = await noteTracker.enqueue(
    targetQid,
    async (ctx) => {
      const content = drafts.get(ctx.key) ?? ''
      await saveNote(ctx.key, content, { silent: true })
      // UI 副作用同样仅在本题仍匹配时应用；基准为本次实际落库快照
      if (stillHere()) {
        noteServerContent.value = content
        if (state.value) state.value.hasNote = true
        ElMessage.success('笔记已保存')
      }
    },
    {
      guard: stillHere,
      onError: (err) => {
        if (err instanceof ApiError) ElMessage.error(`笔记保存失败：${err.message}`)
        else ElMessage.error('笔记保存失败，请检查网络后重试')
      },
    },
  )
  return end === 'saved' && stillHere()
}

type NoteResolve = 'saved' | 'discarded' | 'keep'

/**
 * 未保存保护（N03）：针对 targetQid 的三选一对话。
 * confirm=保存后继续；cancel=放弃修改；X/ESC=继续编辑。
 * 「保存后继续」失败（保存失败停留本题）返回 false；明确放弃或保存成功返回 true。
 */
async function resolveUnsavedNote(targetQid: number, confirmLabel: string): Promise<boolean> {
  const epoch = authEpoch()
  if (!noteTracker.hasUnsaved([targetQid])) return true
  let choice: NoteResolve
  try {
    await ElMessageBox.confirm(
      `本题笔记有未保存的修改。可选择「${confirmLabel}」或「放弃修改」；关闭本框则继续编辑。`,
      '未保存的笔记',
      {
        type: 'warning',
        distinguishCancelAndClose: true,
        confirmButtonText: confirmLabel,
        cancelButtonText: '放弃修改',
      },
    )
    choice = 'saved'
  } catch (reason) {
    choice = reason === 'cancel' ? 'discarded' : 'keep'
  }
  if (choice === 'keep' || epoch !== authEpoch() || qid.value !== targetQid) return false
  if (choice === 'discarded') {
    // 明确放弃：回滚到服务端基准并清除未保存状态（不静默清除）
    noteContent.value = noteServerContent.value
    drafts.set(targetQid, noteServerContent.value)
    noteTracker.seed([targetQid])
    syncNoteBadge()
    return true
  }
  return saveNoteNow(targetQid)
}

async function removeNoteLocal(): Promise<void> {
  const targetQid = qid.value // 发起前捕获题目 ID
  const epoch = authEpoch()
  try {
    await ElMessageBox.confirm('删除这道题的笔记？删除后不可恢复。', '删除笔记', {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '保留',
    })
  } catch {
    return
  }
  if (authEpoch() !== epoch || targetQid !== qid.value || noteSaving.value) return
  noteSaving.value = true
  try {
    await deleteNote(targetQid)
    if (qid.value === targetQid && authEpoch() === epoch) {
      noteContent.value = ''
      noteServerContent.value = ''
      drafts.delete(targetQid)
      noteTracker.seed([targetQid])
      if (state.value) state.value.hasNote = false
      ElMessage.success('笔记已删除')
    }
  } catch {
    /* 错误提示由 http 全局处理 */
  } finally {
    noteSaving.value = false
  }
}

/* ---------- 未保存保护接线（N03：切题 / 离开页面 / 浏览器刷新） ---------- */

function syncNoteBadge(): void {
  noteStatus.value = noteTracker.statusOf(qid.value)
}

let noteGuardBusy = false
async function askBeforeLeaving(label: string): Promise<boolean> {
  if (noteGuardBusy || noteSaving.value) return false
  noteGuardBusy = true
  try {
    return await resolveUnsavedNote(qid.value, label)
  } finally {
    noteGuardBusy = false
  }
}

const guard = {
  hasUnsaved: () => noteSaving.value || noteTracker.hasUnsaved(),
  confirmLeave: () => askBeforeLeaving('保存并离开'),
}
onBeforeRouteLeave(guard.confirmLeave)
onBeforeRouteUpdate((to, from) => to.params.id === from.params.id || askBeforeLeaving('保存并切换'))

function clearSession(): void {
  detailSeq.next()
  noteLoadSeq.next()
  drafts.clear()
  noteTracker.clear()
  noteContent.value = noteServerContent.value = ''
  noteOpen.value = false
}
watch(authEpoch, clearSession, { flush: 'sync' })
watch(qid, (id) => {
  if (!Number.isFinite(id)) return
  syncNoteBadge()
  void load()
  if (noteOpen.value) void loadNote(id)
})

/* ---------- 展示辅助 ---------- */

const diffLabel = (d: number): string => (d === 1 ? '简单' : d === 2 ? '中等' : '困难')
const freqLabel = (f: number): string => (f === 3 ? '高频' : f === 2 ? '常考' : '拓展')
const statusLabel = (s: LearnStatus): string => (s === 1 ? '已掌握' : s === 2 ? '待复习' : '未学')

onMounted(() => {
  registerUnsavedGuard(guard)
  void load()
})

onBeforeUnmount(() => {
  unregisterUnsavedGuard(guard)
  clearSession()
})
</script>

<template>
  <div class="qd-page">
    <div class="row-between back-bar">
      <el-button text @click="router.back()">← 返回</el-button>
      <div class="row" style="gap: var(--v2-space-2)">
        <el-button size="small" @click="goDrill">进入刷题模式</el-button>
        <el-button size="small" type="primary" @click="askAi">🤖 向 AI 助教追问本题</el-button>
      </div>
    </div>

    <!-- 错误态 -->
    <div v-if="error" class="v2-card v2-card-pad error-box">
      <p class="muted">{{ error }}</p>
      <el-button size="small" type="primary" plain @click="load">重试</el-button>
    </div>

    <!-- 骨架 -->
    <div v-else-if="loading" class="detail-layout">
      <div class="v2-skeleton sk-toc" />
      <div class="v2-card v2-card-pad">
        <div class="v2-skeleton sk-h1" />
        <div class="v2-skeleton sk-line" />
        <div class="v2-skeleton sk-line" />
        <div class="v2-skeleton sk-line short" />
      </div>
    </div>

    <EmptyState v-else-if="!detail" description="题目不存在或已下架" glyph="📄" />

    <template v-else>
      <div class="detail-layout">
        <!-- 左栏：9 维目录 -->
        <nav class="toc" aria-label="题解目录">
          <button
            v-for="t in toc"
            :key="t.anchor"
            type="button"
            class="toc-item"
            :class="{ active: activeAnchor === t.anchor }"
            @click="jumpTo(t.anchor)"
          >
            {{ t.label }}
          </button>
        </nav>

        <!-- 中栏：题干 + 9 维题解 -->
        <article class="v2-card qd-main">
          <!-- 题头 -->
          <header class="qd-head">
            <h1 class="qd-title">{{ detail.title }}</h1>
            <div class="qmeta">
              <span class="v2-tag" :class="`diff-${detail.difficulty}`">{{ diffLabel(detail.difficulty) }}</span>
              <span class="v2-tag" :class="`freq-${detail.frequency}`">{{ freqLabel(detail.frequency) }}</span>
              <span v-for="t in detail.tags" :key="t" class="v2-tag">{{ t }}</span>
              <span v-for="e in detail.enterpriseTags" :key="e" class="v2-tag v2-tag-brand">{{ e }}</span>
              <span class="tiny muted">👁 {{ detail.viewCount }} 次浏览</span>
              <span v-if="readCount" class="tiny muted">· 我读过 {{ readCount }} 次</span>
            </div>
          </header>

          <!-- ① 题干 -->
          <section id="dim-stem" class="dim-sec">
            <p class="dim-tag">① 题目题干</p>
            <MarkdownView :content="detail.stem" />
          </section>

          <!-- ② 面试速答 -->
          <section v-if="detail.quickAnswer" id="dim-quick" class="dim-sec dim-quick">
            <p class="dim-tag">② 面试速答（≤200 字先声夺人）</p>
            <MarkdownView :content="detail.quickAnswer" />
          </section>

          <!-- ③ 深度解析 -->
          <section v-if="detail.deepAnalysis" id="dim-deep" class="dim-sec">
            <p class="dim-tag">③ 深度解析</p>
            <MarkdownView :content="detail.deepAnalysis" />
          </section>

          <!-- ④ 实战案例 -->
          <section v-if="detail.caseStudy" id="dim-case" class="dim-sec">
            <p class="dim-tag">④ 实战案例</p>
            <MarkdownView :content="detail.caseStudy" />
          </section>

          <!-- ⑤ 代码示例 -->
          <section v-if="detail.codeExample" id="dim-code" class="dim-sec">
            <div class="code-head">
              <p class="dim-tag">⑤ 代码示例</p>
            </div>
            <MarkdownView :content="detail.codeExample" />
          </section>

          <!-- ⑥ 常见误区 -->
          <section v-if="detail.pitfalls" id="dim-pitfalls" class="dim-sec dim-warn">
            <p class="dim-tag">⑥ 常见误区</p>
            <MarkdownView :content="detail.pitfalls" />
          </section>

          <!-- ⑦ 面试官追问 -->
          <section v-if="detail.followUps.length" id="dim-followups" class="dim-sec">
            <p class="dim-tag">⑦ 面试官追问（{{ detail.followUps.length }}）</p>
            <ol class="follow-list">
              <li v-for="(fu, i) in detail.followUps" :key="i" class="follow-item">
                <p class="follow-q">{{ fu.question }}</p>
                <p class="follow-hint tiny">💡 {{ fu.hint }}</p>
              </li>
            </ol>
          </section>

          <!-- ⑧ 版本差异 -->
          <section v-if="detail.versionDiff" id="dim-version" class="dim-sec">
            <p class="dim-tag">⑧ 版本差异</p>
            <MarkdownView :content="detail.versionDiff" />
          </section>

          <!-- ⑨ 关联知识 -->
          <section v-if="detail.related.length" id="dim-related" class="dim-sec">
            <p class="dim-tag">⑨ 关联知识</p>
            <div class="row wrap" style="gap: var(--v2-space-2)">
              <button
                v-for="rel in detail.related"
                :key="rel.id"
                type="button"
                class="rel-chip"
                @click="goRelated(rel.id)"
              >
                {{ rel.name }} →
              </button>
            </div>
          </section>
        </article>

        <!-- 右栏：学习动作 -->
        <aside class="qd-side">
          <!-- 学习状态 -->
          <div class="v2-card side-block">
            <p class="side-title">学习状态</p>
            <div class="act-row">
              <button
                v-for="s in ([0, 1, 2] as LearnStatus[])"
                :key="s"
                type="button"
                class="act-btn"
                :class="{ on: (state?.status ?? 0) === s, 'act-s1': s === 1, 'act-s2': s === 2 }"
                @click="setStatus(s)"
              >
                {{ statusLabel(s) }}
              </button>
            </div>
            <p class="tiny muted" style="margin-top: var(--v2-space-2)">标记后可在学习进度页筛选复习</p>
          </div>

          <!-- 收藏 / 错题 -->
          <div class="v2-card side-block">
            <div class="act-row">
              <button type="button" class="act-btn" :class="{ on: state?.favorited }" @click="toggleFav">
                {{ state?.favorited ? '★ 已收藏' : '☆ 收藏' }}
              </button>
              <button type="button" class="act-btn" :class="{ 'act-wrong': state?.inWrongBook }" @click="addToWrong">
                {{ state?.inWrongBook ? '✓ 在错题本' : '✗ 加入错题本' }}
              </button>
            </div>
            <div class="act-row" style="margin-top: var(--v2-space-2)">
              <button type="button" class="act-btn" @click="goDrill">🎲 去刷题</button>
              <button type="button" class="act-btn" @click="askAi">🤖 问 AI</button>
            </div>
          </div>

          <!-- 个人笔记 -->
          <div class="v2-card side-block">
            <div class="row-between">
              <p class="side-title">
                我的笔记{{ state?.hasNote ? ' · 已有' : '' }}
                <span
                  v-if="noteOpen && !noteLoading && !noteLoadFailed"
                  class="note-status"
                  :class="`note-status-${noteStatus}`"
                >
                  {{ noteStatus === 'saved' ? '已保存' : noteStatus === 'pending' ? '未保存' : noteStatus === 'saving' ? '保存中…' : '保存失败' }}
                </span>
              </p>
              <el-button text size="small" type="primary" @click="openNote">
                {{ noteOpen ? '收起 ▴' : '展开 ▾' }}
              </el-button>
            </div>
            <template v-if="noteOpen">
              <div v-if="noteLoading" class="v2-skeleton sk-line" />
              <!-- 读取失败（非 404/L3101）：禁止写入空稿，防覆盖已有笔记 -->
              <template v-else-if="noteLoadFailed">
                <p class="tiny note-error">笔记暂时无法加载</p>
                <el-button size="small" type="primary" plain @click="loadNote(qid)">重试</el-button>
              </template>
              <template v-else>
                <div class="row" style="gap: var(--v2-space-2); margin-bottom: var(--v2-space-2)">
                  <el-radio-group v-model="noteMode" size="small">
                    <el-radio-button value="edit">编辑</el-radio-button>
                    <el-radio-button value="preview">预览</el-radio-button>
                  </el-radio-group>
                  <span class="tiny muted">{{ noteContent.length }}/5000</span>
                </div>
                <el-input
                  v-show="noteMode === 'edit'"
                  :model-value="noteContent"
                  :disabled="noteSaving"
                  type="textarea"
                  :rows="8"
                  maxlength="5000"
                  show-word-limit
                  placeholder="记录你的理解、易错点与补充（支持 Markdown）"
                  @update:model-value="onNoteInput"
                />
                <div v-show="noteMode === 'preview'" class="note-preview">
                  <MarkdownView :content="noteContent" empty-text="暂无内容" />
                </div>
                <div class="row" style="gap: var(--v2-space-2); margin-top: var(--v2-space-3)">
                  <el-button size="small" type="primary" :loading="noteSaving" :disabled="noteStatus === 'saved'" @click="saveNoteNow(qid)">保存笔记</el-button>
                  <el-button size="small" text type="danger" :disabled="noteSaving" @click="removeNoteLocal">删除</el-button>
                </div>
              </template>
            </template>
            <p v-else class="tiny muted">支持 Markdown，随时记录这道题给你的启发</p>
          </div>
        </aside>
      </div>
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

/* ---------- 三栏布局（≥1366 三栏 / 小屏单栏） ---------- */
.detail-layout {
  display: grid;
  grid-template-columns: 220px minmax(0, 1fr) 320px;
  gap: var(--v2-space-5);
  align-items: start;
}
@media (min-width: 1920px) {
  .detail-layout {
    grid-template-columns: 280px minmax(0, 1fr) 360px;
  }
}
@media (max-width: 1365px) {
  .detail-layout {
    grid-template-columns: minmax(0, 1fr);
  }
}

.sk-toc {
  height: 220px;
}
.sk-h1 {
  height: 26px;
  width: 65%;
  margin-bottom: var(--v2-space-4);
}
.sk-line {
  height: 12px;
  width: 100%;
}
.sk-line.short {
  width: 45%;
}
.v2-card .v2-skeleton + .v2-skeleton {
  margin-top: var(--v2-space-3);
}

/* ---------- TOC ---------- */
.toc {
  position: sticky;
  top: calc(var(--v2-topbar-h) + var(--v2-space-4));
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.toc-item {
  text-align: left;
  padding: 7px 10px;
  border-radius: var(--v2-radius-sm);
  color: var(--v2-text-2);
  font-size: var(--v2-fs-2);
  border: 0;
  border-left: 2px solid transparent;
  background: transparent;
  cursor: pointer;
  font-family: inherit;
  white-space: nowrap;
}
.toc-item:hover {
  background: var(--v2-bg-subtle);
  color: var(--v2-text-1);
}
.toc-item.active {
  background: var(--v2-bg-subtle);
  color: var(--v2-brand);
  border-left-color: var(--v2-brand);
  font-weight: 600;
}
@media (max-width: 1365px) {
  .toc {
    position: static;
    flex-direction: row;
    overflow-x: auto;
    padding-bottom: var(--v2-space-2);
    gap: var(--v2-space-2);
  }
  .toc-item {
    border-left: 0;
    border-bottom: 2px solid transparent;
    border-radius: var(--v2-radius-sm) var(--v2-radius-sm) 0 0;
    flex-shrink: 0;
  }
  .toc-item.active {
    border-bottom-color: var(--v2-brand);
  }
}

/* ---------- 中栏题解 ---------- */
.qd-head {
  padding: var(--v2-space-6) var(--v2-space-6) var(--v2-space-4);
  border-bottom: 1px solid var(--v2-border-2);
}
.qd-title {
  font-size: var(--v2-fs-6);
  font-weight: 700;
  color: var(--v2-text-1);
  line-height: var(--v2-lh-tight);
  margin-bottom: var(--v2-space-3);
}
.qmeta {
  display: flex;
  align-items: center;
  gap: var(--v2-space-2);
  flex-wrap: wrap;
  font-size: var(--v2-fs-2);
  color: var(--v2-text-3);
}

.dim-sec {
  padding: var(--v2-space-5) var(--v2-space-6);
  border-top: 1px solid var(--v2-border-2);
  scroll-margin-top: calc(var(--v2-topbar-h) + var(--v2-space-4));
}
.dim-tag {
  display: inline-block;
  font-size: var(--v2-fs-1);
  color: var(--v2-brand);
  background: var(--v2-brand-weak);
  border-radius: var(--v2-radius-full);
  padding: 2px 10px;
  margin-bottom: var(--v2-space-3);
}
.dim-quick {
  background: var(--v2-bg-sunken);
}
.dim-warn {
  background: var(--v2-warning-weak);
}
.dim-warn .dim-tag {
  color: var(--v2-warning);
  background: var(--v2-bg-card);
}
.code-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.follow-list {
  list-style: none;
  display: flex;
  flex-direction: column;
  gap: var(--v2-space-3);
}
.follow-item {
  padding: var(--v2-space-3) var(--v2-space-4);
  background: var(--v2-bg-sunken);
  border: 1px solid var(--v2-border-2);
  border-radius: var(--v2-radius-sm);
}
.follow-q {
  color: var(--v2-text-1);
  font-weight: 600;
}
.follow-hint {
  color: var(--v2-text-3);
  margin-top: var(--v2-space-1);
}

.rel-chip {
  font-size: var(--v2-fs-2);
  color: var(--v2-text-2);
  border: 1px solid var(--v2-border-2);
  border-radius: var(--v2-radius-sm);
  padding: 5px 12px;
  background: var(--v2-bg-card);
  cursor: pointer;
  font-family: inherit;
}
.rel-chip:hover {
  border-color: var(--v2-brand);
  color: var(--v2-brand);
}

/* ---------- 右栏 ---------- */
.side-block {
  padding: var(--v2-space-5);
}
.side-block + .side-block {
  margin-top: var(--v2-space-4);
}
@media (max-width: 1365px) {
  .qd-side {
    display: grid;
    grid-template-columns: repeat(auto-fit, minmax(300px, 1fr));
    gap: var(--v2-space-4);
  }
  .side-block + .side-block {
    margin-top: 0;
  }
}
.side-title {
  font-size: var(--v2-fs-3);
  font-weight: 700;
  color: var(--v2-text-1);
  margin-bottom: var(--v2-space-3);
}
.act-row {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: var(--v2-space-2);
}
.act-btn {
  text-align: center;
  padding: 10px 4px;
  border-radius: var(--v2-radius-sm);
  border: 1px solid var(--v2-border-2);
  background: var(--v2-bg-card);
  cursor: pointer;
  font-size: var(--v2-fs-1);
  color: var(--v2-text-2);
  font-family: inherit;
}
.act-btn:hover {
  border-color: var(--v2-brand);
  color: var(--v2-brand);
}
.act-btn.on {
  background: var(--v2-brand-weak);
  border-color: transparent;
  color: var(--v2-brand);
  font-weight: 600;
}
.act-btn.act-s1.on {
  background: var(--v2-success-weak);
  color: var(--v2-success);
}
.act-btn.act-s2.on {
  background: var(--v2-warning-weak);
  color: var(--v2-warning);
}
.act-btn.act-wrong {
  background: var(--v2-danger-weak);
  border-color: transparent;
  color: var(--v2-danger);
}

.note-preview {
  border: 1px solid var(--v2-border-2);
  border-radius: var(--v2-radius-sm);
  background: var(--v2-bg-sunken);
  padding: var(--v2-space-3);
  min-height: 140px;
  max-height: 320px;
  overflow-y: auto;
}

/* 笔记保存状态徽标（已保存 / 未保存 / 保存中 / 保存失败） */
.note-status {
  display: inline-block;
  margin-left: var(--v2-space-2);
  padding: 1px 8px;
  border-radius: var(--v2-radius-full);
  font-size: var(--v2-fs-1);
  font-weight: 400;
  vertical-align: 1px;
}
.note-status-saved {
  color: var(--v2-text-3);
  background: var(--v2-bg-subtle);
}
.note-status-pending,
.note-status-saving {
  color: var(--v2-warning);
  background: var(--v2-warning-weak);
}
.note-status-failed {
  color: var(--v2-danger);
  background: var(--v2-danger-weak);
}
.note-error {
  color: var(--v2-danger);
  margin-bottom: var(--v2-space-2);
}

/* 难度 / 频度小标签 */
.diff-1 {
  background: var(--v2-success-weak);
  color: var(--v2-success);
  border-color: transparent;
  font-weight: 600;
}
.diff-2 {
  background: var(--v2-warning-weak);
  color: var(--v2-warning);
  border-color: transparent;
  font-weight: 600;
}
.diff-3 {
  background: var(--v2-danger-weak);
  color: var(--v2-danger);
  border-color: transparent;
  font-weight: 600;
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
</style>
