/**
 * router 守卫与登录 redirect 白名单单测（requiresAuth / requiresAdmin / redirect 防开放跳转）
 */
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { RouteLocationNormalized } from 'vue-router'
import router, { authGuard } from '@/router'
import { useAuthStore } from '@/stores/auth'
import { resolveSafeRedirect } from '@/utils/redirect'

vi.mock('element-plus', () => ({
  ElMessage: { error: vi.fn(), success: vi.fn(), warning: vi.fn(), info: vi.fn() },
}))

function makeTo(fullPath: string, matchedMeta: Array<Record<string, unknown>>): RouteLocationNormalized {
  return {
    fullPath,
    path: fullPath.split('?')[0] ?? '/',
    matched: matchedMeta.map((meta) => ({ meta })),
    meta: matchedMeta[matchedMeta.length - 1] ?? {},
  } as unknown as RouteLocationNormalized
}

describe('resolveSafeRedirect 登录回跳白名单', () => {
  it('允许正常站内路径（含查询串与 hash）', () => {
    expect(resolveSafeRedirect('/')).toBe('/')
    expect(resolveSafeRedirect('/bank?q=java')).toBe('/bank?q=java')
    expect(resolveSafeRedirect('/question/12#stem')).toBe('/question/12#stem')
  })

  it('拦截协议相对双斜杠 //evil.com 与外站 URL / javascript 伪协议', () => {
    expect(resolveSafeRedirect('//evil.com')).toBe('/')
    expect(resolveSafeRedirect('//evil.com/login')).toBe('/')
    expect(resolveSafeRedirect('https://evil.com/x')).toBe('/')
    expect(resolveSafeRedirect('http://evil.com')).toBe('/')
    expect(resolveSafeRedirect('javascript:alert(1)')).toBe('/')
    expect(resolveSafeRedirect('bank')).toBe('/')
  })

  it('拒绝回跳 /login 自身与空值/非字符串', () => {
    expect(resolveSafeRedirect('/login')).toBe('/')
    expect(resolveSafeRedirect('/login?redirect=//evil.com')).toBe('/')
    expect(resolveSafeRedirect('/login#x')).toBe('/')
    expect(resolveSafeRedirect(undefined)).toBe('/')
    expect(resolveSafeRedirect(['/bank'])).toBe('/')
  })
})

describe('router authGuard（基于 to.matched meta 统一判定）', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    localStorage.clear()
    window.scrollTo = vi.fn() as unknown as typeof window.scrollTo
  })

  it('公开路由直接放行', () => {
    expect(authGuard(makeTo('/bank', [{ title: '题库中心' }]))).toBe(true)
  })

  it('requiresAuth 未登录跳 /login 并携带 redirect，登录后放行', () => {
    const to = makeTo('/question/9?from=bank', [{ title: '题目详情', requiresAuth: true }])
    expect(authGuard(to)).toEqual({ path: '/login', query: { redirect: '/question/9?from=bank' } })

    const auth = useAuthStore()
    auth.accessToken = 'at-user'
    expect(authGuard(to)).toBe(true)
  })

  it('requiresAuth 写在 matched 父记录上同样生效（不只看末级 meta）', () => {
    const to = makeTo('/child', [{ title: '父布局', requiresAuth: true }, { title: '子页' }])
    expect(authGuard(to)).toMatchObject({ path: '/login' })
  })

  it('requiresAdmin：未登录跳登录，普通 USER 跳回工作台 /，ADMIN 放行', () => {
    const to = makeTo('/admin/questions', [
      { title: '管理端', requiresAuth: true, requiresAdmin: true },
      { title: '题目管理', requiresAdmin: true },
    ])
    expect(authGuard(to)).toEqual({ path: '/login', query: { redirect: '/admin/questions' } })

    const auth = useAuthStore()
    auth.accessToken = 'at-user'
    auth.userInfo = { id: 2, username: 'u', nickname: 'U', role: 'USER' }
    expect(authGuard(to)).toEqual({ path: '/' })

    auth.userInfo = { id: 1, username: 'admin', nickname: 'A', role: 'ADMIN' }
    expect(authGuard(to)).toBe(true)
  })
})

describe('默认 router 路由表与真实导航集成', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    localStorage.clear()
    window.scrollTo = vi.fn() as unknown as typeof window.scrollTo
  })

  it('管理端子路由带 requiresAdmin meta；Layout 组件均为懒加载函数', () => {
    const adminRoute = router.getRoutes().find((r) => r.name === 'admin-questions')
    expect(adminRoute?.meta.requiresAdmin).toBe(true)
    const root = router.options.routes.find((r) => r.path === '/')
    const adminRoot = router.options.routes.find((r) => r.path === '/admin')
    expect(typeof root?.component).toBe('function')
    expect(typeof adminRoot?.component).toBe('function')
  })

  it('真实路由跳转：未登录访问 /profile 重定向 /login?redirect=/profile；USER 访问 /admin 跳回 /', async () => {
    await router.push('/profile')
    expect(router.currentRoute.value.path).toBe('/login')
    expect(router.currentRoute.value.query.redirect).toBe('/profile')

    const auth = useAuthStore()
    auth.accessToken = 'at-user'
    auth.userInfo = { id: 2, username: 'u', nickname: 'U', role: 'USER' }
    await router.push('/admin/users')
    expect(router.currentRoute.value.path).toBe('/')
  })
})
