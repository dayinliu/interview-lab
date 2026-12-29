/**
 * BankView 题库筛选模式切换与交互单测：
 * - 普通模式（B4）→ 学习状态模式（L1）→ 关键词模式（B7）切换
 * - 模式切换时自动清理不支持的筛选条件，并禁用对应控件 + 展示模式提示文案
 * - 重置筛选恢复普通模式并重新拉取列表
 * - 快捷收藏与学习状态切换（已登录写入、未登录拦截跳转登录页）
 */
import { createPinia, setActivePinia } from 'pinia'
import { createMemoryHistory, createRouter } from 'vue-router'
import ElementPlus, { ElMessage } from 'element-plus'
import { mount, flushPromises } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const {
  listPositionsMock,
  listCategoriesMock,
  listQuestionsMock,
  searchQuestionsMock,
  listLearnQuestionsMock,
  listFavoritesMock,
  questionLearnStateMock,
  addFavoriteMock,
  removeFavoriteMock,
  updateLearnStatusMock,
} = vi.hoisted(() => ({
  listPositionsMock: vi.fn(),
  listCategoriesMock: vi.fn(),
  listQuestionsMock: vi.fn(),
  searchQuestionsMock: vi.fn(),
  listLearnQuestionsMock: vi.fn(),
  listFavoritesMock: vi.fn(),
  questionLearnStateMock: vi.fn(),
  addFavoriteMock: vi.fn(),
  removeFavoriteMock: vi.fn(),
  updateLearnStatusMock: vi.fn(),
}))

vi.mock('@/api/bank', () => ({
  listPositions: listPositionsMock,
  listCategories: listCategoriesMock,
  knowledgeTree: vi.fn().mockResolvedValue([]),
  listQuestions: listQuestionsMock,
  searchQuestions: searchQuestionsMock,
}))

vi.mock('@/api/learning', () => ({
  listLearnQuestions: listLearnQuestionsMock,
  listFavorites: listFavoritesMock,
  questionLearnState: questionLearnStateMock,
  addFavorite: addFavoriteMock,
  removeFavorite: removeFavoriteMock,
  updateLearnStatus: updateLearnStatusMock,
}))

import BankView from '@/views/user/BankView.vue'
import { useAuthStore } from '@/stores/auth'
import { BANK_MODE_HINT } from '@/utils/queryState'

const SAMPLE_QUESTIONS = [
  {
    id: 101,
    title: 'HashMap 底层原理与扩容机制',
    difficulty: 2 as const,
    frequency: 3 as const,
    tags: ['集合'],
    enterpriseTags: ['阿里'],
    positionCode: 'java',
    categorySlug: 'java-basics',
    knowledgeSlug: 'collections',
    viewCount: 120,
  },
]

function makeRouter(initialPath = '/bank') {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/bank', name: 'bank', component: BankView },
      { path: '/login', name: 'login', component: { template: '<div>login</div>' } },
      { path: '/question/:id', name: 'question-detail', component: { template: '<div>detail</div>' } },
    ],
  })
  void router.push(initialPath)
  return router
}

function findFilterBtn(wrapper: ReturnType<typeof mount>, label: string) {
  const btn = wrapper.findAll('.fitem').find((b) => b.text().includes(label))
  if (!btn) throw new Error(`Filter button not found: ${label}`)
  return btn
}

describe('BankView 查询模式切换、条件清理与按钮禁用', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    localStorage.clear()
    vi.restoreAllMocks()

    listPositionsMock.mockReset().mockResolvedValue([
      { id: 1, code: 'java', name: 'Java 后端', questionCount: 100, questionTarget: 500, status: 1 },
    ])
    listCategoriesMock.mockReset().mockResolvedValue([
      { id: 10, slug: 'java-basics', name: 'Java 基础', questionCount: 50, questionTarget: 100 },
    ])
    listQuestionsMock.mockReset().mockResolvedValue({ list: SAMPLE_QUESTIONS, total: 1, page: 1, size: 20 })
    searchQuestionsMock.mockReset().mockResolvedValue({ list: SAMPLE_QUESTIONS, total: 1, page: 1, size: 20 })
    listLearnQuestionsMock.mockReset().mockResolvedValue({ list: SAMPLE_QUESTIONS, total: 1, page: 1, size: 20 })
    listFavoritesMock.mockReset().mockResolvedValue({ list: [], total: 0, page: 1, size: 100 })
    questionLearnStateMock.mockReset().mockResolvedValue({
      status: 0,
      readCount: 1,
      favorited: false,
      inWrongBook: false,
      hasNote: false,
    })
    addFavoriteMock.mockReset().mockResolvedValue(undefined)
    removeFavoriteMock.mockReset().mockResolvedValue(undefined)
    updateLearnStatusMock.mockReset().mockResolvedValue(undefined)
  })

  it('普通模式 → 学习状态模式：自动清理难度/频度/企业标签，禁用高级筛选但保留分类', async () => {
    const router = makeRouter('/bank')
    await router.isReady()
    const wrapper = mount(BankView, {
      global: { plugins: [ElementPlus, router] },
    })
    await flushPromises()

    // 初始普通模式调用 listQuestions
    expect(listQuestionsMock).toHaveBeenCalledTimes(1)

    // 普通模式下选分类 + 难度 + 频度
    await findFilterBtn(wrapper, 'Java 基础').trigger('click')
    await findFilterBtn(wrapper, '中等').trigger('click')
    await findFilterBtn(wrapper, '高频').trigger('click')
    await flushPromises()

    expect(listQuestionsMock).toHaveBeenLastCalledWith(
      expect.objectContaining({
        position: 'java',
        category: 'java-basics',
        difficulty: 2,
        frequency: 3,
      }),
    )

    // 切换到学习状态模式（只看未学）
    await findFilterBtn(wrapper, '只看未学').trigger('click')
    await flushPromises()

    expect(listLearnQuestionsMock).toHaveBeenCalledWith(
      expect.objectContaining({
        learnStatus: 'unlearned',
        position: 'java',
        category: 'java-basics',
      }),
    )

    // 分类仍启用，难度/频度/企业标签禁用并清理为默认
    expect(findFilterBtn(wrapper, 'Java 基础').attributes('disabled')).toBeUndefined()
    expect(findFilterBtn(wrapper, 'Java 基础').classes()).toContain('active')
    expect(findFilterBtn(wrapper, '中等').attributes('disabled')).toBeDefined()
    expect(findFilterBtn(wrapper, '全部难度').classes()).toContain('active')
    expect(findFilterBtn(wrapper, '高频').attributes('disabled')).toBeDefined()
    expect(findFilterBtn(wrapper, '全部频度').classes()).toContain('active')
    expect(wrapper.findAll('.mode-hint').some((el) => el.text() === BANK_MODE_HINT.learn)).toBe(true)
  })

  it('关键词模式：切换至全文搜索（B7），清理分类与学习状态并禁用所有维度按钮', async () => {
    const router = makeRouter('/bank')
    await router.isReady()
    const wrapper = mount(BankView, {
      global: { plugins: [ElementPlus, router] },
    })
    await flushPromises()

    // 先选中分类与学习状态
    await findFilterBtn(wrapper, 'Java 基础').trigger('click')
    await findFilterBtn(wrapper, '只看待复习').trigger('click')
    await flushPromises()

    // 输入关键词并搜索
    const kwInput = wrapper.find('.kw-box input')
    await kwInput.setValue('HashMap')
    await wrapper.find('.kw-box button').trigger('click')
    await flushPromises()

    expect(searchQuestionsMock).toHaveBeenCalledWith(
      expect.objectContaining({ q: 'HashMap', position: 'java', page: 1, size: 20 }),
    )

    // 分类、难度、频度、学习状态全部禁用，且分类/学习状态已清理
    expect(findFilterBtn(wrapper, 'Java 基础').attributes('disabled')).toBeDefined()
    expect(findFilterBtn(wrapper, '全部分类').classes()).toContain('active')
    expect(findFilterBtn(wrapper, '只看待复习').attributes('disabled')).toBeDefined()
    expect(findFilterBtn(wrapper, '全部状态').classes()).toContain('active')
    expect(findFilterBtn(wrapper, '困难').attributes('disabled')).toBeDefined()
    expect(wrapper.findAll('.mode-hint').some((el) => el.text() === BANK_MODE_HINT.keyword)).toBe(true)

    // 点击重置全部筛选：恢复普通模式，所有按钮解除禁用
    const resetBtn = wrapper.findAll('button').find((b) => b.text().includes('重置全部筛选'))!
    await resetBtn.trigger('click')
    await flushPromises()

    expect(findFilterBtn(wrapper, 'Java 基础').attributes('disabled')).toBeUndefined()
    expect(findFilterBtn(wrapper, '困难').attributes('disabled')).toBeUndefined()
    expect(wrapper.findAll('.mode-hint')).toHaveLength(0)
    expect(listQuestionsMock).toHaveBeenLastCalledWith(
      expect.objectContaining({ position: 'java', category: undefined, difficulty: undefined }),
    )
  })

  it('未登录点击收藏：提示登录并跳转 /login；已登录点击收藏/取消收藏更新星标', async () => {
    const warnSpy = vi.spyOn(ElMessage, 'warning').mockImplementation(() => ({ close: () => {} }) as never)
    const successSpy = vi.spyOn(ElMessage, 'success').mockImplementation(() => ({ close: () => {} }) as never)

    const router = makeRouter('/bank')
    await router.isReady()
    const pushSpy = vi.spyOn(router, 'push')

    const wrapper = mount(BankView, {
      global: { plugins: [ElementPlus, router] },
    })
    await flushPromises()

    // 未登录点击收藏
    await wrapper.find('.star-btn').trigger('click')
    expect(warnSpy).toHaveBeenCalledWith('登录后可收藏与标记学习状态')
    expect(pushSpy).toHaveBeenCalledWith({ path: '/login', query: { redirect: '/bank' } })
    expect(addFavoriteMock).not.toHaveBeenCalled()

    // 登录后点击收藏再取消收藏
    const auth = useAuthStore()
    auth.accessToken = 'tok-1'
    await flushPromises()

    await wrapper.find('.star-btn').trigger('click')
    await flushPromises()
    expect(addFavoriteMock).toHaveBeenCalledWith(101)
    expect(wrapper.find('.star-btn').classes()).toContain('on')
    expect(successSpy).toHaveBeenCalledWith('已加入收藏')

    await wrapper.find('.star-btn').trigger('click')
    await flushPromises()
    expect(removeFavoriteMock).toHaveBeenCalledWith(101)
    expect(wrapper.find('.star-btn').classes()).not.toContain('on')
  })
})
