/**
 * 共用退出流程单测：未保存检查先行 → 退出二次确认 → 登出并跳转；任一取消无副作用。
 * 覆盖顶栏 / 抽屉 / 管理端 / 个人中心页脚共用的 runLogoutFlow。
 */
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const { confirmMock, pushMock, logoutMock, successToast } = vi.hoisted(() => ({
  confirmMock: vi.fn(),
  pushMock: vi.fn(),
  logoutMock: vi.fn(),
  successToast: vi.fn(),
}))

vi.mock('element-plus', () => ({
  ElMessage: { error: vi.fn(), success: successToast, warning: vi.fn(), info: vi.fn() },
  ElMessageBox: { confirm: confirmMock },
}))

vi.mock('@/router', () => ({
  default: { push: pushMock, currentRoute: { value: { path: '/profile' } } },
}))

vi.mock('@/api/user', () => ({
  login: vi.fn(),
  logout: logoutMock,
  register: vi.fn(),
  fetchMe: vi.fn(),
  updateMe: vi.fn(),
  changePassword: vi.fn(),
  fetchAvatar: vi.fn(),
  uploadAvatar: vi.fn(),
  deleteAvatar: vi.fn(),
}))

import { runLogoutFlow } from '@/utils/logoutFlow'
import { registerUnsavedGuard, resetUnsavedGuard, unregisterUnsavedGuard, type UnsavedGuard } from '@/utils/unsavedGuard'
import { useAuthStore } from '@/stores/auth'

describe('runLogoutFlow（共用退出确认）', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    localStorage.clear()
    confirmMock.mockReset()
    pushMock.mockReset()
    logoutMock.mockReset().mockResolvedValue(null)
    successToast.mockReset()
    resetUnsavedGuard()
    // 预置登录态
    localStorage.setItem('v2-auth', JSON.stringify({ accessToken: 'at-1', refreshToken: 'rt-1', userInfo: { id: 1, username: 'u', nickname: 'n', role: 'USER' } }))
  })

  it('无未保存：退出确认 → 登出 → 成功提示 → 跳登录页', async () => {
    confirmMock.mockResolvedValue('confirm')
    await runLogoutFlow()
    expect(confirmMock).toHaveBeenCalledTimes(1)
    expect(logoutMock).toHaveBeenCalledTimes(1)
    expect(successToast).toHaveBeenCalledWith('已安全退出')
    expect(pushMock).toHaveBeenCalledWith({ path: '/login' })
    const auth = useAuthStore()
    expect(auth.isLoggedIn).toBe(false)
  })

  it('有未保存且用户选择不离开：不弹退出确认、不登出', async () => {
    const guard: UnsavedGuard = {
      hasUnsaved: () => true,
      confirmLeave: () => Promise.resolve(false), // 继续编辑
    }
    registerUnsavedGuard(guard)
    await runLogoutFlow()
    expect(confirmMock).not.toHaveBeenCalled()
    expect(logoutMock).not.toHaveBeenCalled()
    expect(pushMock).not.toHaveBeenCalled()
    unregisterUnsavedGuard(guard)
  })

  it('有未保存但确认离开：先过守卫再弹退出确认', async () => {
    const guard: UnsavedGuard = {
      hasUnsaved: () => true,
      confirmLeave: () => Promise.resolve(true), // 放弃修改
    }
    registerUnsavedGuard(guard)
    confirmMock.mockResolvedValue('confirm')
    await runLogoutFlow()
    expect(confirmMock).toHaveBeenCalledTimes(1)
    expect(logoutMock).toHaveBeenCalledTimes(1)
    expect(pushMock).toHaveBeenCalledWith({ path: '/login' })
    unregisterUnsavedGuard(guard)
  })

  it('用户取消退出确认：不登出、不跳转', async () => {
    confirmMock.mockRejectedValue('cancel')
    await runLogoutFlow()
    expect(logoutMock).not.toHaveBeenCalled()
    expect(pushMock).not.toHaveBeenCalled()
    const auth = useAuthStore()
    expect(auth.isLoggedIn).toBe(true)
  })

  it('无未保存时不调用页面守卫直接进入退出确认', async () => {
    const guard: UnsavedGuard = {
      hasUnsaved: () => false,
      confirmLeave: vi.fn().mockResolvedValue(true),
    }
    registerUnsavedGuard(guard)
    confirmMock.mockResolvedValue('confirm')
    await runLogoutFlow()
    expect(confirmMock).toHaveBeenCalledTimes(1)
    expect(logoutMock).toHaveBeenCalledTimes(1)
  })
})
