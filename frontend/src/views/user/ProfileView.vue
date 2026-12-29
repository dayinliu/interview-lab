<script setup lang="ts">
/**
 * 个人中心（U3）——单列分组（840~960px）：
 * 顶部品牌渐变头图（圆头像 + 相机按钮 + 昵称/账号/角色 + 换头像操作）
 * → 个人资料（昵称按需编辑、学习岗位与顶栏同源 switchTo 且仅保存在此设备）
 * → 账号安全（登录密码入口 → 独立对话框）
 * → 外观（三态主题）
 * → 页脚（账号信息 / 注册日期 / 低强调退出）。
 * - 加载失败不得把缓存当作最新可编辑资料（区分 ready / stale / error）；
 * - 昵称草稿有未保存保护（路由离开 / 刷新 / 退出登录共用检查）；
 * - 头像为本地选图、裁剪、上传、恢复默认（无 URL 输入）。
 */
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { onBeforeRouteLeave } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Camera, SwitchButton } from '@element-plus/icons-vue'
import PageHeader from '@/components/PageHeader.vue'
import EmptyState from '@/components/EmptyState.vue'
import UserAvatar from '@/components/UserAvatar.vue'
import AvatarCropper from '@/components/AvatarCropper.vue'
import ChangePasswordDialog from '@/components/ChangePasswordDialog.vue'
import { useAuthStore } from '@/stores/auth'
import { useThemeStore } from '@/stores/theme'
import { usePositionStore } from '@/stores/position'
import { deleteAvatar } from '@/api/user'
import { ApiError } from '@/utils/http'
import { runLogoutFlow } from '@/utils/logoutFlow'
import { registerUnsavedGuard, unregisterUnsavedGuard, type UnsavedGuard } from '@/utils/unsavedGuard'

const auth = useAuthStore()
const theme = useThemeStore()
const positionStore = usePositionStore()

type LoadState = 'loading' | 'ready' | 'stale' | 'error'
const loadState = ref<LoadState>('loading')
const loadErrorMessage = ref('')

/* ---------- 昵称编辑（按需出现，草稿有未保存保护） ---------- */

const NICKNAME_MAX = 50
const editingNickname = ref(false)
const nicknameDraft = ref('')
const savingNickname = ref(false)
const nicknameError = ref('')
/** el-input 实例暴露 focus()；编辑触发器用原生按钮以便聚焦返回 */
const nicknameEditInput = ref<{ focus: () => void } | null>(null)
const nicknameEditBtn = ref<HTMLButtonElement | null>(null)

const savedNickname = computed(() => auth.userInfo?.nickname || '')

const nicknameDirty = computed(() => editingNickname.value && nicknameDraft.value !== savedNickname.value)
const canSubmitNickname = computed(() => {
  const v = nicknameDraft.value.trim()
  return Boolean(v) && v.length <= NICKNAME_MAX && v !== savedNickname.value && !savingNickname.value
})

function startNicknameEdit(): void {
  nicknameDraft.value = savedNickname.value
  nicknameError.value = ''
  editingNickname.value = true
  requestAnimationFrame(() => nicknameEditInput.value?.focus())
}

function cancelNicknameEdit(): void {
  editingNickname.value = false
  nicknameDraft.value = ''
  nicknameError.value = ''
  requestAnimationFrame(() => nicknameEditBtn.value?.focus()) // 关闭后返回触发控件
}

/** 保存只提交昵称；失败保留草稿可重试（PR01） */
async function saveNickname(): Promise<boolean> {
  if (savingNickname.value) return false
  const value = nicknameDraft.value.trim()
  if (!value) {
    nicknameError.value = '昵称不能为空'
    return false
  }
  if (value.length > NICKNAME_MAX) {
    nicknameError.value = `昵称长度不能超过 ${NICKNAME_MAX} 个字符`
    return false
  }
  if (value === savedNickname.value) {
    cancelNicknameEdit()
    return true
  }
  savingNickname.value = true
  nicknameError.value = ''
  try {
    await auth.updateProfile({ nickname: value })
    ElMessage.success('昵称已更新，顶栏已同步')
    editingNickname.value = false
    nicknameDraft.value = ''
    return true
  } catch (err) {
    nicknameError.value = err instanceof ApiError ? `保存失败：${err.message}` : '保存失败，请检查网络后重试'
    return false
  } finally {
    savingNickname.value = false
  }
}

/* ---------- 未保存守卫（路由离开 / 刷新 / 退出登录共用） ---------- */

const unsavedGuard: UnsavedGuard = {
  hasUnsaved: () => nicknameDirty.value,
  confirmLeave: async () => {
    if (!nicknameDirty.value) return true
    try {
      await ElMessageBox.confirm('昵称修改尚未保存，离开后将丢失。', '未保存的修改', {
        distinguishCancelAndClose: true,
        confirmButtonText: '放弃修改并离开',
        cancelButtonText: '保存并离开',
        type: 'warning',
      })
      // 确认 → 放弃修改
      cancelNicknameEdit()
      return true
    } catch (action) {
      if (action === 'cancel') {
        // 取消按钮 → 先保存，成功才放行
        return saveNickname()
      }
      return false // 关闭 / Esc → 继续编辑
    }
  },
}

watch(nicknameDirty, (dirty) => {
  if (dirty) registerUnsavedGuard(unsavedGuard)
  else unregisterUnsavedGuard(unsavedGuard)
})

onBeforeRouteLeave(async () => unsavedGuard.confirmLeave())

onMounted(() => {
  void loadProfile()
})
onBeforeUnmount(() => {
  unregisterUnsavedGuard(unsavedGuard)
})

/* ---------- 资料加载（区分最新 / 缓存 / 失败） ---------- */

async function loadProfile(): Promise<void> {
  loadState.value = 'loading'
  loadErrorMessage.value = ''
  let meError: unknown = null
  const meTask = auth.fetchMeStrict().catch((e: unknown) => {
    meError = e
    return null
  })
  const posTask = positionStore.fetchPositions().catch(() => null)
  const me = await meTask
  await posTask

  if (!auth.isLoggedIn) {
    loadState.value = 'error'
    loadErrorMessage.value = '登录状态已失效，请重新登录'
    return
  }
  if (meError !== null || !me) {
    // 拉取失败：有缓存只作展示（stale），不得进入可编辑状态（item 9）
    loadErrorMessage.value = meError instanceof ApiError ? meError.message : '未能获取最新资料'
    loadState.value = auth.userInfo ? 'stale' : 'error'
    return
  }
  loadState.value = 'ready'
}

const editable = computed(() => loadState.value === 'ready')

/* ---------- 学习岗位（与顶栏同源 switchTo，仅保存在此设备） ---------- */

const positionOptions = computed(() =>
  positionStore.positions.map((p) => ({
    code: p.code,
    label: p.status !== 1 ? `${p.name}（建设中）` : p.name,
    reserved: p.status !== 1,
  })),
)

function onPositionChange(code: string): void {
  positionStore.switchTo(code)
  if (positionStore.currentCode === code) {
    ElMessage.success('学习岗位已切换（仅保存在此设备）')
  }
}

/* ---------- 头像：本地选图裁剪上传 / 恢复默认 ---------- */

const cropperVisible = ref(false)
const removingAvatar = ref(false)
const avatarErrorText = ref('')

async function restoreDefaultAvatar(): Promise<void> {
  try {
    await ElMessageBox.confirm('恢复默认头像后，当前自定义头像将被删除，显示昵称首字。', '恢复默认头像', {
      confirmButtonText: '恢复默认',
      cancelButtonText: '取消',
      type: 'warning',
    })
  } catch {
    return // 取消不写入（AV04）
  }
  removingAvatar.value = true
  avatarErrorText.value = ''
  try {
    const me = await deleteAvatar({ silent: true })
    await auth.applyMeUpdate(me)
    ElMessage.success('已恢复默认头像')
  } catch (err) {
    avatarErrorText.value = err instanceof ApiError ? `恢复默认失败：${err.message}` : '恢复默认失败，请检查网络后重试'
    ElMessage.error(avatarErrorText.value)
  } finally {
    removingAvatar.value = false
  }
}

/* ---------- 外观主题（原有三态） ---------- */

const themeMode = computed(() => (theme.followSystem ? 'system' : theme.theme))
function setThemeMode(mode: 'light' | 'dark' | 'system'): void {
  if (mode === 'system') theme.useSystem()
  else theme.set(mode)
}

/* ---------- 账号安全 / 页脚 ---------- */

const pwdDialogVisible = ref(false)

const lastLoginText = computed(() => fmtTime(auth.userInfo?.lastLoginAt))
const createdAtText = computed(() => fmtDate(auth.userInfo?.createdAt))
const roleLabel = computed(() => (auth.userInfo?.role === 'ADMIN' ? '管理员' : '学员'))

function fmtTime(s?: string): string {
  if (!s) return '—'
  return s.replace('T', ' ').slice(0, 19)
}
function fmtDate(s?: string): string {
  if (!s) return '—'
  return fmtTime(s).slice(0, 10)
}
</script>

<template>
  <div class="profile-page">
    <PageHeader title="个人中心" />

    <!-- 加载中 -->
    <div v-if="loadState === 'loading'" class="v2-card v2-card-pad">
      <div class="v2-skeleton sk-card" />
    </div>

    <!-- 加载失败且无任何可用资料 -->
    <div v-else-if="loadState === 'error'" class="v2-card">
      <EmptyState glyph="!" :description="loadErrorMessage || '个人信息加载失败'">
        <template #action>
          <el-button type="primary" @click="loadProfile">重新加载</el-button>
        </template>
      </EmptyState>
    </div>

    <article v-else class="profile-card">
      <!-- 缓存降级提示：stale 只展示，不可编辑 -->
      <div v-if="loadState === 'stale'" class="stale-banner" role="alert">
        <span>未能获取最新资料，以下为缓存数据仅供查看：{{ loadErrorMessage }}</span>
        <el-button size="small" type="primary" plain @click="loadProfile">重试</el-button>
      </div>

      <!-- 顶部头图：品牌渐变 + 圆头像 + 昵称/账号/角色 -->
      <header class="pf-head">
        <div class="avatar-wrap">
          <UserAvatar :size="68" :alt="`${roleLabel}头像`" class="pf-avatar" />
          <button
            type="button"
            class="camera-btn"
            aria-label="更换头像"
            :disabled="!editable"
            title="更换头像"
            @click="cropperVisible = true"
          >
            <el-icon :size="14"><Camera /></el-icon>
          </button>
        </div>
        <div class="pf-id">
          <h2 class="pf-name">
            <span class="pf-name-text">{{ savedNickname || auth.userInfo?.username }}</span>
            <span class="v2-tag v2-tag-brand">{{ roleLabel }}</span>
          </h2>
          <p class="small muted pf-account">@{{ auth.userInfo?.username }}</p>
        </div>
        <div class="pf-head-actions">
          <el-button :disabled="!editable" @click="cropperVisible = true">更换头像</el-button>
          <el-button
            v-if="auth.avatar"
            :disabled="!editable || removingAvatar"
            :loading="removingAvatar"
            text
            type="danger"
            @click="restoreDefaultAvatar"
          >
            恢复默认
          </el-button>
        </div>
      </header>

      <!-- 个人资料 -->
      <section class="pf-section" aria-labelledby="pf-profile-hd">
        <h3 id="pf-profile-hd" class="pf-sec-title">个人资料</h3>

        <div class="pf-row" :class="{ 'is-editing': editingNickname }">
          <div class="pf-row-main">
            <strong>昵称</strong>
            <template v-if="!editingNickname">
              <p class="pf-row-value">{{ savedNickname }}</p>
            </template>
            <template v-else>
              <div class="nick-editor">
                <el-input
                  ref="nicknameEditInput"
                  v-model="nicknameDraft"
                  :maxlength="NICKNAME_MAX"
                  show-word-limit
                  placeholder="请输入昵称（1~50 字）"
                  :disabled="savingNickname"
                  @keyup.enter="saveNickname"
                />
                <p v-if="nicknameError" class="field-error" role="alert">{{ nicknameError }}</p>
                <p class="tiny muted">保存后仅提交昵称，头像与其他资料不受影响。</p>
              </div>
            </template>
          </div>
          <div v-if="!editingNickname" class="pf-row-action">
            <button ref="nicknameEditBtn" type="button" class="link-btn" :disabled="!editable" @click="startNicknameEdit">编辑昵称</button>
          </div>
          <div v-else class="pf-row-action">
            <el-button :disabled="savingNickname" @click="cancelNicknameEdit">取消</el-button>
            <el-button type="primary" :loading="savingNickname" :disabled="!canSubmitNickname" @click="saveNickname">保存</el-button>
          </div>
        </div>

        <div class="pf-row">
          <div class="pf-row-main">
            <strong>学习岗位</strong>
            <p class="tiny muted">与顶栏同步，仅保存在此设备</p>
          </div>
          <div class="pf-row-action pf-pos">
            <el-select
              :model-value="positionStore.currentCode"
              aria-label="学习岗位"
              class="pf-pos-select"
              @change="(code: string) => onPositionChange(code)"
            >
              <el-option v-for="p in positionOptions" :key="p.code" :value="p.code" :label="p.label" :disabled="p.reserved" />
            </el-select>
          </div>
        </div>
      </section>

      <!-- 账号安全 -->
      <section class="pf-section" aria-labelledby="pf-security-hd">
        <h3 id="pf-security-hd" class="pf-sec-title">账号安全</h3>
        <div class="pf-row">
          <div class="pf-row-main">
            <strong>登录密码</strong>
            <p class="pf-row-value">最近登录：{{ lastLoginText }}</p>
          </div>
          <div class="pf-row-action">
            <el-button :disabled="!editable" @click="pwdDialogVisible = true">修改密码</el-button>
          </div>
        </div>
      </section>

      <!-- 外观 -->
      <section class="pf-section" aria-labelledby="pf-theme-hd">
        <h3 id="pf-theme-hd" class="pf-sec-title">界面主题</h3>
        <div class="pf-row">
          <div class="pf-row-main">
            <p class="pf-row-value">正在使用{{ theme.isDark ? '深色' : '浅色' }}模式{{ theme.followSystem ? '（跟随系统）' : '' }}</p>
          </div>
          <nav class="pf-row-action theme-nav" aria-label="界面主题">
            <button type="button" :aria-pressed="themeMode === 'light'" :class="{ active: themeMode === 'light' }" @click="setThemeMode('light')">浅色</button>
            <button type="button" :aria-pressed="themeMode === 'dark'" :class="{ active: themeMode === 'dark' }" @click="setThemeMode('dark')">深色</button>
            <button type="button" :aria-pressed="themeMode === 'system'" :class="{ active: themeMode === 'system' }" @click="setThemeMode('system')">跟随系统</button>
          </nav>
        </div>
      </section>

      <!-- 页脚：账号信息 + 低强调退出 -->
      <footer class="pf-footer">
        <span class="tiny muted">用户 ID：{{ auth.userInfo?.id ?? '—' }} · 加入于 {{ createdAtText }}</span>
        <button type="button" class="logout-link" :disabled="removingAvatar" @click="runLogoutFlow">
          <el-icon :size="13"><SwitchButton /></el-icon>
          退出登录
        </button>
      </footer>
    </article>

    <!-- 头像裁剪上传 -->
    <AvatarCropper v-model="cropperVisible" />

    <!-- 修改密码 -->
    <ChangePasswordDialog v-model="pwdDialogVisible" />
  </div>
</template>

<style scoped>
.sk-card { height: 420px; }

.profile-page {
  max-width: 960px;
  margin: 0 auto;
}

/* 缓存降级横幅 */
.stale-banner {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--v2-space-3);
  margin-bottom: var(--v2-space-4);
  padding: var(--v2-space-3) var(--v2-space-4);
  border: 1px solid color-mix(in srgb, var(--v2-warning) 45%, var(--v2-border-1));
  background: var(--v2-warning-weak);
  border-radius: var(--v2-radius-md);
  font-size: var(--v2-fs-2);
  color: var(--v2-text-1);
  flex-wrap: wrap;
}

/* 卡片 */
.profile-card {
  background: var(--v2-bg-card);
  border: 1px solid var(--v2-border-2);
  border-radius: var(--v2-radius-lg);
  overflow: hidden;
}

/* 顶部头图 */
.pf-head {
  position: relative;
  isolation: isolate;
  display: flex;
  align-items: center;
  gap: var(--v2-space-4);
  padding: var(--v2-space-6);
  background: linear-gradient(105deg, var(--v2-brand-weak), var(--v2-bg-subtle));
  overflow: hidden;
}
.pf-head::after {
  content: '';
  position: absolute;
  inset: 0 0 0 52%;
  background: repeating-radial-gradient(ellipse 150px 80px at 92% -10%, transparent 0 10px, var(--v2-brand) 11px, transparent 12px 17px);
  opacity: 0.14;
  z-index: -1;
  pointer-events: none;
}

.avatar-wrap {
  position: relative;
  flex-shrink: 0;
}
.pf-avatar {
  box-shadow: 0 0 0 4px var(--v2-bg-card);
}
.camera-btn {
  position: absolute;
  right: -2px;
  bottom: -2px;
  width: 26px;
  height: 26px;
  border-radius: var(--v2-radius-full);
  border: none;
  background: var(--v2-bg-card);
  color: var(--v2-text-1);
  box-shadow: var(--v2-shadow-sm);
  display: grid;
  place-items: center;
  cursor: pointer;
}
.camera-btn:hover:not(:disabled) {
  color: var(--v2-brand);
  box-shadow: var(--v2-shadow-md);
}
.camera-btn:focus-visible {
  outline: 2px solid var(--v2-brand);
  outline-offset: 2px;
}
.camera-btn:disabled {
  cursor: not-allowed;
  opacity: 0.6;
}

.pf-id {
  flex: 1;
  min-width: 0;
}
.pf-name {
  display: flex;
  align-items: center;
  gap: var(--v2-space-2);
  margin: 0;
  font-size: var(--v2-fs-6);
  line-height: var(--v2-lh-tight);
  color: var(--v2-text-1);
}
.pf-name-text {
  overflow-wrap: anywhere; /* 长昵称可断行 */
  min-width: 0;
}
.pf-account {
  margin: 4px 0 0;
  overflow-wrap: anywhere;
}

.pf-head-actions {
  display: flex;
  align-items: center;
  gap: var(--v2-space-2);
  flex-shrink: 0;
}

/* 分组区块：左标题右操作行 */
.pf-section {
  padding: var(--v2-space-4) var(--v2-space-6) var(--v2-space-2);
}
.pf-section + .pf-section {
  border-top: 1px solid var(--v2-border-2);
}
.pf-sec-title {
  margin: 0 0 var(--v2-space-2);
  font-size: var(--v2-fs-4);
  color: var(--v2-text-1);
}

.pf-row {
  display: flex;
  align-items: center;
  gap: var(--v2-space-4);
  min-height: 64px;
  padding: var(--v2-space-3) 0;
}
.pf-row + .pf-row {
  border-top: 1px solid var(--v2-border-2);
}
.pf-row-main {
  flex: 1;
  min-width: 0;
}
.pf-row-main strong {
  font-weight: 600;
  color: var(--v2-text-1);
}
.pf-row-value {
  margin: 3px 0 0;
  font-size: var(--v2-fs-2);
  color: var(--v2-text-2);
  overflow-wrap: anywhere;
}
.pf-row-action {
  display: flex;
  align-items: center;
  gap: var(--v2-space-2);
  flex-shrink: 0;
}

.link-btn {
  border: none;
  background: transparent;
  color: var(--v2-brand);
  font-size: var(--v2-fs-2);
  padding: 6px 10px;
  border-radius: var(--v2-radius-sm);
  cursor: pointer;
  white-space: nowrap;
}
.link-btn:hover:not(:disabled) {
  background: var(--v2-brand-weak);
}
.link-btn:focus-visible {
  outline: 2px solid var(--v2-brand);
  outline-offset: 1px;
}
.link-btn:disabled {
  color: var(--v2-text-4);
  cursor: not-allowed;
}

/* 昵称编辑器 */
.nick-editor {
  margin-top: var(--v2-space-2);
  max-width: 420px;
  display: flex;
  flex-direction: column;
  gap: var(--v2-space-2);
}
.field-error {
  margin: 0;
  font-size: var(--v2-fs-1);
  color: var(--v2-danger);
}

/* 岗位 */
.pf-pos-select {
  width: 180px;
}

/* 主题三态 */
.theme-nav {
  display: flex;
  gap: 2px;
  padding: 4px;
  background: var(--v2-bg-subtle);
  border-radius: var(--v2-radius-md);
}
.theme-nav button {
  border: none;
  background: transparent;
  color: var(--v2-text-2);
  font-size: var(--v2-fs-2);
  padding: 6px 12px;
  border-radius: var(--v2-radius-sm);
  cursor: pointer;
  white-space: nowrap;
}
.theme-nav button:hover {
  color: var(--v2-text-1);
}
.theme-nav button.active {
  background: var(--v2-bg-card);
  color: var(--v2-brand);
  font-weight: 600;
  box-shadow: var(--v2-shadow-sm);
}
.theme-nav button:focus-visible {
  outline: 2px solid var(--v2-brand);
  outline-offset: 1px;
}

/* 页脚 */
.pf-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--v2-space-3);
  flex-wrap: wrap;
  padding: var(--v2-space-3) var(--v2-space-6) var(--v2-space-4);
  border-top: 1px solid var(--v2-border-2);
  background: var(--v2-bg-subtle);
}
.logout-link {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  border: none;
  background: transparent;
  color: var(--v2-danger);
  font-size: var(--v2-fs-2);
  padding: 6px 8px;
  border-radius: var(--v2-radius-sm);
  cursor: pointer;
}
.logout-link:hover {
  background: var(--v2-danger-weak);
}
.logout-link:focus-visible {
  outline: 2px solid var(--v2-brand);
  outline-offset: 1px;
}

/* 390px 自动堆叠 */
@media (max-width: 530px) {
  .pf-head {
    display: grid;
    grid-template-columns: auto minmax(0, 1fr) auto;
    gap: var(--v2-space-3);
    padding: var(--v2-space-4);
  }
  .pf-head-actions {
    flex-direction: column;
    gap: 4px;
  }
  .pf-head-actions .el-button + .el-button {
    margin-left: 0;
  }
  .pf-name {
    flex-wrap: wrap;
    gap: 4px;
  }
  .pf-account {
    font-size: var(--v2-fs-1);
  }
  .pf-section {
    padding: var(--v2-space-3) var(--v2-space-4) var(--v2-space-1);
  }
  .pf-sec-title {
    margin-bottom: 0;
  }
  .pf-row {
    padding-block: var(--v2-space-2);
  }
  .pf-row:has(.theme-nav) .pf-row-main {
    display: none;
  }
  .pf-row.is-editing, .pf-row:has(.pf-pos, .theme-nav) {
    flex-direction: column;
    align-items: stretch;
    gap: var(--v2-space-2);
  }
  .pf-row-action {
    justify-content: flex-end;
  }
  .pf-pos {
    justify-content: stretch;
  }
  .pf-pos-select {
    width: 100%;
  }
  .theme-nav {
    width: 100%;
  }
  .theme-nav button {
    flex: 1;
    padding: 8px 6px;
  }
  .pf-footer {
    padding: var(--v2-space-3) var(--v2-space-4) var(--v2-space-4);
  }
  .pf-name {
    font-size: var(--v2-fs-5);
  }
}
</style>
