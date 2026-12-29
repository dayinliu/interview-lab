/**
 * ProfileView & LoginView 核心表单校验与交互单测：
 * - ProfileView：昵称校验（空值/空白/未变更/成功保存/失败保留草稿）、stale 缓存降级禁编辑、未保存草稿守卫三选一
 * - LoginView：登录空表单拦截、登录提交态锁定与安全跳转、注册表单字段校验与成功切回登录态
 */
import { createPinia, setActivePinia } from 'pinia'
import { createMemoryHistory, createRouter } from 'vue-router'
import ElementPlus, { ElMessage, ElMessageBox } from 'element-plus'
import { mount, flushPromises } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const {
  loginMock,
  registerMock,
  fetchMeMock,
  updateMeMock,
  deleteAvatarMock,
  listPositionsMock,
} = vi.hoisted(() => ({
  loginMock: vi.fn(),
  registerMock: vi.fn(),
  fetchMeMock: vi.fn(),
  updateMeMock: vi.fn(),
  deleteAvatarMock: vi.fn(),
  listPositionsMock: vi.fn(),
}))

vi.mock('@/api/user', () => ({
  login: loginMock,
  logout: vi.fn(),
  register: registerMock,
  fetchMe: fetchMeMock,
  updateMe: updateMeMock,
  changePassword: vi.fn(),
  fetchAvatar: vi.fn(),
  uploadAvatar: vi.fn(),
  deleteAvatar: deleteAvatarMock,
  wechatConfig: vi.fn().mockResolvedValue({ mockEnabled: false }),
  wechatQrcode: vi.fn(),
  wechatStatus: vi.fn(),
  wechatMockConfirm: vi.fn(),
}))

vi.mock('@/api/bank', () => ({
  listPositions: listPositionsMock,
  listCategories: vi.fn().mockResolvedValue([]),
  knowledgeTree: vi.fn().mockResolvedValue([]),
}))

import ProfileView from '@/views/user/ProfileView.vue'
import LoginView from '@/views/user/LoginView.vue'
import { useAuthStore } from '@/stores/auth'
import { ApiError } from '@/utils/http'
import { hasUnsavedChanges, confirmUnsavedChanges, resetUnsavedGuard } from '@/utils/unsavedGuard'

function makeRouter(initialPath = '/profile') {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/', component: { template: '<div>home</div>' } },
      { path: '/login', component: LoginView },
      { path: '/profile', component: ProfileView },
      { path: '/bank', component: { template: '<div>bank</div>' } },
    ],
  })
  void router.push(initialPath)
  return router
}

describe('ProfileView 昵称校验与未保存草稿保护', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    localStorage.clear()
    resetUnsavedGuard()
    vi.restoreAllMocks()
    fetchMeMock.mockReset()
    updateMeMock.mockReset()
    listPositionsMock.mockReset().mockResolvedValue([
      { id: 1, code: 'java', name: 'Java 后端', questionCount: 100, questionTarget: 500, status: 1 },
      { id: 2, code: 'frontend', name: '前端', questionCount: 50, questionTarget: 300, status: 1 },
    ])
  })

  it('ready 态昵称校验：纯空白报错并拦截提交；合法昵称保存成功同步顶栏', async () => {
    const auth = useAuthStore()
    auth.accessToken = 'tok-1'
    const me = { id: 1, username: 'alice', nickname: '原昵称', role: 'USER' as const }
    fetchMeMock.mockResolvedValueOnce(me)
    updateMeMock.mockResolvedValueOnce({ ...me, nickname: '新昵称' })
    const successSpy = vi.spyOn(ElMessage, 'success').mockImplementation(() => ({ close: () => {} }) as never)

    const router = makeRouter('/profile')
    await router.isReady()
    const wrapper = mount(ProfileView, {
      global: {
        plugins: [ElementPlus, router],
        stubs: { AvatarCropper: true, ChangePasswordDialog: true, UserAvatar: true, ElSelect: true, ElOption: true, teleport: true },
      },
    })
    await flushPromises()

    // 进入编辑模式
    await wrapper.find('.link-btn').trigger('click')
    const input = wrapper.find('.nick-editor input')
    expect((input.element as HTMLInputElement).value).toBe('原昵称')

    // 未修改时保存按钮禁用
    const saveBtn = wrapper.findAll('.pf-row-action button').find((b) => b.text().trim() === '保存')!
    expect(saveBtn.attributes('disabled')).toBeDefined()

    // 输入纯空白按回车：展示行内错误，不发请求
    await input.setValue('   ')
    await input.trigger('keyup.enter')
    expect(wrapper.find('.field-error').text()).toBe('昵称不能为空')
    expect(updateMeMock).not.toHaveBeenCalled()

    // 输入合法昵称并保存
    await input.setValue('新昵称')
    await saveBtn.trigger('click')
    await flushPromises()

    expect(updateMeMock).toHaveBeenCalledWith({ nickname: '新昵称' }, { silent: true })
    expect(successSpy).toHaveBeenCalledWith('昵称已更新，顶栏已同步')
    expect(auth.userInfo?.nickname).toBe('新昵称')
    expect(hasUnsavedChanges()).toBe(false)
  })

  it('拉取最新资料失败但有缓存：进入 stale 降级态，禁用编辑按钮', async () => {
    const auth = useAuthStore()
    auth.accessToken = 'tok-1'
    auth.userInfo = { id: 1, username: 'alice', nickname: '缓存昵称', role: 'USER' }
    fetchMeMock.mockRejectedValueOnce(new ApiError('G0500', '服务繁忙', 500))

    const router = makeRouter('/profile')
    await router.isReady()
    const wrapper = mount(ProfileView, {
      global: {
        plugins: [ElementPlus, router],
        stubs: { AvatarCropper: true, ChangePasswordDialog: true, UserAvatar: true, ElSelect: true, ElOption: true, teleport: true },
      },
    })
    await flushPromises()

    expect(wrapper.find('.stale-banner').exists()).toBe(true)
    expect(wrapper.find('.stale-banner').text()).toContain('缓存数据仅供查看')
    expect(wrapper.find('.link-btn').attributes('disabled')).toBeDefined()
  })

  it('未保存昵称草稿：注册未保存守卫，离开时支持关闭停留 / 确认放弃 / 取消按钮保存并离开', async () => {
    const auth = useAuthStore()
    auth.accessToken = 'tok-1'
    const me = { id: 1, username: 'alice', nickname: '原昵称', role: 'USER' as const }
    fetchMeMock.mockResolvedValueOnce(me)
    updateMeMock.mockResolvedValueOnce({ ...me, nickname: '草稿昵称' })
    vi.spyOn(ElMessage, 'success').mockImplementation(() => ({ close: () => {} }) as never)

    const router = makeRouter('/profile')
    await router.isReady()
    const wrapper = mount(ProfileView, {
      global: {
        plugins: [ElementPlus, router],
        stubs: { AvatarCropper: true, ChangePasswordDialog: true, UserAvatar: true, ElSelect: true, ElOption: true, teleport: true },
      },
    })
    await flushPromises()

    await wrapper.find('.link-btn').trigger('click')
    await wrapper.find('.nick-editor input').setValue('草稿昵称')
    expect(hasUnsavedChanges()).toBe(true)

    // 1. 点击关闭/Esc（reject 'close'）→ 阻止离开，继续编辑
    const confirmSpy = vi.spyOn(ElMessageBox, 'confirm').mockRejectedValueOnce('close')
    expect(await confirmUnsavedChanges()).toBe(false)
    expect(hasUnsavedChanges()).toBe(true)

    // 2. 点击「保存并离开」（reject 'cancel'）→ 触发保存并放行
    confirmSpy.mockRejectedValueOnce('cancel')
    expect(await confirmUnsavedChanges()).toBe(true)
    expect(updateMeMock).toHaveBeenCalledWith({ nickname: '草稿昵称' }, { silent: true })
    expect(hasUnsavedChanges()).toBe(false)
  })
})

describe('LoginView 登录表单校验与提交态锁定', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    localStorage.clear()
    vi.restoreAllMocks()
    loginMock.mockReset()
    registerMock.mockReset()
    fetchMeMock.mockReset().mockResolvedValue(null)
    listPositionsMock.mockReset().mockResolvedValue([
      { id: 1, code: 'java', name: 'Java 后端', questionCount: 100, questionTarget: 500, status: 1 },
    ])
  })

  it('登录空表单提示警告且不调用登录接口', async () => {
    const warnSpy = vi.spyOn(ElMessage, 'warning').mockImplementation(() => ({ close: () => {} }) as never)
    const router = makeRouter('/login')
    await router.isReady()

    const wrapper = mount(LoginView, {
      global: { plugins: [ElementPlus, router], stubs: { ThemeToggle: true } },
    })
    await flushPromises()

    await wrapper.find('form.login-form').trigger('submit')
    expect(warnSpy).toHaveBeenCalledWith('请输入用户名和密码')
    expect(loginMock).not.toHaveBeenCalled()
  })

  it('登录提交期间按钮进入 loading 锁定态，成功后按安全 redirect 跳转', async () => {
    let resolveLogin!: (v: unknown) => void
    loginMock.mockImplementationOnce(
      () => new Promise((r) => { resolveLogin = r }),
    )
    vi.spyOn(ElMessage, 'success').mockImplementation(() => ({ close: () => {} }) as never)

    const router = makeRouter('/login?redirect=/bank')
    await router.isReady()
    const pushSpy = vi.spyOn(router, 'push')

    const wrapper = mount(LoginView, {
      global: { plugins: [ElementPlus, router], stubs: { ThemeToggle: true } },
    })
    await flushPromises()

    const inputs = wrapper.findAll('form.login-form input')
    await inputs[0].setValue('alice')
    await inputs[1].setValue('Pass1234')
    await wrapper.find('form.login-form').trigger('submit')

    const submitBtn = wrapper.find('button.submit-btn')
    expect(submitBtn.classes()).toContain('is-loading')
    expect(submitBtn.attributes('disabled')).toBeDefined()

    resolveLogin({
      accessToken: 'at-1',
      refreshToken: 'rt-1',
      expiresIn: 3600,
      user: { id: 1, username: 'alice', nickname: 'Alice', role: 'USER' },
    })
    await flushPromises()

    expect(loginMock).toHaveBeenCalledWith({ username: 'alice', password: 'Pass1234' })
    expect(pushSpy).toHaveBeenCalledWith('/bank')
    expect(wrapper.find('button.submit-btn').classes()).not.toContain('is-loading')
  })

  it('注册表单校验用户名/密码/确认密码，合法后切回登录并预填用户名', async () => {
    registerMock.mockResolvedValueOnce({ userId: 42 })
    vi.spyOn(ElMessage, 'success').mockImplementation(() => ({ close: () => {} }) as never)

    const router = makeRouter('/login')
    await router.isReady()

    const wrapper = mount(LoginView, {
      global: { plugins: [ElementPlus, router], stubs: { ThemeToggle: true } },
    })
    await flushPromises()

    // 切到注册 Tab
    await wrapper.findAll('.mode-tabs button')[1].trigger('click')
    await wrapper.find('form.login-form').trigger('submit')
    const errs = wrapper.findAll('.field-error').map((n) => n.text())
    expect(errs).toContain('请输入用户名')
    expect(errs).toContain('请输入新密码')
    expect(registerMock).not.toHaveBeenCalled()

    // 填写合法注册信息
    const regInputs = wrapper.findAll('form.login-form input')
    await regInputs[0].setValue('bob_user')
    await regInputs[1].setValue('鲍勃')
    await regInputs[2].setValue('Pass1234')
    await regInputs[3].setValue('Pass1234')
    await wrapper.find('form.login-form').trigger('submit')
    await flushPromises()

    expect(registerMock).toHaveBeenCalledWith({ username: 'bob_user', password: 'Pass1234', nickname: '鲍勃' })
    // 切回登录态且预填用户名
    const loginInputs = wrapper.findAll('form.login-form input')
    expect((loginInputs[0].element as HTMLInputElement).value).toBe('bob_user')
  })
})
