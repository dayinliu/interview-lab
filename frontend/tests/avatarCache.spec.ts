/**
 * 头像内容缓存单测：版本键缓存、换号隔离（clearAvatarCache）、并发去重、
 * 兼容外链直通、无内容回退 null（组件回退首字）、内容不落 localStorage。
 */
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const { fetchAvatarMock, loginMock, logoutMock } = vi.hoisted(() => ({
  fetchAvatarMock: vi.fn(),
  loginMock: vi.fn(),
  logoutMock: vi.fn(),
}))

vi.mock('@/api/user', () => ({
  fetchAvatar: fetchAvatarMock,
  login: loginMock,
  logout: logoutMock,
  register: vi.fn(),
  fetchMe: vi.fn(),
  updateMe: vi.fn(),
  changePassword: vi.fn(),
  uploadAvatar: vi.fn(),
  deleteAvatar: vi.fn(),
  adminListUsers: vi.fn(),
  adminSetUserStatus: vi.fn(),
  adminSetUserRole: vi.fn(),
  adminResetUserPassword: vi.fn(),
  wechatConfig: vi.fn(),
  wechatQrcode: vi.fn(),
  wechatStatus: vi.fn(),
  wechatMockConfirm: vi.fn(),
}))

import { avatarCacheSize, clearAvatarCache, isMeAvatar, resolveAvatar } from '@/utils/avatarCache'
import { useAuthStore } from '@/stores/auth'

describe('avatarCache', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    localStorage.clear()
    fetchAvatarMock.mockReset()
    clearAvatarCache()
  })

  it('isMeAvatar 仅识别本人头像接口地址', () => {
    expect(isMeAvatar('/api/user/me/avatar?v=3')).toBe(true)
    expect(isMeAvatar('/api/user/me/avatar')).toBe(true)
    expect(isMeAvatar('https://cdn.example.com/a.jpg')).toBe(false)
    expect(isMeAvatar('')).toBe(false)
  })

  it('本人头像：鉴权读取并转 data URL（无 data 前缀的 base64）', async () => {
    fetchAvatarMock.mockResolvedValue({ imageBase64: 'QUJD' })
    const src = await resolveAvatar('/api/user/me/avatar?v=1', 1)
    expect(fetchAvatarMock).toHaveBeenCalledTimes(1)
    expect(src).toBe('data:image/jpeg;base64,QUJD')
  })

  it('同版本命中缓存不重复请求；版本变更后重新请求', async () => {
    fetchAvatarMock.mockResolvedValue({ imageBase64: 'QUJD' })
    await resolveAvatar('/api/user/me/avatar?v=1', 1)
    await resolveAvatar('/api/user/me/avatar?v=1', 1)
    expect(fetchAvatarMock).toHaveBeenCalledTimes(1)

    fetchAvatarMock.mockResolvedValue({ imageBase64: 'REVG' })
    const next = await resolveAvatar('/api/user/me/avatar?v=2', 1)
    expect(fetchAvatarMock).toHaveBeenCalledTimes(2)
    expect(next).toBe('data:image/jpeg;base64,REVG')
  })

  it('头像恢复默认后重新上传，旧版本的迟到响应不能覆盖新图片', async () => {
    let finish!: (value: { imageBase64: string }) => void
    fetchAvatarMock.mockReturnValueOnce(new Promise(resolve => { finish = resolve }))
    const path = '/api/user/me/avatar?v=1'
    const old = resolveAvatar(path, 1)
    clearAvatarCache()
    fetchAvatarMock.mockResolvedValue({ imageBase64: 'REVG' })
    const current = await resolveAvatar(path, 1)
    finish({ imageBase64: 'QUJD' })
    await old
    expect(await resolveAvatar(path, 1)).toBe(current)
    expect(fetchAvatarMock).toHaveBeenCalledTimes(2)
  })

  it('并发同版本只发一次请求（inflight 去重）', async () => {
    let resolveRpc!: (v: { imageBase64: string } | null) => void
    fetchAvatarMock.mockReturnValue(
      new Promise<{ imageBase64: string } | null>((resolve) => {
        resolveRpc = resolve
      }),
    )
    const pending = Promise.all([
      resolveAvatar('/api/user/me/avatar?v=7', 1),
      resolveAvatar('/api/user/me/avatar?v=7', 1),
    ])
    resolveRpc({ imageBase64: 'WQ==' })
    const [a, b] = await pending
    expect(a).toBe('data:image/jpeg;base64,WQ==')
    expect(b).toBe('data:image/jpeg;base64,WQ==')
    expect(fetchAvatarMock).toHaveBeenCalledTimes(1)
  })

  it('换号隔离：clearAvatarCache 后同地址重新请求', async () => {
    fetchAvatarMock.mockResolvedValue({ imageBase64: 'QUJD' })
    await resolveAvatar('/api/user/me/avatar?v=1', 1)
    expect(fetchAvatarMock).toHaveBeenCalledTimes(1)

    clearAvatarCache()
    fetchAvatarMock.mockResolvedValue({ imageBase64: 'WQ==' })
    await resolveAvatar('/api/user/me/avatar?v=1', 2)
    expect(fetchAvatarMock).toHaveBeenCalledTimes(2)
  })

  it('外链头像直通渲染（兼容旧数据），不发起鉴权请求', async () => {
    const src = await resolveAvatar('https://cdn.example.com/a.jpg', 1)
    expect(src).toBe('https://cdn.example.com/a.jpg')
    expect(fetchAvatarMock).not.toHaveBeenCalled()
  })

  it('无内容（null data / 已删除）→ null，组件回退首字', async () => {
    fetchAvatarMock.mockResolvedValue(null)
    await expect(resolveAvatar('/api/user/me/avatar?v=1', 1)).resolves.toBeNull()
    fetchAvatarMock.mockResolvedValue({ imageBase64: '' })
    await expect(resolveAvatar('/api/user/me/avatar?v=1', 1)).resolves.toBeNull()
  })

  it('请求失败向上抛出（组件回退首字）', async () => {
    fetchAvatarMock.mockRejectedValue(new Error('network'))
    await expect(resolveAvatar('/api/user/me/avatar?v=1', 1)).rejects.toThrow('network')
  })

  it('图片内容不写入 localStorage（仅内存缓存）', async () => {
    fetchAvatarMock.mockResolvedValue({ imageBase64: 'QUJD' })
    await resolveAvatar('/api/user/me/avatar?v=1', 1)
    expect(localStorage.length).toBe(0)
    expect(avatarCacheSize()).toBe(1)
  })

  it('auth.login / logout 触发 clearAvatarCache（换号防串图）', async () => {
    fetchAvatarMock.mockResolvedValue({ imageBase64: 'QUJD' })
    loginMock.mockResolvedValue({
      accessToken: 'at-1', refreshToken: 'rt-1', expiresIn: 900,
      user: { id: 1, username: 'u', nickname: 'n', role: 'USER', avatar: '' },
    })
    logoutMock.mockResolvedValue(null)

    await resolveAvatar('/api/user/me/avatar?v=1', 1)
    expect(avatarCacheSize()).toBe(1)

    const auth = useAuthStore()
    await auth.login('u', 'p') // 登录清缓存
    expect(avatarCacheSize()).toBe(0)

    await resolveAvatar('/api/user/me/avatar?v=1', 1)
    expect(avatarCacheSize()).toBe(1)
    await auth.logout() // 登出清缓存
    expect(avatarCacheSize()).toBe(0)
  })
})
