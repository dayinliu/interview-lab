/**
 * 未保存修改守卫（页面级注册，全局消费）
 * - 个人中心等页面在存在未保存草稿时注册 guard；
 * - 路由离开：由页面自身的 onBeforeRouteLeave 调 confirmUnsavedChanges() 决定放行；
 * - 浏览器刷新 / 关闭：这里统一挂 beforeunload 原生提示；
 * - 顶栏 / 抽屉退出登录：由 logoutFlow 调 confirmUnsavedChanges() 先行拦截。
 * 密码等敏感输入不进入草稿判定。
 */

export interface UnsavedGuard {
  /** 是否存在未保存修改（同步，供 beforeunload 使用） */
  hasUnsaved: () => boolean
  /** 询问如何处理（保存并离开 / 放弃并离开 / 继续编辑），resolve(true) 表示可以离开 */
  confirmLeave: () => Promise<boolean>
}

let current: UnsavedGuard | null = null
let beforeUnloadBound = false

function onBeforeUnload(e: BeforeUnloadEvent): void {
  if (!current?.hasUnsaved()) return
  // 标准写法：preventDefault + returnValue，浏览器弹出原生「确定离开？」提示
  e.preventDefault()
  // 兼容旧浏览器需要的 returnValue 赋值
  e.returnValue = ''
}

/** 注册当前页面的未保存守卫（重复注册以最后一次为准） */
export function registerUnsavedGuard(guard: UnsavedGuard): void {
  current = guard
  if (!beforeUnloadBound && typeof window !== 'undefined') {
    window.addEventListener('beforeunload', onBeforeUnload)
    beforeUnloadBound = true
  }
}

/** 注销守卫（仅当仍是注册者时生效，避免覆盖并发页面） */
export function unregisterUnsavedGuard(guard?: UnsavedGuard): void {
  if (guard && current !== guard) return
  current = null
  if (beforeUnloadBound && typeof window !== 'undefined') {
    window.removeEventListener('beforeunload', onBeforeUnload)
    beforeUnloadBound = false
  }
}

/** 是否有页面登记了未保存修改 */
export function hasUnsavedChanges(): boolean {
  return current?.hasUnsaved() ?? false
}

/** 询问离开：无守卫直接放行；有守卫交给页面弹窗处理 */
export function confirmUnsavedChanges(): Promise<boolean> {
  if (!current) return Promise.resolve(true)
  return current.confirmLeave()
}

/** 测试辅助：清空全部状态 */
export function resetUnsavedGuard(): void {
  unregisterUnsavedGuard()
}
