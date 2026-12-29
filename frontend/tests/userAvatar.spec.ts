/**
 * UserAvatar 组件单测：本人头像鉴权渲染、失败回退首字、版本变更刷新、
 * 换号不串图（登录清缓存后重新解析）、外链直通。
 */
import { createPinia, setActivePinia } from 'pinia'
import { describe, expect, it, vi, beforeEach } from 'vitest'
import { mount } from '@vue/test-utils'

const { fetchAvatarMock } = vi.hoisted(() => ({ fetchAvatarMock: vi.fn() }))

vi.mock('@/api/user', () => ({
  fetchAvatar: fetchAvatarMock,
  login: vi.fn(),
  logout: vi.fn(),
  register: vi.fn(),
  fetchMe: vi.fn(),
  updateMe: vi.fn(),
  changePassword: vi.fn(),
  uploadAvatar: vi.fn(),
  deleteAvatar: vi.fn(),
}))

import UserAvatar from '@/components/UserAvatar.vue'
import { clearAvatarCache } from '@/utils/avatarCache'
import { useAuthStore } from '@/stores/auth'
import type { UserInfo } from '@/api/types'

function makeUser(avatar: string | null, id = 1, nickname = '林小满', username = 'xiaoman'): UserInfo {
  return { id, username, nickname, role: 'USER', avatar: avatar ?? undefined }
}

async function mountAvatar(): Promise<ReturnType<typeof mount>> {
  const wrapper = mount(UserAvatar, { props: { size: 28 } })
  await flush()
  return wrapper
}

function flush(): Promise<void> {
  return new Promise((resolve) => setTimeout(resolve, 0))
}

describe('UserAvatar', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    localStorage.clear()
    fetchAvatarMock.mockReset()
    clearAvatarCache() // 跨用例清理模块级缓存（inflight 同理）
  })

  it('无头像：回退昵称首字', async () => {
    const auth = useAuthStore()
    auth.userInfo = makeUser(null)
    const wrapper = await mountAvatar()
    expect(wrapper.find('.user-avatar-fallback').text()).toBe('林')
    expect(wrapper.find('img').exists()).toBe(false)
  })

  it('本人头像：鉴权读取后渲染 data URL', async () => {
    fetchAvatarMock.mockResolvedValue({ imageBase64: 'QUJD' })
    const auth = useAuthStore()
    auth.userInfo = makeUser('/api/user/me/avatar?v=1')
    const wrapper = await mountAvatar()
    const img = wrapper.find('img')
    expect(img.exists()).toBe(true)
    expect(img.attributes('src')).toBe('data:image/jpeg;base64,QUJD')
    expect(fetchAvatarMock).toHaveBeenCalledTimes(1)
  })

  it('读取失败：回退首字', async () => {
    fetchAvatarMock.mockRejectedValue(new Error('network'))
    const auth = useAuthStore()
    auth.userInfo = makeUser('/api/user/me/avatar?v=1')
    const wrapper = await mountAvatar()
    expect(wrapper.find('.user-avatar-fallback').text()).toBe('林')
    expect(wrapper.find('img').exists()).toBe(false)
  })

  it('无内容（已删除）：回退首字', async () => {
    fetchAvatarMock.mockResolvedValue(null)
    const auth = useAuthStore()
    auth.userInfo = makeUser('/api/user/me/avatar?v=1')
    const wrapper = await mountAvatar()
    expect(wrapper.find('.user-avatar-fallback').text()).toBe('林')
  })

  it('外链头像：直通渲染不发起鉴权请求', async () => {
    const auth = useAuthStore()
    auth.userInfo = makeUser('https://cdn.example.com/a.png')
    const wrapper = await mountAvatar()
    expect(wrapper.find('img').attributes('src')).toBe('https://cdn.example.com/a.png')
    expect(fetchAvatarMock).not.toHaveBeenCalled()
  })

  it('头像版本变更（上传后 ?v=N）：重新解析新内容', async () => {
    fetchAvatarMock.mockResolvedValue({ imageBase64: 'QUJD' })
    const auth = useAuthStore()
    auth.userInfo = makeUser('/api/user/me/avatar?v=1')
    await mountAvatar()
    expect(fetchAvatarMock).toHaveBeenCalledTimes(1)

    fetchAvatarMock.mockResolvedValue({ imageBase64: 'REVG' })
    auth.applyMeUpdate(makeUser('/api/user/me/avatar?v=2')) // 服务端返回新 MeVO
    await flush()
    expect(fetchAvatarMock).toHaveBeenCalledTimes(2)
  })

  it('换号不串图：登录清缓存后重新解析另一账号', async () => {
    fetchAvatarMock.mockResolvedValue({ imageBase64: 'QUJD' })
    const auth = useAuthStore()
    auth.userInfo = makeUser('/api/user/me/avatar?v=3', 1, '林小满')
    const wrapper = await mountAvatar()
    expect(fetchAvatarMock).toHaveBeenCalledTimes(1)

    fetchAvatarMock.mockResolvedValue({ imageBase64: 'WQ==' })
    auth.userInfo = makeUser('/api/user/me/avatar?v=3', 2, '王大力', 'dali') // 另一账号同版本地址
    await flush()
    expect(fetchAvatarMock).toHaveBeenCalledTimes(2)
    // userId 进缓存键：不同账号各取各的内容
    expect(wrapper.find('img').attributes('src')).toBe('data:image/jpeg;base64,WQ==')
  })

  it('img 加载出错时回退首字（@error 处理）', async () => {
    fetchAvatarMock.mockResolvedValue({ imageBase64: 'QUJD' })
    const auth = useAuthStore()
    auth.userInfo = makeUser('/api/user/me/avatar?v=1')
    const wrapper = await mountAvatar()
    expect(wrapper.find('img').exists()).toBe(true)
    await wrapper.find('img').trigger('error')
    await flush()
    expect(wrapper.find('.user-avatar-fallback').text()).toBe('林')
  })

  it('尺寸样式生效', async () => {
    const auth = useAuthStore()
    auth.userInfo = makeUser(null)
    const wrapper = await mountAvatar()
    const style = wrapper.find('.user-avatar').attributes('style') ?? ''
    expect(style).toContain('width: 28px')
    expect(style).toContain('height: 28px')
  })
})
