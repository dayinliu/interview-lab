<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus, Delete, Promotion, CircleClose, Close, ChatDotRound, Refresh } from '@element-plus/icons-vue'
import PageHeader from '@/components/PageHeader.vue'
import EmptyState from '@/components/EmptyState.vue'
import MarkdownView from '@/components/MarkdownView.vue'
import { aiModel, aiQuota, chatStream, deleteSession, listSessions, sessionMessages } from '@/api/ai'
import { questionDetail } from '@/api/bank'
import { ApiError } from '@/utils/http'
import { createSeqGuard } from '@/utils/queryState'
import type { SseHandle } from '@/utils/sse'
import type { AiMessageVO, AiModelVO, AiQuotaVO, AiSessionVO } from '@/api/types'

interface LocalMessage {
  key: string
  id?: number
  role: 'user' | 'assistant'
  content: string
  streaming?: boolean
  errorText?: string
}

const route = useRoute()
const router = useRouter()

const sessions = ref<AiSessionVO[]>([])
const sessionsLoading = ref(false)
const sessionsError = ref('')
const sessionPage = ref(1)
const sessionTotal = ref(0)
const SESSION_PAGE_SIZE = 20

const activeSessionId = ref<number | undefined>(undefined)
const messagesLoading = ref(false)
const messagesError = ref('')
const messages = ref<LocalMessage[]>([])
const input = ref('')
/** C01：按会话分离的输入草稿（仅内存，不写持久存储）；'new' 为未落库的新会话 */
const drafts = ref<Record<string, string>>({})
const contextQuestionId = ref<number | null>(null)
const contextTitle = ref('')
/** 会话消息与关联题上下文的请求序号守卫（C01：慢响应/切换会话时丢弃过期结果） */
const msgGuard = createSeqGuard()
const ctxGuard = createSeqGuard()

const quota = ref<AiQuotaVO | null>(null)
const modelInfo = ref<AiModelVO | null>(null)
const quotaBanner = ref('')
const serviceBanner = ref('')

const streaming = ref(false)
const activeHandle = shallowRef<SseHandle | null>(null)
let msgSeq = 0
let suppressQueryWatch = false

const chatBodyRef = ref<HTMLDivElement | null>(null)

const activeSessionTitle = computed(() => {
  if (activeSessionId.value === undefined) return '新会话（发送首条消息后自动创建）'
  return sessions.value.find((s) => s.id === activeSessionId.value)?.title || `会话 #${activeSessionId.value}`
})

const chatRemaining = computed(() => {
  if (!quota.value) return null
  return Math.max(0, quota.value.chat.limit - quota.value.chat.used)
})
const quotaPercent = computed(() => {
  if (!quota.value || !quota.value.chat.limit) return 0
  return Math.min(100, Math.round((quota.value.chat.used / quota.value.chat.limit) * 100))
})

function nextKey(): string {
  msgSeq += 1
  return `m-${Date.now()}-${msgSeq}`
}

function draftKeyFor(sid: number | undefined): string {
  return sid === undefined ? 'new' : `s-${sid}`
}

/** 切换/新建会话前，把当前输入保存到所属会话的草稿槽位 */
function saveDraft(): void {
  const key = draftKeyFor(activeSessionId.value)
  if (input.value) drafts.value[key] = input.value
  else delete drafts.value[key]
}

/** 恢复当前会话的草稿（标题、草稿与发送目标始终对应当前会话） */
function restoreDraft(): void {
  input.value = drafts.value[draftKeyFor(activeSessionId.value)] ?? ''
}

function formatTime(iso?: string): string {
  if (!iso) return ''
  return iso.replace('T', ' ').slice(5, 16)
}

function isErrCode(err: unknown, code: string): boolean {
  return err instanceof ApiError && String(err.code) === code
}

async function scrollBottom(force = false): Promise<void> {
  await nextTick()
  const el = chatBodyRef.value
  if (!el) return
  if (force || el.scrollHeight - el.scrollTop - el.clientHeight < 420) {
    el.scrollTop = el.scrollHeight
  }
}

async function refreshQuota(): Promise<void> {
  try {
    quota.value = await aiQuota()
    if (quota.value.chat.limit === 0) {
      quotaBanner.value = 'AI 助教每日配额当前已关闭，暂不可发起提问，请联系管理员调整配额。'
    } else if (chatRemaining.value === 0) {
      quotaBanner.value = `今日 AI 助教提问次数已用完（${quota.value.chat.used}/${quota.value.chat.limit}），明日 0 点自动重置。`
    } else {
      quotaBanner.value = ''
    }
  } catch {
    /* 配额查询失败不阻断对话，由发送时后端判定 */
  }
}

async function loadModel(): Promise<void> {
  try {
    modelInfo.value = await aiModel()
    if (!modelInfo.value.configured) {
      serviceBanner.value = 'AI 模型服务尚未配置完成，暂时无法发起新对话，请联系管理员。'
    }
  } catch {
    /* 忽略模型信息探测失败 */
  }
}

async function loadSessions(reset = true): Promise<void> {
  if (reset) sessionPage.value = 1
  sessionsLoading.value = true
  sessionsError.value = ''
  try {
    const res = await listSessions({ page: sessionPage.value, size: SESSION_PAGE_SIZE, type: 'CHAT' })
    sessions.value = reset ? res.list : [...sessions.value, ...res.list.filter((s) => !sessions.value.some((x) => x.id === s.id))]
    sessionTotal.value = res.total
  } catch (err) {
    sessionsError.value = err instanceof ApiError ? err.message : '历史会话加载失败'
  } finally {
    sessionsLoading.value = false
  }
}

async function loadMoreSessions(): Promise<void> {
  sessionPage.value += 1
  await loadSessions(false)
}

async function loadQuestionContext(qid: number): Promise<void> {
  const seq = ctxGuard.next()
  const sidAtStart = activeSessionId.value
  contextQuestionId.value = qid
  contextTitle.value = `题目 #${qid}`
  try {
    const d = await questionDetail(qid)
    // C01：会话已切换、上下文已被替换或清理时不应用过期标题
    if (!ctxGuard.isCurrent(seq) || activeSessionId.value !== sidAtStart || contextQuestionId.value !== qid) return
    contextTitle.value = d.title
  } catch {
    /* 题目不可见时仍保留 ID 提示 */
  }
}

function syncQueryQuestionId(qid: number | null): void {
  const currentQ = typeof route.query.questionId === 'string' ? Number(route.query.questionId) : null
  if (currentQ === qid) return
  suppressQueryWatch = true
  const query = { ...route.query }
  if (qid) query.questionId = String(qid)
  else delete query.questionId
  void router.replace({ path: '/ai', query }).finally(() => {
    suppressQueryWatch = false
  })
}

async function selectSession(s: AiSessionVO): Promise<void> {
  if (streaming.value) {
    ElMessage.warning('AI 正在回复中，请先停止生成或等待完成后再切换会话')
    return
  }
  // 重复点击当前会话且非失败态时不重复加载
  if (activeSessionId.value === s.id && !messagesError.value) return
  saveDraft() // 当前会话未发送内容先行保存，切回时可恢复
  const seq = msgGuard.next()
  const sid = s.id
  activeSessionId.value = sid
  serviceBanner.value = ''
  messages.value = [] // C01：进入新会话立即清除旧消息展示
  if (s.questionId) void loadQuestionContext(s.questionId)
  else {
    contextQuestionId.value = null
    contextTitle.value = ''
  }
  syncQueryQuestionId(contextQuestionId.value)
  restoreDraft()
  await loadMessages(sid, seq)
}

/** 加载指定会话消息（请求序号守卫；失败保留错误态可重试，不残留其他会话内容） */
async function loadMessages(sid: number, seq = msgGuard.next()): Promise<void> {
  messagesLoading.value = true
  messagesError.value = ''
  try {
    const list: AiMessageVO[] = await sessionMessages(sid, { silent: true })
    if (!msgGuard.isCurrent(seq) || activeSessionId.value !== sid) return // 已切换到其他会话或新建会话，舍弃过期结果
    messages.value = list.map((m) => ({
      key: `db-${m.id}`,
      id: m.id,
      role: m.role,
      content: m.content,
    }))
    void scrollBottom(true)
  } catch (err) {
    if (!msgGuard.isCurrent(seq) || activeSessionId.value !== sid) return
    if (isErrCode(err, 'A3101')) {
      // 会话已不存在：仅当仍停留在该会话时开启新会话草稿
      ElMessage.warning('该会话不存在或已被删除，已为你开启新会话')
      delete drafts.value[draftKeyFor(sid)]
      resetToNew(false)
      void loadSessions(true)
    } else {
      messagesError.value = '会话消息加载失败，请检查网络后重试；加载失败期间暂不能发送新消息。'
    }
  } finally {
    if (msgGuard.isCurrent(seq)) messagesLoading.value = false
  }
}

function retryLoadMessages(): void {
  const sid = activeSessionId.value
  if (sid === undefined) return
  void loadMessages(sid)
}

/** 回到未落库的新会话草稿（saveCurrent=false 时丢弃来源会话的草稿，如会话已删除） */
function resetToNew(saveCurrent = true): void {
  if (streaming.value) stopGenerate()
  if (saveCurrent) saveDraft()
  msgGuard.invalidate()
  ctxGuard.invalidate()
  messagesLoading.value = false
  activeSessionId.value = undefined
  messages.value = []
  messagesError.value = ''
  restoreDraft()
  serviceBanner.value = ''
}

function newSession(): void {
  resetToNew()
  syncQueryQuestionId(contextQuestionId.value)
  ElMessage.info('已开启新会话，未发送的输入会按会话保留')
}

function clearContext(): void {
  contextQuestionId.value = null
  contextTitle.value = ''
  syncQueryQuestionId(null)
}

async function removeSession(s: AiSessionVO, event: MouseEvent): Promise<void> {
  event.stopPropagation()
  if (streaming.value && activeSessionId.value === s.id) {
    ElMessage.warning('请先停止当前生成再删除会话')
    return
  }
  try {
    await ElMessageBox.confirm(`确定删除会话「${s.title}」吗？删除后不再出现在历史列表中。`, '删除会话', {
      confirmButtonText: '删除',
      cancelButtonText: '取消',
      type: 'warning',
    })
  } catch {
    return
  }
  try {
    await deleteSession(s.id)
    delete drafts.value[draftKeyFor(s.id)] // 会话删除后草稿一并清理
    if (activeSessionId.value === s.id) resetToNew(false)
    await loadSessions(true)
    ElMessage.success('会话已删除')
  } catch (err) {
    ElMessage.error(err instanceof ApiError ? err.message : '删除失败')
  }
}

/** C02：错误仅经消息气泡单一渠道展示，文案给可执行处理方式，不把内部错误码作为提示 */
function mapStreamError(err: unknown): string {
  if (isErrCode(err, 'A5101') || (err instanceof ApiError && err.status === 429)) {
    void refreshQuota()
    return '今日 AI 提问次数已用完，明日 0 点自动重置。你仍可以继续查看历史对话。'
  }
  if (isErrCode(err, 'A5201') || (err instanceof ApiError && err.status === 502)) {
    return 'AI 服务暂时不可用，请稍后重试；未产出有效回复时本次额度会自动退还。'
  }
  if (isErrCode(err, 'A2101') || (err instanceof ApiError && err.status === 403)) {
    return 'AI 功能当前未开放，请联系管理员开启 AI 服务后再试。'
  }
  if (isErrCode(err, 'A3101')) {
    activeSessionId.value = undefined
    return '当前会话已结束，已为你切换为全新会话，可直接重新提问。'
  }
  if (err instanceof ApiError) return err.message
  return '网络连接不稳定，回复中断。请检查网络后重新提问。'
}

async function sendMessage(): Promise<void> {
  const text = input.value.trim()
  if (!text || streaming.value) return
  // C01：会话消息加载期间禁止发送，保证发送目标与界面内容一致
  if (messagesLoading.value) {
    ElMessage.warning('会话消息加载中，请稍候再发送')
    return
  }
  if (text.length > 2000) {
    ElMessage.warning('单次提问不能超过 2000 字，请精简后重试')
    return
  }
  // C02：配额状态仅用页面横幅单一渠道提示，不重复弹错、不重复发送
  if (quota.value && quota.value.chat.limit === 0) {
    quotaBanner.value = 'AI 助教每日配额当前已关闭，暂不可发起提问，请联系管理员调整配额。'
    return
  }
  if (chatRemaining.value !== null && chatRemaining.value <= 0) {
    quotaBanner.value = '今日 AI 助教提问次数已用完，明日 0 点自动重置。你仍可以继续查看历史对话。'
    return
  }

  serviceBanner.value = ''
  const userMsg: LocalMessage = { key: nextKey(), role: 'user', content: text }
  messages.value.push(userMsg)
  input.value = ''
  const assistantMsg: LocalMessage = { key: nextKey(), role: 'assistant', content: '', streaming: true }
  messages.value.push(assistantMsg)
  void scrollBottom(true)

  streaming.value = true
  let gotDone = false
  let gotDelta = false
  let wasAborted = false

  try {
    const handle = chatStream(
      {
        sessionId: activeSessionId.value,
        questionId: contextQuestionId.value ?? undefined,
        content: text,
      },
      {
        onDelta: (chunk) => {
          gotDelta = true
          assistantMsg.content += chunk
          void scrollBottom()
        },
        onDone: (done) => {
          gotDone = true
          assistantMsg.streaming = false
          if (done.messageId) assistantMsg.id = done.messageId
          if (done.sessionId) activeSessionId.value = done.sessionId
          if (done.chatUsed !== undefined && quota.value) {
            quota.value = { ...quota.value, chat: { ...quota.value.chat, used: done.chatUsed } }
          } else {
            void refreshQuota()
          }
        },
        onAbort: () => {
          wasAborted = true
          assistantMsg.streaming = false
        },
      },
    )
    activeHandle.value = handle
    await handle.promise
  } catch (err) {
    assistantMsg.streaming = false
    const tip = mapStreamError(err)
    assistantMsg.errorText = tip
    if (!gotDelta && !gotDone && !assistantMsg.content.trim() && !wasAborted) {
      // 未开流即失败：回滚乐观用户气泡与空 AI 气泡，并把问题回填输入框
      messages.value = messages.value.filter((m) => m.key !== userMsg.key && m.key !== assistantMsg.key)
      if (!input.value) input.value = text
    } else if (!assistantMsg.content.trim()) {
      messages.value = messages.value.filter((m) => m.key !== assistantMsg.key)
    }
  } finally {
    streaming.value = false
    activeHandle.value = null
    assistantMsg.streaming = false
    if (wasAborted && !gotDone) {
      if (!assistantMsg.content.trim()) {
        messages.value = messages.value.filter((m) => m.key !== assistantMsg.key)
      }
      ElMessage.info('已停止生成（已生成部分会保存在会话中）')
    }
    if (activeSessionId.value !== undefined) {
      void refreshSessionMessagesQuietly(activeSessionId.value)
    }
    void loadSessions(true)
    void refreshQuota()
    void scrollBottom()
  }
}

async function refreshSessionMessagesQuietly(sid: number): Promise<void> {
  const seq = msgGuard.next()
  try {
    const list = await sessionMessages(sid)
    // C01：期间已切换会话 / 重新加载 / 正在生成时不覆盖当前展示
    if (!msgGuard.isCurrent(seq)) return
    if (activeSessionId.value !== sid || streaming.value || messagesLoading.value) return
    messages.value = list.map((m) => ({ key: `db-${m.id}`, id: m.id, role: m.role, content: m.content }))
  } catch {
    /* 保留本地渲染内容即可 */
  }
}

function stopGenerate(): void {
  activeHandle.value?.abort()
}

function onInputKeydown(e: KeyboardEvent): void {
  if (e.key === 'Enter' && !e.shiftKey && !e.isComposing) {
    e.preventDefault()
    void sendMessage()
  }
}

watch(
  () => route.query.questionId,
  (val) => {
    if (suppressQueryWatch) return
    const qid = typeof val === 'string' ? Number(val) : NaN
    if (Number.isFinite(qid) && qid > 0) {
      if (qid !== contextQuestionId.value) {
        resetToNew()
        void loadQuestionContext(qid)
      }
    } else if (contextQuestionId.value !== null) {
      contextQuestionId.value = null
      contextTitle.value = ''
    }
  },
)

onMounted(() => {
  restoreDraft()
  const qid = typeof route.query.questionId === 'string' ? Number(route.query.questionId) : NaN
  if (Number.isFinite(qid) && qid > 0) void loadQuestionContext(qid)
  void refreshQuota()
  void loadModel()
  void loadSessions(true)
})

onBeforeUnmount(() => {
  activeHandle.value?.abort()
})
</script>

<template>
  <div class="ai-chat-page">
    <PageHeader title="AI 助教" subtitle="支持题目上下文注入与 Markdown 流式解答，深度追问你的知识盲区">
      <template #actions>
        <span class="v2-tag" :class="modelInfo?.configured ? 'v2-tag-success' : 'v2-tag-warning'">
          {{ modelInfo?.model || '模型加载中' }} · {{ modelInfo?.configured === false ? '未就绪' : '服务在线' }}
        </span>
        <div class="quota-badge" :class="{ empty: chatRemaining === 0 }" title="今日 AI 助教剩余提问配额">
          <div class="quota-badge-top">
            <span>今日剩余配额</span>
            <strong class="mono">{{ chatRemaining !== null && quota ? `${chatRemaining} / ${quota.chat.limit}` : '--' }}</strong>
          </div>
          <div class="v2-progress" :class="chatRemaining === 0 ? '' : 'warning'"><i :style="{ width: `${100 - quotaPercent}%` }" /></div>
        </div>
      </template>
    </PageHeader>

    <div class="ai-layout">
      <!-- 左侧会话栏 -->
      <aside class="v2-card sessions-panel">
        <div class="sess-head">
          <el-button type="primary" :icon="Plus" style="width: 100%" :disabled="streaming" @click="newSession">新建会话</el-button>
          <div class="sess-meta row-between tiny muted">
            <span>历史会话（{{ sessionTotal }}）</span>
            <el-button link size="small" :icon="Refresh" :loading="sessionsLoading" @click="loadSessions(true)" />
          </div>
        </div>

        <div class="sess-list">
          <div v-if="sessionsLoading && !sessions.length" class="sess-skeleton">
            <div v-for="n in 5" :key="n" class="v2-skeleton sk-sess" />
          </div>
          <EmptyState v-else-if="sessionsError" glyph="!" :description="sessionsError">
            <template #action>
              <el-button size="small" @click="loadSessions(true)">重试</el-button>
            </template>
          </EmptyState>
          <EmptyState v-else-if="!sessions.length && activeSessionId === undefined" description="还没有历史会话，开始你的第一次提问吧" glyph="✎" />
          <div
            v-for="s in sessions"
            :key="s.id"
            class="sess-item"
            :class="{ active: s.id === activeSessionId }"
            role="button"
            tabindex="0"
            @click="selectSession(s)"
            @keydown.enter="selectSession(s)"
          >
            <div class="sess-item-top">
              <el-icon class="sess-icon"><ChatDotRound /></el-icon>
              <p class="sess-title truncate">{{ s.title }}</p>
              <el-button
                class="sess-del"
                link
                size="small"
                type="danger"
                :icon="Delete"
                aria-label="删除会话"
                @click="removeSession(s, $event)"
              />
            </div>
            <div class="sess-item-sub tiny muted">
              <span>{{ formatTime(s.updatedAt) }}</span>
              <span v-if="s.questionId">关联题目 #{{ s.questionId }}</span>
            </div>
          </div>

          <div v-if="sessions.length < sessionTotal" class="load-more-wrap">
            <el-button size="small" text :loading="sessionsLoading" @click="loadMoreSessions">加载更多会话</el-button>
          </div>
        </div>
      </aside>

      <!-- 右侧对话区 -->
      <section class="v2-card chat-panel">
        <header class="chat-hd">
          <div class="chat-hd-info">
            <h3 class="truncate">{{ activeSessionTitle }}</h3>
            <span class="tiny muted">每次有效提问消耗 1 次配额 · Enter 发送，Shift+Enter 换行</span>
          </div>
          <div v-if="contextQuestionId" class="context-chip">
            <span class="context-text truncate">关联题目：{{ contextTitle }}</span>
            <router-link :to="`/question/${contextQuestionId}`" target="_blank" class="context-link">查看</router-link>
            <el-button link size="small" :icon="Close" aria-label="移除题目上下文" @click="clearContext" />
          </div>
        </header>

        <div v-if="quotaBanner || serviceBanner" class="banner-stack">
          <div v-if="quotaBanner" class="inline-banner warning-banner">
            <span>{{ quotaBanner }}</span>
          </div>
          <div v-if="serviceBanner" class="inline-banner danger-banner">
            <span>{{ serviceBanner }}</span>
          </div>
        </div>

        <div ref="chatBodyRef" class="chat-body">
          <!-- C01：加载失败保留错误态与重试入口，不残留其他会话内容 -->
          <div v-if="messagesError" class="chat-load-error">
            <p class="small">{{ messagesError }}</p>
            <el-button size="small" type="primary" plain @click="retryLoadMessages">重试</el-button>
          </div>
          <div v-else-if="messagesLoading" class="chat-skeleton">
            <div class="v2-skeleton sk-bubble right" />
            <div class="v2-skeleton sk-bubble" />
            <div class="v2-skeleton sk-bubble right" />
          </div>

          <div v-else-if="!messages.length" class="chat-welcome">
            <EmptyState glyph="AI" description="你好，我是你的专属面试助教。可以直接提问技术问题，也可以围绕某道题目进行深度追问。">
              <template #action>
                <div class="suggest-grid">
                  <button
                    v-for="tip in ['HashMap 为什么线程不安全？如何在面试中答出彩？', '帮我用「结论先行」结构讲清楚 MySQL 索引失效场景', 'Vue3 响应式原理和 Vue2 相比有哪些核心升级？']"
                    :key="tip"
                    type="button"
                    class="suggest-btn"
                    @click="input = tip"
                  >{{ tip }}</button>
                </div>
              </template>
            </EmptyState>
          </div>

          <template v-else>
            <div v-for="m in messages" :key="m.key" class="msg-row" :class="m.role">
              <div class="bubble" :class="m.role">
                <div class="bubble-role tiny">
                  {{ m.role === 'user' ? '我' : 'AI 助教' }}
                </div>
                <template v-if="m.role === 'user'">
                  <p class="user-text">{{ m.content }}</p>
                </template>
                <template v-else>
                  <MarkdownView v-if="m.content" :content="m.content" />
                  <p v-else-if="m.streaming" class="thinking-hint small">AI 正在思考并生成回答…</p>
                  <span v-if="m.streaming && m.content" class="stream-cursor" aria-hidden="true">▍</span>
                  <p v-if="m.errorText" class="msg-error small">{{ m.errorText }}</p>
                </template>
              </div>
            </div>
          </template>
        </div>

        <footer class="chat-input-area">
          <div class="input-wrap">
            <el-input
              v-model="input"
              type="textarea"
              :autosize="{ minRows: 2, maxRows: 6 }"
              maxlength="2000"
              show-word-limit
              resize="none"
              placeholder="输入你的面试问题或追问…（Enter 发送，Shift+Enter 换行）"
              @keydown="onInputKeydown"
            />
            <div class="send-col">
              <el-button v-if="streaming" type="danger" plain :icon="CircleClose" @click="stopGenerate">停止生成</el-button>
              <el-button v-else type="primary" :icon="Promotion" :disabled="!input.trim() || chatRemaining === 0 || messagesLoading" @click="sendMessage">发送</el-button>
            </div>
          </div>
        </footer>
      </section>
    </div>
  </div>
</template>

<style scoped>
.quota-badge {
  min-width: 168px;
  padding: 6px 12px;
  border: 1px solid var(--v2-border-2);
  border-radius: var(--v2-radius-md);
  background: var(--v2-bg-card);
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.quota-badge-top { display: flex; align-items: center; justify-content: space-between; gap: 12px; font-size: var(--v2-fs-1); color: var(--v2-text-2); }
.quota-badge-top strong { color: var(--v2-brand); font-size: var(--v2-fs-2); }
.quota-badge.empty { border-color: var(--v2-danger); }
.quota-badge.empty .quota-badge-top strong { color: var(--v2-danger); }

.ai-layout {
  display: grid;
  grid-template-columns: 280px minmax(0, 1fr);
  gap: var(--v2-space-5);
  height: calc(100vh - 205px);
  min-height: 520px;
}
.sessions-panel { display: flex; flex-direction: column; overflow: hidden; }
.sess-head { padding: var(--v2-space-3); border-bottom: 1px solid var(--v2-border-2); display: flex; flex-direction: column; gap: var(--v2-space-2); }
.sess-meta { padding: 0 4px; }
.sess-list { flex: 1; overflow-y: auto; padding: var(--v2-space-2); display: flex; flex-direction: column; gap: 4px; }
.sess-skeleton { display: flex; flex-direction: column; gap: 8px; padding: 4px; }
.sk-sess { height: 56px; }

.sess-item {
  padding: var(--v2-space-3);
  border-radius: var(--v2-radius-sm);
  border: 1px solid transparent;
  cursor: pointer;
  transition: background 0.12s ease;
}
.sess-item:hover { background: var(--v2-bg-subtle); }
.sess-item.active { background: var(--v2-brand-weak); border-color: var(--v2-brand); }
.sess-item-top { display: flex; align-items: center; gap: 6px; }
.sess-icon { color: var(--v2-text-3); flex-shrink: 0; }
.sess-item.active .sess-icon { color: var(--v2-brand); }
.sess-title { flex: 1; margin: 0; font-size: var(--v2-fs-3); font-weight: 500; color: var(--v2-text-1); }
.sess-del { opacity: 0; }
.sess-item:hover .sess-del, .sess-item.active .sess-del { opacity: 1; }
.sess-item-sub { display: flex; justify-content: space-between; margin-top: 4px; padding-left: 20px; }
.load-more-wrap { display: flex; justify-content: center; padding: 6px; }

.chat-panel { display: flex; flex-direction: column; overflow: hidden; min-width: 0; }
.chat-hd {
  padding: var(--v2-space-3) var(--v2-space-5);
  border-bottom: 1px solid var(--v2-border-2);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--v2-space-3);
  flex-wrap: wrap;
}
.chat-hd-info h3 { font-size: var(--v2-fs-4); margin: 0 0 2px; max-width: 460px; }
.context-chip {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 3px 6px 3px 10px;
  border-radius: var(--v2-radius-full);
  background: var(--v2-brand-weak);
  color: var(--v2-brand);
  font-size: var(--v2-fs-1);
  max-width: 360px;
}
.context-text { max-width: 190px; }
.context-link { color: var(--v2-brand); text-decoration: underline; }

.banner-stack { padding: var(--v2-space-3) var(--v2-space-5) 0; display: flex; flex-direction: column; gap: 6px; }
.inline-banner { padding: var(--v2-space-2) var(--v2-space-4); border-radius: var(--v2-radius-sm); font-size: var(--v2-fs-2); }
.warning-banner { background: var(--v2-warning-weak); color: var(--v2-text-1); border: 1px solid var(--v2-warning); }
.danger-banner { background: var(--v2-danger-weak); color: var(--v2-danger); border: 1px solid var(--v2-danger); }

.chat-body { flex: 1; overflow-y: auto; padding: var(--v2-space-5); display: flex; flex-direction: column; gap: var(--v2-space-4); }
.chat-skeleton { display: flex; flex-direction: column; gap: var(--v2-space-4); }
.sk-bubble { width: 55%; height: 90px; }
.sk-bubble.right { align-self: flex-end; }

.chat-welcome { margin: auto 0; }
/* C01：会话消息加载失败态（可重试，不残留其他会话内容） */
.chat-load-error {
  margin: auto 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: var(--v2-space-3);
  text-align: center;
  color: var(--v2-text-2);
}
.chat-load-error p {
  margin: 0;
  max-width: 420px;
}
.suggest-grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: var(--v2-space-3); max-width: 900px; margin-top: var(--v2-space-3); }
.suggest-btn {
  text-align: left;
  padding: var(--v2-space-3) var(--v2-space-4);
  border: 1px solid var(--v2-border-2);
  border-radius: var(--v2-radius-md);
  background: var(--v2-bg-card);
  color: var(--v2-text-2);
  font-size: var(--v2-fs-2);
  line-height: 1.5;
  cursor: pointer;
}
.suggest-btn:hover { border-color: var(--v2-brand); color: var(--v2-brand); background: var(--v2-brand-weak); }

.msg-row { display: flex; }
.msg-row.user { justify-content: flex-end; }
.msg-row.assistant { justify-content: flex-start; }
.bubble {
  max-width: 84%;
  padding: var(--v2-space-3) var(--v2-space-4);
  border-radius: var(--v2-radius-md);
  font-size: var(--v2-fs-3);
  line-height: var(--v2-lh-base);
}
.bubble.user { background: var(--v2-brand); color: var(--v2-on-brand); border-bottom-right-radius: 2px; }
.bubble.user .bubble-role { color: var(--v2-on-brand); opacity: 0.75; }
.bubble.assistant { background: var(--v2-bg-sunken); border: 1px solid var(--v2-border-2); border-bottom-left-radius: 2px; min-width: 120px; }
.bubble.assistant .bubble-role { color: var(--v2-brand); font-weight: 600; margin-bottom: 4px; }
.bubble-role { font-size: 11px; margin-bottom: 4px; }
.user-text { margin: 0; white-space: pre-wrap; word-break: break-word; }
.thinking-hint { margin: 0; color: var(--v2-text-3); }
.stream-cursor { display: inline-block; color: var(--v2-brand); animation: blink 1s steps(1) infinite; font-weight: 700; }
@keyframes blink { 50% { opacity: 0; } }
.msg-error { margin: var(--v2-space-2) 0 0; color: var(--v2-danger); }

.chat-input-area { border-top: 1px solid var(--v2-border-2); padding: var(--v2-space-4); background: var(--v2-bg-card); }
.input-wrap { display: flex; align-items: flex-end; gap: var(--v2-space-3); }
.send-col { flex-shrink: 0; padding-bottom: 2px; }

@media (min-width: 1920px) {
  .ai-layout { grid-template-columns: 320px minmax(0, 1fr); }
}
@media (max-width: 1365px) {
  .suggest-grid { grid-template-columns: 1fr; }
}
@media (max-width: 900px) {
  .ai-layout { grid-template-columns: minmax(0, 1fr); height: auto; }
  .sessions-panel { max-height: 240px; }
  .chat-body { height: 52vh; min-height: 360px; }
  .bubble { max-width: 94%; }
}
</style>
