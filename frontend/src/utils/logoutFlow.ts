/**
 * 统一退出登录流程（用户端顶栏 / 移动抽屉 / 管理端顶栏 / 个人中心页脚共用）
 * 1) 若当前页面存在未保存修改：先询问（放弃并退出 / 继续编辑），未放行即终止；
 * 2) 退出二次确认（设计交互 2：退出单独确认，不与其他操作合并弹窗）；
 * 3) 尽力通知服务端拉黑 jti → 清理本地 → 回登录页。
 */
import { ElMessage, ElMessageBox } from 'element-plus'
import router from '@/router'
import { useAuthStore } from '@/stores/auth'
import { confirmUnsavedChanges } from '@/utils/unsavedGuard'

/** 退出前置检查：未保存修改处理 + 退出二次确认 */
async function confirmWithUnsavedCheck(): Promise<boolean> {
  const canLeave = await confirmUnsavedChanges()
  if (!canLeave) return false
  try {
    await ElMessageBox.confirm('确定退出当前账号吗？退出后需重新登录才能继续学习。', '退出登录', {
      confirmButtonText: '退出登录',
      cancelButtonText: '取消',
      type: 'warning',
    })
    return true
  } catch {
    return false
  }
}

/** 执行共用退出流程；用户取消（任一环节）时不做任何副作用 */
export async function runLogoutFlow(): Promise<void> {
  const ok = await confirmWithUnsavedCheck()
  if (!ok) return
  const auth = useAuthStore()
  await auth.logout()
  ElMessage.success('已安全退出')
  void router.push({ path: '/login' })
}
