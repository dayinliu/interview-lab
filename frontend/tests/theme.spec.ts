/**
 * theme.ts 单测：浅/深切换、localStorage 持久化、DOM dataset 同步、系统偏好跟随
 */
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { useThemeStore } from '@/stores/theme'

function stubMatchMedia(matches: boolean): void {
  vi.stubGlobal(
    'matchMedia',
    vi.fn().mockImplementation((query: string) => ({
      matches,
      media: query,
      addEventListener: vi.fn(),
      removeEventListener: vi.fn(),
      addListener: vi.fn(),
      removeListener: vi.fn(),
    })),
  )
}

describe('theme store', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    localStorage.clear()
    document.documentElement.dataset.theme = ''
    stubMatchMedia(false)
  })

  it('init：无存储值时跟随系统（prefers light → light）并同步 DOM', () => {
    const theme = useThemeStore()
    theme.init()
    expect(theme.theme).toBe('light')
    expect(theme.followSystem).toBe(true)
    expect(document.documentElement.dataset.theme).toBe('light')
  })

  it('init：系统偏好深色且无存储值 → dark', () => {
    stubMatchMedia(true)
    const theme = useThemeStore()
    theme.init()
    expect(theme.theme).toBe('dark')
    expect(document.documentElement.dataset.theme).toBe('dark')
  })

  it('init：localStorage v2-theme 优先于系统偏好（防闪烁脚本同一策略）', () => {
    stubMatchMedia(false)
    localStorage.setItem('v2-theme', 'dark')
    const theme = useThemeStore()
    theme.init()
    expect(theme.theme).toBe('dark')
    expect(theme.isDark).toBe(true)
    expect(document.documentElement.dataset.theme).toBe('dark')
  })

  it('set/toggle：切换并持久化 localStorage + DOM dataset', () => {
    const theme = useThemeStore()
    theme.init()
    theme.set('dark')
    expect(localStorage.getItem('v2-theme')).toBe('dark')
    expect(document.documentElement.dataset.theme).toBe('dark')
    expect(theme.followSystem).toBe(false)

    theme.toggle()
    expect(theme.theme).toBe('light')
    expect(localStorage.getItem('v2-theme')).toBe('light')
    expect(document.documentElement.dataset.theme).toBe('light')
  })

  it('useSystem：清除手动偏好回到跟随系统', () => {
    const theme = useThemeStore()
    theme.init()
    theme.set('dark')
    expect(localStorage.getItem('v2-theme')).toBe('dark')
    theme.useSystem()
    expect(localStorage.getItem('v2-theme')).toBeNull()
    expect(theme.followSystem).toBe(true)
    expect(theme.theme).toBe('light') // stubMatchMedia(false)
  })

  it('getCssVar/chartPalette：helper 可取值（jsdom 下 computed 样式为空串兜底）', () => {
    const theme = useThemeStore()
    theme.init()
    expect(theme.getCssVar('--v2-brand')).toBe('')
    const palette = theme.chartPalette()
    expect(palette).toHaveLength(8)
    expect(palette.every((c) => typeof c === 'string')).toBe(true)
  })
})
