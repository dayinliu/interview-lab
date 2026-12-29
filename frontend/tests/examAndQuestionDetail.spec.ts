/**
 * ExamRunView & QuestionDetailView 业务单测：
 * - ExamRunView：答题卡状态（done/pending/failed/rated/cur）、暂存失败阻断交卷并支持重试或继续作答、正常交卷跳转报告
 * - QuestionDetailView：笔记加载失败（非 L3101）禁止写入且展示重试、L3101 允许空白新稿并保存、学习状态/收藏/错题本联动
 */
import { createPinia, setActivePinia } from 'pinia'
import { createMemoryHistory, createRouter } from 'vue-router'
import ElementPlus, { ElMessage, ElMessageBox } from 'element-plus'
import { mount, flushPromises } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const {
  attemptDetailMock,
  saveAnswerMock,
  rateAnswerMock,
  submitAttemptMock,
  abandonAttemptMock,
  questionDetailMock,
  questionLearnStateMock,
  markReadMock,
  myNoteMock,
  saveNoteMock,
  deleteNoteMock,
  addFavoriteMock,
  removeFavoriteMock,
  addWrongMock,
  updateLearnStatusMock,
} = vi.hoisted(() => ({
  attemptDetailMock: vi.fn(),
  saveAnswerMock: vi.fn(),
  rateAnswerMock: vi.fn(),
  submitAttemptMock: vi.fn(),
  abandonAttemptMock: vi.fn(),
  questionDetailMock: vi.fn(),
  questionLearnStateMock: vi.fn(),
  markReadMock: vi.fn(),
  myNoteMock: vi.fn(),
  saveNoteMock: vi.fn(),
  deleteNoteMock: vi.fn(),
  addFavoriteMock: vi.fn(),
  removeFavoriteMock: vi.fn(),
  addWrongMock: vi.fn(),
  updateLearnStatusMock: vi.fn(),
}))

vi.mock('@/api/exam', () => ({
  attemptDetail: attemptDetailMock,
  saveAnswer: saveAnswerMock,
  rateAnswer: rateAnswerMock,
  submitAttempt: submitAttemptMock,
  abandonAttempt: abandonAttemptMock,
}))

vi.mock('@/api/bank', () => ({
  questionDetail: questionDetailMock,
}))

vi.mock('@/api/learning', () => ({
  questionLearnState: questionLearnStateMock,
  markRead: markReadMock,
  myNote: myNoteMock,
  saveNote: saveNoteMock,
  deleteNote: deleteNoteMock,
  addFavorite: addFavoriteMock,
  removeFavorite: removeFavoriteMock,
  addWrong: addWrongMock,
  updateLearnStatus: updateLearnStatusMock,
}))

import ExamRunView from '@/views/user/ExamRunView.vue'
import QuestionDetailView from '@/views/user/QuestionDetailView.vue'
import { ApiError } from '@/utils/http'
import { resetUnsavedGuard } from '@/utils/unsavedGuard'

function makeExamRouter(attemptId = 10) {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/exam', name: 'exam', component: { template: '<div>exam-list</div>' } },
      { path: '/exam/:attemptId', name: 'exam-run', component: ExamRunView },
      { path: '/exam/:attemptId/report', name: 'exam-report', component: { template: '<div>report</div>' } },
      { path: '/question/:id', name: 'question-detail', component: { template: '<div>q</div>' } },
    ],
  })
  void router.push(`/exam/${attemptId}`)
  return router
}

function makeQuestionRouter(qid = 201) {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/question/:id', name: 'question-detail', component: QuestionDetailView },
      { path: '/drill', name: 'drill', component: { template: '<div>drill</div>' } },
      { path: '/wrong', name: 'wrong', component: { template: '<div>wrong</div>' } },
      { path: '/ai', name: 'ai', component: { template: '<div>ai</div>' } },
    ],
  })
  void router.push(`/question/${qid}`)
  return router
}

describe('ExamRunView 答题卡状态与暂存失败阻断交卷', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    resetUnsavedGuard()
    vi.restoreAllMocks()

    attemptDetailMock.mockReset().mockResolvedValue({
      attempt: {
        id: 10,
        status: 'ONGOING',
        durationMin: 60,
        startAt: new Date(Date.now() - 60_000).toISOString(),
      },
      questions: [
        { questionId: 101, title: '题目一：HashMap', difficulty: 2, content: '已有草稿', selfRating: undefined },
        { questionId: 102, title: '题目二：JVM GC', difficulty: 3, content: '', selfRating: 2 },
      ],
    })
    questionDetailMock.mockReset().mockResolvedValue({
      id: 101,
      title: '题目一：HashMap',
      difficulty: 2,
      frequency: 3,
      tags: [],
      enterpriseTags: [],
      positionCode: 'java',
      categorySlug: 'java-basics',
      knowledgeSlug: 'collections',
      viewCount: 10,
      stem: '请说明 HashMap 原理',
      quickAnswer: '数组 + 链表 + 红黑树',
      deepAnalysis: '深度解析内容',
      followUps: [],
      related: [],
      categoryId: 1,
    })
    saveAnswerMock.mockReset()
    submitAttemptMock.mockReset().mockResolvedValue({ attemptId: 10, score: 80, ratedCount: 1, unratedCount: 1 })
    rateAnswerMock.mockReset()
    abandonAttemptMock.mockReset()
  })

  afterEach(() => {
    vi.useRealTimers()
  })

  it('答题卡展示已保存(done)/当前题(cur)/已自评(rated)/待保存(pending)/保存失败(failed)', async () => {
    vi.spyOn(ElMessage, 'error').mockImplementation(() => ({ close: () => {} }) as never)
    saveAnswerMock.mockRejectedValueOnce(new ApiError('G0500', '保存超时', 500))

    const router = makeExamRouter(10)
    await router.isReady()
    const wrapper = mount(ExamRunView, {
      global: { plugins: [ElementPlus, router], stubs: { MarkdownView: true } },
    })
    await flushPromises()

    const cells = wrapper.findAll('.q-cell')
    expect(cells).toHaveLength(2)
    // 第 1 题已有草稿且为当前题：done + cur
    expect(cells[0].classes()).toContain('done')
    expect(cells[0].classes()).toContain('cur')
    // 第 2 题已自评：rated
    expect(cells[1].classes()).toContain('rated')

    // 输入新答案进入 pending
    const textarea = wrapper.find('textarea')
    await textarea.setValue('更新后的答案')
    expect(wrapper.findAll('.q-cell')[0].classes()).toContain('pending')

    // blur 触发立即暂存并失败 → failed，顶栏显示第 1 题暂存失败
    await textarea.trigger('blur')
    await flushPromises()
    expect(saveAnswerMock).toHaveBeenCalledWith(10, 101, '更新后的答案', { silent: true })
    expect(wrapper.findAll('.q-cell')[0].classes()).toContain('failed')
    expect(wrapper.find('.save-indicator').text()).toContain('第 1 题暂存失败')

    wrapper.unmount()
  })

  it('暂存失败阻断手动交卷：选择继续作答保留输入；重试保存成功后才交卷跳转报告', async () => {
    vi.spyOn(ElMessage, 'error').mockImplementation(() => ({ close: () => {} }) as never)
    vi.spyOn(ElMessage, 'success').mockImplementation(() => ({ close: () => {} }) as never)

    // 首次暂存失败
    saveAnswerMock.mockRejectedValueOnce(new ApiError('G0500', '网络错误', 500))

    const router = makeExamRouter(10)
    await router.isReady()
    const replaceSpy = vi.spyOn(router, 'replace')
    const wrapper = mount(ExamRunView, {
      global: { plugins: [ElementPlus, router], stubs: { MarkdownView: true } },
    })
    await flushPromises()

    const textarea = wrapper.find('textarea')
    await textarea.setValue('待重试的答案')
    await textarea.trigger('blur')
    await flushPromises()
    expect(wrapper.findAll('.q-cell')[0].classes()).toContain('failed')

    // 场景 A：点击交卷 → 确认交卷 → 弹出「暂存未完成」 → 用户选「继续作答」(reject) → 不调用 submitAttempt
    const confirmSpy = vi
      .spyOn(ElMessageBox, 'confirm')
      .mockResolvedValueOnce('confirm' as never) // 交卷确认
      .mockRejectedValueOnce('cancel') // 暂存未完成 → 继续作答

    const submitBtn = wrapper.findAll('.run-header button').find((b) => b.text().trim() === '交卷')!
    await submitBtn.trigger('click')
    await flushPromises()

    expect(submitAttemptMock).not.toHaveBeenCalled()
    expect((wrapper.find('textarea').element as HTMLTextAreaElement).value).toBe('待重试的答案')

    // 场景 B：再次点击交卷 → 确认交卷 → 「暂存未完成」点「重试保存并交卷」 → 补存成功 → 交卷跳转报告
    saveAnswerMock.mockResolvedValueOnce({ savedAt: '2026-12-29T12:00:00' })
    confirmSpy
      .mockResolvedValueOnce('confirm' as never) // 交卷确认
      .mockResolvedValueOnce('confirm' as never) // 重试保存并交卷

    await submitBtn.trigger('click')
    await flushPromises()

    expect(saveAnswerMock).toHaveBeenCalledTimes(2)
    expect(submitAttemptMock).toHaveBeenCalledWith(10)
    expect(replaceSpy).toHaveBeenCalledWith({ name: 'exam-report', params: { attemptId: 10 } })

    wrapper.unmount()
  })
})

describe('QuestionDetailView 笔记加载失败禁写与 L3101 允许空白新稿', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    resetUnsavedGuard()
    vi.restoreAllMocks()

    questionDetailMock.mockReset().mockResolvedValue({
      id: 201,
      title: 'ReentrantLock 公平锁与非公平锁',
      difficulty: 2,
      frequency: 3,
      tags: ['并发'],
      enterpriseTags: ['字节'],
      positionCode: 'java',
      categorySlug: 'concurrency',
      knowledgeSlug: 'lock',
      viewCount: 50,
      stem: '简述 ReentrantLock 公平锁与非公平锁的区别',
      quickAnswer: '非公平锁默认直接尝试 CAS 抢锁，吞吐量更高',
      deepAnalysis: '基于 AQS 队列实现',
      followUps: [],
      related: [],
      categoryId: 2,
    })
    questionLearnStateMock.mockReset().mockResolvedValue({
      status: 0,
      readCount: 2,
      favorited: false,
      inWrongBook: false,
      hasNote: false,
    })
    markReadMock.mockReset().mockResolvedValue({ readCount: 3 })
    myNoteMock.mockReset()
    saveNoteMock.mockReset()
    addWrongMock.mockReset().mockResolvedValue(undefined)
  })

  it('笔记加载非 L3101 失败（如 500）：显示错误与重试按钮，不渲染可写编辑器与保存按钮', async () => {
    myNoteMock.mockRejectedValueOnce(new ApiError('G0500', '数据库异常', 500))

    const router = makeQuestionRouter(201)
    await router.isReady()
    const wrapper = mount(QuestionDetailView, {
      global: { plugins: [ElementPlus, router], stubs: { MarkdownView: true } },
    })
    await flushPromises()

    // 展开我的笔记
    const openBtn = wrapper.findAll('.side-block button').find((b) => b.text().includes('展开'))!
    await openBtn.trigger('click')
    await flushPromises()

    expect(wrapper.find('.note-error').text()).toBe('笔记暂时无法加载')
    expect(wrapper.find('textarea').exists()).toBe(false)
    expect(wrapper.findAll('button').some((b) => b.text().includes('保存笔记'))).toBe(false)

    // 点击重试且服务端返回 L3101 → 解锁空白编辑器
    myNoteMock.mockRejectedValueOnce(new ApiError('L3101', '暂无笔记', 404))
    const retryBtn = wrapper.findAll('.side-block button').find((b) => b.text().trim() === '重试')!
    await retryBtn.trigger('click')
    await flushPromises()

    expect(wrapper.find('.note-error').exists()).toBe(false)
    expect(wrapper.find('textarea').exists()).toBe(true)
    expect((wrapper.find('textarea').element as HTMLTextAreaElement).value).toBe('')

    wrapper.unmount()
  })

  it('404 + L3101 允许空白新稿：编辑后状态变为未保存，保存成功后变为已保存并调用 saveNote', async () => {
    myNoteMock.mockRejectedValueOnce(new ApiError('L3101', '暂无笔记', 404))
    saveNoteMock.mockResolvedValueOnce(undefined)
    vi.spyOn(ElMessage, 'success').mockImplementation(() => ({ close: () => {} }) as never)

    const router = makeQuestionRouter(201)
    await router.isReady()
    const wrapper = mount(QuestionDetailView, {
      global: { plugins: [ElementPlus, router], stubs: { MarkdownView: true } },
    })
    await flushPromises()

    const openBtn = wrapper.findAll('.side-block button').find((b) => b.text().includes('展开'))!
    await openBtn.trigger('click')
    await flushPromises()

    expect(wrapper.find('.note-status').text()).toBe('已保存')

    const textarea = wrapper.find('textarea')
    await textarea.setValue('AQS 核心是 state + CLH 队列')
    expect(wrapper.find('.note-status').text()).toBe('未保存')

    const saveBtn = wrapper.findAll('button').find((b) => b.text().includes('保存笔记'))!
    await saveBtn.trigger('click')
    await flushPromises()

    expect(saveNoteMock).toHaveBeenCalledWith(201, 'AQS 核心是 state + CLH 队列', { silent: true })
    expect(wrapper.find('.note-status').text()).toBe('已保存')

    // 加入错题本同步学习状态为待复习
    const wrongBtn = wrapper.findAll('.act-btn').find((b) => b.text().includes('加入错题本'))!
    await wrongBtn.trigger('click')
    await flushPromises()
    expect(addWrongMock).toHaveBeenCalledWith(201)
    expect(wrapper.findAll('.act-btn').some((b) => b.text().includes('在错题本'))).toBe(true)

    wrapper.unmount()
  })
})
