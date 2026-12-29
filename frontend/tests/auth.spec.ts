/**
 * auth.ts 单测：登录态、isAdmin、持久化与清理、注册不置登录态
 */
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { useAuthStore } from '@/stores/auth'

vi.mock('@/api/user', () => ({
  login: vi.fn().mockResolvedValue({
    accessToken: 'at-1',
    refreshToken: 'rt-1',
    expiresIn: 900,
    user: { id: 1, username: 'admin', nickname: '管理员', role: 'ADMIN', avatar: '' },
  }),
  register: vi.fn().mockResolvedValue({ userId: 42 }),
  logout: vi.fn().mockResolvedValue(null),
  fetchMe: vi.fn().mockResolvedValue({
    id: 1, username: 'admin', nickname: '管理员', role: 'ADMIN', avatar: '', createdAt: '2026-01-01 00:00:00',
  }),
  updateMe: vi.fn().mockResolvedValue({ id: 1, username: 'admin', nickname: '新昵称', role: 'ADMIN' }),
  changePassword: vi.fn().mockResolvedValue(null),
  wechatConfig: vi.fn().mockResolvedValue({ mockEnabled: false }),
  wechatQrcode: vi.fn().mockResolvedValue({ ticket: 't', qrcodeContent: 'c', expireInSeconds: 300 }),
  wechatStatus: vi.fn().mockResolvedValue({ state: 'WAITING' }),
  wechatMockConfirm: vi.fn().mockResolvedValue({ state: 'SCANNED' }),
}))

describe('auth store', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    localStorage.clear()
  })

  it('初始无登录态', () => {
    const auth = useAuthStore()
    expect(auth.isLoggedIn).toBe(false)
    expect(auth.isAdmin).toBe(false)
    expect(auth.accessToken).toBeNull()
  })

  it('login 写入双令牌与用户信息并持久化 localStorage', async () => {
    const auth = useAuthStore()
    await auth.login('admin', 'pwd')
    expect(auth.isLoggedIn).toBe(true)
    expect(auth.isAdmin).toBe(true)
    expect(auth.accessToken).toBe('at-1')
    expect(auth.refreshToken).toBe('rt-1')
    expect(auth.nickname).toBe('管理员')

    const persisted = JSON.parse(localStorage.getItem('v2-auth') ?? '{}') as { accessToken?: string; userInfo?: { role?: string } }
    expect(persisted.accessToken).toBe('at-1')
    expect(persisted.userInfo?.role).toBe('ADMIN')
  })

  it('USER 角色不是管理员', async () => {
    const { login } = await import('@/api/user')
    ;(login as ReturnType<typeof vi.fn>).mockResolvedValueOnce({
      accessToken: 'u1', refreshToken: 'r1', expiresIn: 1,
      user: { id: 2, username: 'zhang', nickname: '小张', role: 'USER', avatar: '' },
    })
    const auth = useAuthStore()
    await auth.login('zhang', 'pwd')
    expect(auth.isLoggedIn).toBe(true)
    expect(auth.isAdmin).toBe(false)
  })

  it('applyRefreshedToken 更新 accessToken 并持久化', async () => {
    const auth = useAuthStore()
    await auth.login('admin', 'pwd')
    auth.applyRefreshedToken('at-2')
    expect(auth.accessToken).toBe('at-2')
    expect((JSON.parse(localStorage.getItem('v2-auth') ?? '{}') as { accessToken?: string }).accessToken).toBe('at-2')
  })

  it('applyExternalLogin：微信 mock 场景仅 accessToken', () => {
    const auth = useAuthStore()
    auth.applyExternalLogin({ id: 3, username: 'wxer', nickname: '微信用户', role: 'USER' }, 'wx-token')
    expect(auth.isLoggedIn).toBe(true)
    expect(auth.accessToken).toBe('wx-token')
    expect(auth.refreshToken).toBeNull()
  })

  it('logout 清理本地（服务端尽力而为）', async () => {
    const { logout } = await import('@/api/user')
    const auth = useAuthStore()
    await auth.login('admin', 'pwd')
    await auth.logout()
    expect(logout).toHaveBeenCalledTimes(1)
    expect(auth.isLoggedIn).toBe(false)
    expect(localStorage.getItem('v2-auth')).toBeNull()
  })

  it('register 只创建账号、不写入登录态', async () => {
    const auth = useAuthStore()
    const userId = await auth.register('newuser', 'pwd')
    expect(userId).toBe(42)
    expect(auth.isLoggedIn).toBe(false)
  })

  it('页面刷新后从 localStorage 恢复登录态', async () => {
    localStorage.setItem('v2-auth', JSON.stringify({ accessToken: 'keep-1', refreshToken: 'keep-r', userInfo: { id: 9, username: 'u', nickname: 'n', role: 'USER' } }))
    const auth = useAuthStore()
    expect(auth.isLoggedIn).toBe(true)
    expect(auth.accessToken).toBe('keep-1')
    expect(auth.isAdmin).toBe(false)
  })
})
