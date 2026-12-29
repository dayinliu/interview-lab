/**
 * 主题状态（03 §6.6 深色模式实现规范）
 * - 挂载方式：<html data-theme="dark|light">
 * - 切换策略：localStorage v2-theme 优先 → 未设置时跟随 prefers-color-scheme
 * - 提供 getCssVar 读取当前计算后的 CSS 变量值（供 ECharts 动态响应深/浅色切换）
 */
import { defineStore } from 'pinia'

export type ThemeMode = 'light' | 'dark'

const STORAGE_KEY = 'v2-theme'
let mediaListenerBound = false

function systemPrefersDark(): boolean {
  return typeof window !== 'undefined'
    && typeof window.matchMedia === 'function'
    && window.matchMedia('(prefers-color-scheme: dark)').matches
}

function readStoredTheme(): ThemeMode | null {
  try {
    const t = localStorage.getItem(STORAGE_KEY)
    return t === 'light' || t === 'dark' ? t : null
  } catch {
    return null
  }
}

function applyToDom(theme: ThemeMode): void {
  document.documentElement.dataset.theme = theme
}

interface ThemeState {
  theme: ThemeMode
  /** 用户未手动设置过 → 跟随系统 */
  followSystem: boolean
}

export const useThemeStore = defineStore('theme', {
  state: (): ThemeState => ({
    // 初始值兜底为 light；init() 会在应用启动时读取真实值（index.html 内联脚本已先行防闪烁）
    theme: 'light',
    followSystem: true,
  }),

  getters: {
    isDark: (s) => s.theme === 'dark',
  },

  actions: {
    /** 应用启动时初始化（与 index.html 内联脚本同一优先级策略） */
    init(): void {
      const stored = readStoredTheme()
      this.followSystem = stored === null
      this.theme = stored ?? (systemPrefersDark() ? 'dark' : 'light')
      applyToDom(this.theme)
      this.watchSystem()
    },

    /** 跟随系统模式下监听系统主题变化 */
    watchSystem(): void {
      if (mediaListenerBound || typeof window === 'undefined' || typeof window.matchMedia !== 'function') return
      mediaListenerBound = true
      const mq = window.matchMedia('(prefers-color-scheme: dark)')
      const onChange = (e: MediaQueryListEvent): void => {
        if (this.followSystem) {
          this.theme = e.matches ? 'dark' : 'light'
          applyToDom(this.theme)
        }
      }
      // 现代浏览器 addEventListener；旧实现 addListener 兜底
      if (typeof mq.addEventListener === 'function') {
        mq.addEventListener('change', onChange)
      } else if (typeof (mq as unknown as { addListener?: (cb: typeof onChange) => void }).addListener === 'function') {
        ;(mq as unknown as { addListener: (cb: typeof onChange) => void }).addListener(onChange)
      }
    },

    set(theme: ThemeMode): void {
      this.theme = theme
      this.followSystem = false
      try {
        localStorage.setItem(STORAGE_KEY, theme)
      } catch {
        /* 隐私模式等场景忽略 */
      }
      applyToDom(theme)
    },

    /** light ↔ dark 切换 */
    toggle(): void {
      this.set(this.theme === 'dark' ? 'light' : 'dark')
    },

    /** 跟随系统（清除手动偏好） */
    useSystem(): void {
      this.followSystem = true
      try {
        localStorage.removeItem(STORAGE_KEY)
      } catch {
        /* 忽略 */
      }
      this.theme = systemPrefersDark() ? 'dark' : 'light'
      applyToDom(this.theme)
    },

    /**
     * 读取当前计算后的 CSS 变量值（ECharts 动态响应深浅色切换的关键 helper）。
     * 例：getCssVar('--v2-text-2')。返回去空格后的值；环境不支持时返回空串。
     */
    getCssVar(name: string): string {
      if (typeof window === 'undefined' || typeof document === 'undefined') return ''
      const value = getComputedStyle(document.documentElement).getPropertyValue(name)
      return value.trim()
    },

    /** 常用图表配色便捷取值（dataviz：分类色按 slot 序号固定顺序取用） */
    chartPalette(): string[] {
      return [1, 2, 3, 4, 5, 6, 7, 8].map((i) => this.getCssVar(`--v2-chart-${i}`))
    },
  },
})
