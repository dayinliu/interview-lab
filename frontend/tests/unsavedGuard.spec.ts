/**
 * 未保存守卫单测：注册/注销、hasUnsaved、beforeunload 原生提示、confirmLeave 放行语义
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import {
  confirmUnsavedChanges,
  hasUnsavedChanges,
  registerUnsavedGuard,
  resetUnsavedGuard,
  unregisterUnsavedGuard,
  type UnsavedGuard,
} from '@/utils/unsavedGuard'

function makeGuard(unsaved: boolean, confirmResult = true): UnsavedGuard & { confirmSpy: ReturnType<typeof vi.fn> } {
  const confirmSpy = vi.fn().mockResolvedValue(confirmResult)
  return { hasUnsaved: () => unsaved, confirmLeave: confirmSpy, confirmSpy }
}

describe('unsavedGuard', () => {
  beforeEach(() => {
    resetUnsavedGuard()
  })
  afterEach(() => {
    resetUnsavedGuard()
    vi.restoreAllMocks()
  })

  it('无守卫时：无未保存、confirmUnsavedChanges 直接放行', async () => {
    expect(hasUnsavedChanges()).toBe(false)
    await expect(confirmUnsavedChanges()).resolves.toBe(true)
  })

  it('注册后透传 hasUnsaved / confirmLeave', async () => {
    const g = makeGuard(true)
    registerUnsavedGuard(g)
    expect(hasUnsavedChanges()).toBe(true)
    await expect(confirmUnsavedChanges()).resolves.toBe(true)
    expect(g.confirmSpy).toHaveBeenCalledTimes(1)
  })

  it('beforeunload：存在未保存时 preventDefault（原生提示），无未保存时不拦截', () => {
    const dirty = makeGuard(true)
    registerUnsavedGuard(dirty)
    const evDirty = new Event('beforeunload', { cancelable: true })
    expect(window.dispatchEvent(evDirty)).toBe(false) // 被取消 → 浏览器弹原生确认

    const clean = makeGuard(false)
    registerUnsavedGuard(clean)
    const evClean = new Event('beforeunload', { cancelable: true })
    expect(window.dispatchEvent(evClean)).toBe(true) // 放行
  })

  it('注销后恢复放行；仅注册者本人可注销', async () => {
    const g1 = makeGuard(true)
    const g2 = makeGuard(true)
    registerUnsavedGuard(g1)
    unregisterUnsavedGuard(g2) // 非注册者：不生效
    expect(hasUnsavedChanges()).toBe(true)
    unregisterUnsavedGuard(g1)
    expect(hasUnsavedChanges()).toBe(false)
    const ev = new Event('beforeunload', { cancelable: true })
    expect(window.dispatchEvent(ev)).toBe(true)
    await expect(confirmUnsavedChanges()).resolves.toBe(true)
  })

  it('confirmLeave 返回 false 时 confirmUnsavedChanges 不放行（页面自行弹窗）', async () => {
    const g = makeGuard(true, false)
    registerUnsavedGuard(g)
    await expect(confirmUnsavedChanges()).resolves.toBe(false)
  })
})
