/**
 * 登录回跳地址白名单校验：仅允许站内绝对路径（/ 开头且非 // 协议相对地址），拒绝回跳登录页自身。
 */
export function resolveSafeRedirect(raw: unknown): string {
  if (typeof raw !== 'string') return '/'
  if (!raw.startsWith('/') || raw.startsWith('//')) return '/'
  if (raw === '/login' || raw.startsWith('/login?') || raw.startsWith('/login#') || raw.startsWith('/login/')) return '/'
  return raw
}
