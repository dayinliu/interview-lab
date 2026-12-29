<script setup lang="ts">
/**
 * A9 用户管理（A12~A15）
 * - 检索：关键词 / 状态（服务端）+ 角色（A12 契约未含 role 参数，当前页过滤）
 * - 操作：启用/禁用（禁用后 U2102 拦截）、角色调整（USER/ADMIN，变更加审计）、
 *   管理员重置密码（弹窗输入，值不入日志 · 脱敏红线）
 * - 自保护：不允许对当前登录账号执行禁用 / 角色降级
 */
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Key, Search } from '@element-plus/icons-vue'
import PageHeader from '@/components/PageHeader.vue'
import EmptyState from '@/components/EmptyState.vue'
import { adminListUsers, adminResetUserPassword, adminSetUserStatus, adminSetUserRole } from '@/api/user'
import type { UserAdminVO } from '@/api/types'
import { useAuthStore } from '@/stores/auth'
import { ApiError } from '@/utils/http'
import { PASSWORD_RULE_TEXT, validateNewPassword } from '@/utils/password'

const auth = useAuthStore()

const loading = ref(false)
const rows = ref<UserAdminVO[]>([])
const total = ref(0)
const page = ref(1)
const size = ref(20)

const filters = reactive({
  keyword: '',
  status: '' as '' | 0 | 1,
  /** 角色过滤（当前页应用） */
  role: '' as '' | 'USER' | 'ADMIN',
})

const displayRows = computed<UserAdminVO[]>(() =>
  filters.role === '' ? rows.value : rows.value.filter((r) => r.role === filters.role),
)

async function load(): Promise<void> {
  loading.value = true
  try {
    const res = await adminListUsers({
      page: page.value,
      size: size.value,
      keyword: filters.keyword.trim() || undefined,
      status: filters.status === '' ? undefined : filters.status,
    })
    rows.value = res.list
    total.value = res.total
  } catch {
    /* 全局提示 */
  } finally {
    loading.value = false
  }
}

function search(): void {
  page.value = 1
  void load()
}

function resetFilters(): void {
  filters.keyword = ''
  filters.status = ''
  filters.role = ''
  search()
}

/* ---------------- 自保护 ---------------- */

function isSelf(row: UserAdminVO): boolean {
  return row.id === auth.userInfo?.id
}

/* ---------------- 状态 / 角色 / 重置密码 ---------------- */

async function toggleStatus(row: UserAdminVO): Promise<void> {
  if (isSelf(row)) {
    ElMessage.warning('不能禁用当前登录账号')
    return
  }
  const disabling = row.status === 1
  const label = disabling ? '禁用' : '启用'
  try {
    await ElMessageBox.confirm(
      `确认${label}用户「${row.username}」？${disabling ? '禁用后其登录与请求将被拒绝（U2102）。' : '启用后可正常登录。'}`,
      `${label}确认`,
      { confirmButtonText: `确认${label}`, cancelButtonText: '取消', type: 'warning' },
    )
  } catch {
    return
  }
  try {
    await adminSetUserStatus(row.id, disabling ? 0 : 1)
    ElMessage.success(`用户 ${row.username} 已${label}`)
    await load()
  } catch {
    /* 全局提示 */
  }
}

async function changeRole(row: UserAdminVO, role: 'USER' | 'ADMIN'): Promise<void> {
  if (role === row.role) return
  if (isSelf(row) && role === 'USER') {
    ElMessage.warning('不能将自己降级为 USER')
    return
  }
  try {
    await ElMessageBox.confirm(
      `确认将用户「${row.username}」角色调整为 ${role}？${role === 'ADMIN' ? '将获得管理端全部权限' : '将失去管理端权限'}（变更加审计）。`,
      '角色调整确认',
      { confirmButtonText: '确认调整', cancelButtonText: '取消', type: 'warning' },
    )
  } catch {
    return
  }
  try {
    await adminSetUserRole(row.id, role)
    ElMessage.success(`用户 ${row.username} 角色已调整为 ${role}`)
    await load()
  } catch {
    /* 全局提示 */
  }
}

const pwdDialog = reactive({ visible: false, saving: false, user: null as UserAdminVO | null, password: '', error: '' })
/** 重置密码规则与后端 AccountPolicy 一致（A15 统一 U1102 口径，校验经 utils/password） */

function openResetPwd(row: UserAdminVO): void {
  pwdDialog.user = row
  pwdDialog.password = ''
  pwdDialog.error = ''
  pwdDialog.visible = true
}

async function resetPwd(): Promise<void> {
  const u = pwdDialog.user
  if (!u) return
  const ruleError = validateNewPassword(pwdDialog.password)
  if (ruleError) {
    pwdDialog.error = ruleError
    return
  }
  pwdDialog.saving = true
  try {
    await adminResetUserPassword(u.id, pwdDialog.password, { silent: true })
    ElMessage.success(`已重置 ${u.username} 的密码（密码值不入日志）`)
    pwdDialog.visible = false
    pwdDialog.password = ''
    pwdDialog.error = ''
  } catch (err) {
    // A15 密码策略不符统一 U1102：行内提示（U1102 → 400）
    pwdDialog.error = err instanceof ApiError ? err.message : '重置失败，请检查网络后重试'
  } finally {
    pwdDialog.saving = false
  }
}

/* ---------------- 展示映射 ---------------- */

function roleTag(role: string): { label: string; tag: 'danger' | 'info' } {
  return role === 'ADMIN' ? { label: 'ADMIN', tag: 'danger' } : { label: 'USER', tag: 'info' }
}

function timeShort(t?: string): string {
  return t ? t.slice(0, 16).replace('T', ' ') : '—'
}

/* ---------------- 初始化 ---------------- */

onMounted(() => {
  void load()
})
</script>

<template>
  <div>
    <PageHeader title="用户管理" subtitle="账号检索 / 启停 / 角色 / 重置密码（A12~A15）· 迁移自 1.0 sys_user（BCrypt 原样兼容）">
      <template #actions>
        <span class="muted small">当前登录：{{ auth.nickname || auth.userInfo?.username }}（#{{ auth.userInfo?.id ?? '—' }}）</span>
      </template>
    </PageHeader>

    <div class="toolbar">
      <el-input
        v-model="filters.keyword"
        class="kw"
        placeholder="用户名 / 昵称"
        clearable
        :prefix-icon="Search"
        @keyup.enter="search"
        @clear="search"
      />
      <el-select v-model="filters.status" class="sel" clearable value-on-clear="" placeholder="全部状态" @change="search">
        <el-option :value="1" label="正常" />
        <el-option :value="0" label="禁用" />
      </el-select>
      <el-select v-model="filters.role" class="sel" placeholder="全部角色" clearable value-on-clear="" @change="search">
        <el-option value="USER" label="USER" />
        <el-option value="ADMIN" label="ADMIN" />
      </el-select>
      <el-button type="primary" plain @click="search">查询</el-button>
      <el-button text @click="resetFilters">重置</el-button>
      <span class="flex1" />
      <span class="muted small">共 {{ total }} 用户</span>
    </div>

    <div class="v2-card">
      <el-table :data="displayRows" v-loading="loading" size="small">
        <el-table-column label="ID" prop="id" width="80" />
        <el-table-column label="用户名" min-width="140" show-overflow-tooltip prop="username" />
        <el-table-column label="昵称" min-width="140" show-overflow-tooltip prop="nickname" />
        <el-table-column label="角色" width="104" align="center">
          <template #default="{ row }">
            <el-tag size="small" :type="roleTag(row.role).tag" effect="light">{{ roleTag(row.role).label }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="88" align="center">
          <template #default="{ row }">
            <el-tag size="small" :type="row.status === 1 ? 'success' : 'danger'" effect="light">
              {{ row.status === 1 ? '正常' : '禁用' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="最近登录" width="150">
          <template #default="{ row }">
            <span class="small muted mono">{{ timeShort(row.lastLoginAt) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="注册时间" width="150">
          <template #default="{ row }">
            <span class="small muted mono">{{ timeShort(row.createdAt) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="240" fixed="right">
          <template #default="{ row }">
            <el-button size="small" text :type="row.status === 1 ? 'warning' : 'success'" @click="toggleStatus(row as UserAdminVO)">
              {{ row.status === 1 ? '禁用' : '启用' }}
            </el-button>
            <el-dropdown
              trigger="click"
              @command="(cmd: 'USER' | 'ADMIN') => changeRole(row as UserAdminVO, cmd)"
            >
              <el-button size="small" text type="primary">角色</el-button>
              <template #dropdown>
                <el-dropdown-menu>
                  <el-dropdown-item command="USER" :disabled="row.role === 'USER'">调整为 USER</el-dropdown-item>
                  <el-dropdown-item command="ADMIN" :disabled="row.role === 'ADMIN'">调整为 ADMIN</el-dropdown-item>
                </el-dropdown-menu>
              </template>
            </el-dropdown>
            <el-button size="small" text type="warning" :icon="Key" @click="openResetPwd(row as UserAdminVO)">重置密码</el-button>
          </template>
        </el-table-column>
        <template #empty>
          <EmptyState description="没有符合条件的用户">
            <template #action>
              <el-button size="small" @click="resetFilters">清空筛选</el-button>
            </template>
          </EmptyState>
        </template>
      </el-table>
    </div>

    <div class="table-footer">
      <span class="muted small">禁用后登录与请求返回 U2102；角色变更加审计（A11 可查）；重置密码值不入日志（脱敏红线）。</span>
      <el-pagination
        v-model:current-page="page"
        v-model:page-size="size"
        :total="total"
        :page-sizes="[20, 50, 100]"
        layout="total, sizes, prev, pager, next, jumper"
        background
        @current-change="load"
        @size-change="search"
      />
    </div>

    <!-- 重置密码弹窗 -->
    <el-dialog
      v-model="pwdDialog.visible"
      :title="`重置密码 · ${pwdDialog.user?.username ?? ''}`"
      width="min(420px, 94vw)"
      @closed="() => { pwdDialog.password = ''; pwdDialog.error = '' }"
    >
      <el-form label-width="88px" label-position="left" @submit.prevent>
        <el-form-item label="新密码">
          <div class="pwd-field">
            <el-input
              v-model="pwdDialog.password"
              type="password"
              show-password
              autocomplete="new-password"
              placeholder="8～50 位，含字母和数字，不含空格"
              maxlength="50"
              @input="pwdDialog.error = ''"
            />
            <p v-if="pwdDialog.error" class="pwd-error" role="alert">{{ pwdDialog.error }}</p>
            <p v-else class="tiny muted">需{{ PASSWORD_RULE_TEXT }}；请线下告知用户。</p>
          </div>
        </el-form-item>
      </el-form>
      <p class="tiny muted">管理员重置为临时密码；密码明文仅在本次请求中出现，不落日志（04 §6 脱敏红线）。</p>
      <template #footer>
        <el-button @click="pwdDialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="pwdDialog.saving" :disabled="Boolean(validateNewPassword(pwdDialog.password))" @click="resetPwd">确认重置</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.toolbar {
  display: flex;
  align-items: center;
  gap: var(--v2-space-2);
  flex-wrap: wrap;
  margin-bottom: var(--v2-space-4);
}
.pwd-field {
  width: 100%;
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.pwd-error {
  margin: 0;
  font-size: var(--v2-fs-1);
  color: var(--v2-danger);
}
.kw {
  width: 220px;
}
.sel {
  width: 132px;
}
.table-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--v2-space-3);
  flex-wrap: wrap;
  margin-top: var(--v2-space-4);
}
</style>
