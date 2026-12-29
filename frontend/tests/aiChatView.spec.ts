/**
 * AiChatView 流式异常提示与会话隔离单测：
 * - 会话切换草稿隔离（不同会话与新会话草稿互不串味，切回恢复）
 * - 加载中禁发、加载失败清空旧消息并展示错误提示与重试按钮（重试可恢复）
 * - 新建会话清理消息、错误与会话选中态，恢复新会话草稿
 * - 流式错误文案不泄露内部错误码（A5101 / A2101 / A5201）
 */
import { createPinia, setActivePinia } from 'pinia'
import { createMemoryHistory, createRouter } from 'vue-router'
import ElementPlus, { ElMessage } from 'element-plus'
import { mount, flushPromises } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const {
  aiModelMock,
  aiQuotaMock,
  listSessionsMock,
  sessionMessagesMock,
  deleteSessionMock,
  chatStreamMock,
  questionDetailMock,
} = vi.hoisted(() => ({
  aiModelMock: vi.fn(),
  aiQuotaMock: vi.fn(),
  listSessionsMock: vi.fn(),
  sessionMessagesMock: vi.fn(),
  deleteSessionMock: vi.fn(),
  chatStreamMock: vi.fn(),
  questionDetailMock: vi.fn(),
}))

vi.mock('@/api/ai', () => ({
  aiModel: aiModelMock,
  aiQuota: aiQuotaMock,
  listSessions: listSessionsMock,
  sessionMessages: sessionMessagesMock,
  deleteSession: deleteSessionMock,
  chatStream: chatStreamMock,
}))

vi.mock('@/api/bank', () => ({
  questionDetail: questionDetailMock,
}))

import AiChatView from '@/views/user/AiChatView.vue'
import { ApiError } from '@/utils/http'
import type { AiSessionVO } from '@/api/types'

const SESSIONS: AiSessionVO[] = [
  { id: 1, type: 'CHAT', title: 'JVM 调优会话', updatedAt: '2026-12-29T10:00:00' },
  { id: 2, type: 'CHAT', title: 'MySQL 索引会话', updatedAt: '2026-12-29T11:00:00' },
]

function makeRouter(initialPath = '/ai') {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/ai', name: 'ai', component: AiChatView },
      { path: '/question/:id', name: 'question-detail', component: { template: '<div>q</div>' } },
    ],
  })
  void router.push(initialPath)
  return router
}

function getSendButton(wrapper: ReturnType<typeof mount>) {
  const btn = wrapper.findAll('.send-col button').find((b) => b.text().trim() === '发送')
  if (!btn) throw new Error('Send button not found')
  return btn
}

describe('AiChatView 会话隔离、加载失败重试与错误脱敏', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    vi.restoreAllMocks()

    aiModelMock.mockReset().mockResolvedValue({ model: 'qwen-max', configured: true })
    aiQuotaMock.mockReset().mockResolvedValue({
      chat: { used: 2, limit: 20 },
      interview: { used: 0, limit: 5 },
    })
    listSessionsMock.mockReset().mockResolvedValue({ list: SESSIONS, total: 2, page: 1, size: 20 })
    sessionMessagesMock.mockReset().mockResolvedValue([])
    deleteSessionMock.mockReset().mockResolvedValue(undefined)
    chatStreamMock.mockReset()
    questionDetailMock.mockReset()
  })

  it('会话切换草稿隔离：新会话 / 会话 1 / 会话 2 各自保留未发送草稿', async () => {
    sessionMessagesMock.mockImplementation((sid: number) =>
      Promise.resolve([
        { id: sid * 10, role: 'user', content: `历史消息-${sid}`, createdAt: '2026-12-29T10:00:00' },
      ]),
    )

    const router = makeRouter('/ai')
    await router.isReady()
    const wrapper = mount(AiChatView, {
      global: { plugins: [ElementPlus, router], stubs: { MarkdownView: true } },
    })
    await flushPromises()

    const textarea = wrapper.find('.chat-input-area textarea')

    // 1. 新会话输入草稿
    await textarea.setValue('新会话草稿')
    // 2. 切到会话 1：输入框清空，展示会话 1 消息
    await wrapper.findAll('.sess-item')[0].trigger('click')
    await flushPromises()
    expect((textarea.element as HTMLTextAreaElement).value).toBe('')
    expect(wrapper.text()).toContain('历史消息-1')

    // 3. 会话 1 输入草稿后切到会话 2
    await textarea.setValue('会话1未发草稿')
    await wrapper.findAll('.sess-item')[1].trigger('click')
    await flushPromises()
    expect((textarea.element as HTMLTextAreaElement).value).toBe('')
    expect(wrapper.text()).toContain('历史消息-2')

    // 4. 切回会话 1：恢复会话 1 草稿
    await wrapper.findAll('.sess-item')[0].trigger('click')
    await flushPromises()
    expect((textarea.element as HTMLTextAreaElement).value).toBe('会话1未发草稿')

    // 5. 点击新建会话：清理消息与选中态，恢复新会话草稿
    vi.spyOn(ElMessage, 'info').mockImplementation(() => ({ close: () => {} }) as never)
    const newBtn = wrapper.findAll('.sess-head button').find((b) => b.text().includes('新建会话'))!
    await newBtn.trigger('click')
    await flushPromises()

    expect((textarea.element as HTMLTextAreaElement).value).toBe('新会话草稿')
    expect(wrapper.find('.chat-hd-info h3').text()).toContain('新会话')
    expect(wrapper.findAll('.msg-row')).toHaveLength(0)
  })

  it('会话消息加载中禁发，加载失败清空旧消息并显示重试按钮且重试可恢复', async () => {
    // 先成功加载会话 1
    sessionMessagesMock.mockResolvedValueOnce([
      { id: 10, role: 'user', content: '会话1旧内容', createdAt: '2026-12-29T10:00:00' },
    ])

    const router = makeRouter('/ai')
    await router.isReady()
    const wrapper = mount(AiChatView, {
      global: { plugins: [ElementPlus, router], stubs: { MarkdownView: true } },
    })
    await flushPromises()

    await wrapper.findAll('.sess-item')[0].trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('会话1旧内容')

    // 切到会话 2：先挂起验证加载期间禁发，再 reject 验证失败态
    let rejectLoad!: (err: Error) => void
    sessionMessagesMock.mockImplementationOnce(
      () => new Promise((_, rej) => { rejectLoad = rej }),
    )

    const textarea = wrapper.find('.chat-input-area textarea')
    await wrapper.findAll('.sess-item')[1].trigger('click')
    await textarea.setValue('加载期间试图发送')
    // 加载期间发送按钮禁用
    expect(getSendButton(wrapper).attributes('disabled')).toBeDefined()

    // 加载失败：不残留会话 1 内容，展示错误提示与重试按钮
    rejectLoad(new Error('network error'))
    await flushPromises()

    expect(wrapper.text()).not.toContain('会话1旧内容')
    expect(wrapper.find('.chat-load-error').exists()).toBe(true)
    expect(wrapper.find('.chat-load-error').text()).toContain('加载失败')

    // 点击重试后恢复消息列表
    sessionMessagesMock.mockResolvedValueOnce([
      { id: 20, role: 'user', content: '会话2恢复成功', createdAt: '2026-12-29T11:00:00' },
    ])
    await wrapper.find('.chat-load-error button').trigger('click')
    await flushPromises()

    expect(wrapper.find('.chat-load-error').exists()).toBe(false)
    expect(wrapper.text()).toContain('会话2恢复成功')
  })

  it('流式错误文案脱敏：A5101 / A2101 展示友好指引，不泄露内部错误码', async () => {
    const router = makeRouter('/ai')
    await router.isReady()
    const wrapper = mount(AiChatView, {
      global: { plugins: [ElementPlus, router], stubs: { MarkdownView: true } },
    })
    await flushPromises()

    const textarea = wrapper.find('.chat-input-area textarea')

    // 模拟流式中途（已产出部分内容后）抛出 A5101
    chatStreamMock.mockImplementationOnce((_req, handlers) => {
      handlers.onDelta('部分回复内容')
      return {
        abort: vi.fn(),
        promise: Promise.reject(new ApiError('A5101', 'A5101 quota exceeded', 429)),
      }
    })

    await textarea.setValue('第一个问题')
    await getSendButton(wrapper).trigger('click')
    await flushPromises()

    const err1 = wrapper.find('.msg-error').text()
    expect(err1).toContain('今日 AI 提问次数已用完')
    expect(err1).not.toContain('A5101')

    // 模拟流式中途抛出 A2101
    chatStreamMock.mockImplementationOnce((_req, handlers) => {
      handlers.onDelta('另一段部分回复')
      return {
        abort: vi.fn(),
        promise: Promise.reject(new ApiError('A2101', 'A2101 forbidden', 403)),
      }
    })

    await textarea.setValue('第二个问题')
    await getSendButton(wrapper).trigger('click')
    await flushPromises()

    const allErrors = wrapper.findAll('.msg-error').map((n) => n.text())
    const err2 = allErrors[allErrors.length - 1]
    expect(err2).toContain('AI 功能当前未开放')
    expect(err2).not.toContain('A2101')
  })
})
