/**
 * 头像内容解析缓存（仅内存，不落 localStorage / 日志）
 * - 头像地址 `/api/user/me/avatar?v=版本` 需携带鉴权读取（GET 返回 {imageBase64}），
 *   <img src> 无法带 Authorization，因此经 httpGet 取内容后转为 data URL 渲染；
 * - 缓存键 = `${userId}:${完整地址（含版本）}`：版本变更自然失效，换号按 userId 隔离；
 * - 登录 / 登出 / 清理会话时调用 clearAvatarCache()，防止换号串图；
 * - 兼容历史外链头像（http/https/data 之外的相对地址按原样返回，交给 <img> 直接渲染）。
 */
import { fetchAvatar } from '@/api/user'

/** 本人头像接口地址前缀（契约 A5 扩展：/api/user/me/avatar?v=版本） */
export const ME_AVATAR_PREFIX = '/api/user/me/avatar'

const cache = new Map<string, string>()
const inflight = new Map<string, Promise<string | null>>()

export function isMeAvatar(url: string): boolean {
  return typeof url === 'string' && url.startsWith(ME_AVATAR_PREFIX)
}

/** 清空内容缓存（换号 / 登出 / 显式刷新时调用） */
export function clearAvatarCache(): void {
  cache.clear()
  inflight.clear()
}

/**
 * 解析头像地址为可直接渲染的 src。
 * - 本人头像接口 → 鉴权读取 base64 → `data:image/jpeg;base64,…`
 * - 其余地址（历史外链）→ 原样返回
 * - 无内容（null data / 已删除）→ null，由组件回退首字
 * @throws 网络失败向上抛出，由组件决定回退策略
 */
export async function resolveAvatar(url: string, userId?: number): Promise<string | null> {
  if (!url) return null
  if (!isMeAvatar(url)) return url

  const key = `${userId ?? 'anon'}:${url}`
  const hit = cache.get(key)
  if (hit) return hit

  const pending = inflight.get(key)
  if (pending) return pending

  const task = fetchAvatar({ silent: true })
    .then((data) => {
      const base64 = data?.imageBase64
      if (!base64) return null
      const dataUrl = `data:image/jpeg;base64,${base64}`
      if (inflight.get(key) === task) cache.set(key, dataUrl)
      return dataUrl
    })
    .finally(() => {
      if (inflight.get(key) === task) inflight.delete(key)
    })
  inflight.set(key, task)
  return task
}

/** 测试辅助：当前缓存条目数 */
export function avatarCacheSize(): number {
  return cache.size
}
