<script setup lang="ts">
/**
 * 管理端布局壳（A1~A11）：左侧可折叠侧边栏 + 顶栏（面包屑/返回用户端/主题/管理员信息）+ 高密度主内容区
 * 折叠状态持久化 localStorage['v2-admin-collapsed']。
 */
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { Back, CaretBottom, Expand, Fold } from '@element-plus/icons-vue'
import ThemeToggle from '@/components/ThemeToggle.vue'
import UserAvatar from '@/components/UserAvatar.vue'
import { useAuthStore } from '@/stores/auth'
import { runLogoutFlow } from '@/utils/logoutFlow'

const route = useRoute()
const auth = useAuthStore()

const COLLAPSE_KEY = 'v2-admin-collapsed'
const collapsed = ref(false)
const mobileDrawer = ref(false)

watch(
  () => route.fullPath,
  () => {
    mobileDrawer.value = false
  },
)

onMounted(() => {
  try {
    collapsed.value = localStorage.getItem(COLLAPSE_KEY) === '1'
  } catch {
    collapsed.value = false
  }
})

function toggleCollapse(): void {
  collapsed.value = !collapsed.value
  try {
    localStorage.setItem(COLLAPSE_KEY, collapsed.value ? '1' : '0')
  } catch {
    /* 忽略 */
  }
}

/** 侧边栏导航分组（A1~A11 全量） */
interface AdminMenuItem {
  path: string
  label: string
  tag: string
  exact?: boolean
}
interface AdminMenuGroup {
  label: string
  items: AdminMenuItem[]
}

const MENU_GROUPS: AdminMenuGroup[] = [
  {
    label: '运营',
    items: [{ path: '/admin/dashboard', label: '驾驶舱', tag: 'A1' }],
  },
  {
    label: '题库运营',
    items: [
      { path: '/admin/questions', label: '题目管理', tag: 'A2' },
      { path: '/admin/questions/editor', label: '题目编辑器', tag: 'A3', exact: true },
      { path: '/admin/import', label: '批量导入', tag: 'A4' },
      { path: '/admin/qc', label: '质检工作台', tag: 'A5' },
      { path: '/admin/taxonomy', label: '体系管理', tag: 'A6' },
      { path: '/admin/routes', label: '路线与题单', tag: 'A7' },
    ],
  },
  {
    label: '考试与用户',
    items: [
      { path: '/admin/exams', label: '试卷管理', tag: 'A8' },
      { path: '/admin/users', label: '用户管理', tag: 'A9' },
    ],
  },
  {
    label: '系统',
    items: [
      { path: '/admin/settings', label: '系统设置', tag: 'A10' },
      { path: '/admin/audit', label: '审计日志', tag: 'A11' },
    ],
  },
]

const breadcrumb = computed(() => {
  const parts: string[] = ['管理端']
  const item = MENU_GROUPS.flatMap((g) => g.items).find((i) =>
    i.exact ? route.path === i.path : route.path.startsWith(i.path),
  )
  if (item) parts.push(item.label)
  else parts.push(route.meta.title ?? '')
  return parts
})

function isActive(path: string, exact?: boolean): boolean {
  if (exact) return route.path === path
  return route.path === path || route.path.startsWith(`${path}/`)
}

function onLogout(): void {
  // 共用退出流程：未保存检查 → 二次确认 → 登出（与用户端一致）
  void runLogoutFlow()
}
</script>

<template>
  <div class="admin-shell">
    <!-- 侧边栏 -->
    <aside class="sidenav" :class="{ collapsed }">
      <RouterLink to="/admin/dashboard" class="sidenav-brand">
        <span class="logo" aria-hidden="true">管</span>
        <span v-if="!collapsed" class="brand-text">管理控制台</span>
      </RouterLink>

      <nav class="sidenav-nav" aria-label="管理端导航">
        <template v-for="group in MENU_GROUPS" :key="group.label">
          <div v-if="!collapsed" class="grp">{{ group.label }}</div>
          <div v-else class="grp-divider" />
          <RouterLink
            v-for="item in group.items"
            :key="item.path"
            :to="item.path"
            :class="{ active: isActive(item.path, item.exact) }"
            :title="item.label"
          >
            <span class="item-label">{{ item.label }}</span>
            <span v-if="!collapsed" class="v2-tag item-tag">{{ item.tag }}</span>
          </RouterLink>
        </template>
      </nav>

      <button type="button" class="collapse-btn" :aria-label="collapsed ? '展开侧边栏' : '折叠侧边栏'" @click="toggleCollapse">
        <el-icon :size="16"><Expand v-if="collapsed" /><Fold v-else /></el-icon>
        <span v-if="!collapsed" class="small">折叠侧边栏</span>
      </button>
    </aside>

    <!-- 右侧：顶栏 + 主内容 -->
    <div class="admin-right">
      <header class="admin-topbar">
        <div class="topbar-left">
          <button type="button" class="mobile-menu-btn" aria-label="打开管理端菜单" @click="mobileDrawer = true">
            <span aria-hidden="true">☰</span>
          </button>
          <div class="crumb" aria-label="面包屑">
            <template v-for="(c, i) in breadcrumb" :key="`${c}-${i}`">
              <RouterLink v-if="i === 0" to="/" class="crumb-root">{{ c }}</RouterLink>
              <span v-else class="crumb-item">{{ c }}</span>
              <span v-if="i < breadcrumb.length - 1" class="crumb-sep">/</span>
            </template>
          </div>
        </div>

        <div class="topbar-right">
          <RouterLink to="/" class="back-user">
            <el-icon :size="14"><Back /></el-icon>
            <span class="hide-sm">返回用户端</span>
          </RouterLink>
          <ThemeToggle />
          <el-dropdown trigger="click" @command="(cmd: string) => cmd === 'logout' && onLogout()">
            <button type="button" class="user-chip" aria-label="管理员菜单">
              <UserAvatar :size="28" alt="当前管理员头像" />
              <span class="user-name hide-sm">{{ auth.nickname || '管理员' }}</span>
              <el-icon class="tiny muted"><CaretBottom /></el-icon>
            </button>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item disabled>ADMIN</el-dropdown-item>
                <el-dropdown-item command="logout" divided>退出登录</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </div>
      </header>

      <!-- 高密度主内容区 -->
      <main class="admin-main v2-container">
        <RouterView />
      </main>
    </div>

    <!-- 移动端侧边栏抽屉（≤767px） -->
    <el-drawer v-model="mobileDrawer" direction="ltr" size="248px" :with-header="false">
      <div class="mobile-drawer-body">
        <RouterLink to="/admin/dashboard" class="sidenav-brand">
          <span class="logo" aria-hidden="true">管</span>
          <span class="brand-text">管理控制台</span>
        </RouterLink>
        <nav class="sidenav-nav mobile-drawer-nav" aria-label="管理端移动端导航">
          <template v-for="group in MENU_GROUPS" :key="group.label">
            <div class="grp">{{ group.label }}</div>
            <RouterLink
              v-for="item in group.items"
              :key="item.path"
              :to="item.path"
              :class="{ active: isActive(item.path, item.exact) }"
              @click="mobileDrawer = false"
            >
              <span class="item-label">{{ item.label }}</span>
              <span class="v2-tag item-tag">{{ item.tag }}</span>
            </RouterLink>
          </template>
        </nav>
      </div>
    </el-drawer>
  </div>
</template>

<style scoped>
.admin-shell {
  display: flex;
  min-height: 100vh;
  background: var(--v2-bg-page);
}

.sidenav {
  width: 220px;
  flex-shrink: 0;
  display: flex;
  flex-direction: column;
  background: var(--v2-bg-card);
  border-right: 1px solid var(--v2-border-2);
  position: sticky;
  top: 0;
  height: 100vh;
  overflow-y: auto;
  transition: width 0.18s ease;
}
.sidenav.collapsed {
  width: 64px;
}

.sidenav-brand {
  display: flex;
  align-items: center;
  gap: var(--v2-space-2);
  padding: var(--v2-space-4) var(--v2-space-4);
  border-bottom: 1px solid var(--v2-border-2);
  font-weight: 700;
  color: var(--v2-text-1);
  white-space: nowrap;
}
.sidenav-brand .logo {
  width: 28px;
  height: 28px;
  border-radius: var(--v2-radius-sm);
  background: var(--v2-brand);
  color: var(--v2-on-brand);
  display: grid;
  place-items: center;
  font-size: 15px;
  font-weight: 800;
  flex-shrink: 0;
}
.brand-text {
  font-size: var(--v2-fs-3);
}

.sidenav-nav {
  flex: 1;
  padding: var(--v2-space-3) var(--v2-space-2);
}
.sidenav-nav a {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--v2-space-2);
  padding: 8px 12px;
  border-radius: var(--v2-radius-sm);
  color: var(--v2-text-2);
  margin-bottom: 2px;
  font-size: var(--v2-fs-3);
  white-space: nowrap;
}
.sidenav-nav a:hover {
  background: var(--v2-bg-subtle);
  color: var(--v2-text-1);
}
.sidenav-nav a.active {
  background: var(--v2-brand-weak);
  color: var(--v2-brand);
  font-weight: 600;
}
.sidenav.collapsed .sidenav-nav a {
  justify-content: center;
  padding: 8px 0;
}
.sidenav.collapsed .item-label {
  display: none;
}
.item-tag {
  flex-shrink: 0;
}
.grp {
  font-size: var(--v2-fs-1);
  color: var(--v2-text-4);
  padding: var(--v2-space-3) 12px var(--v2-space-1);
  text-transform: uppercase;
  letter-spacing: 0.05em;
}
.grp-divider {
  border-top: 1px solid var(--v2-border-2);
  margin: var(--v2-space-2) var(--v2-space-2);
}

.collapse-btn {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: var(--v2-space-2);
  margin: var(--v2-space-2) var(--v2-space-3) var(--v2-space-4);
  padding: 7px 0;
  border: 1px solid var(--v2-border-2);
  border-radius: var(--v2-radius-sm);
  background: var(--v2-bg-card);
  color: var(--v2-text-3);
  cursor: pointer;
}
.collapse-btn:hover {
  color: var(--v2-brand);
  border-color: var(--v2-brand);
}

.admin-right {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
}

.admin-topbar {
  position: sticky;
  top: 0;
  z-index: var(--v2-z-nav);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--v2-space-4);
  height: var(--v2-topbar-h);
  padding: 0 var(--v2-page-pad);
  background: var(--v2-bg-card);
  border-bottom: 1px solid var(--v2-border-2);
}
.topbar-left {
  display: flex;
  align-items: center;
  gap: var(--v2-space-2);
  min-width: 0;
}
.mobile-menu-btn {
  display: none;
  border: 1px solid var(--v2-border-2);
  background: var(--v2-bg-card);
  color: var(--v2-text-2);
  border-radius: var(--v2-radius-sm);
  width: 34px;
  height: 34px;
  align-items: center;
  justify-content: center;
  font-size: var(--v2-fs-4);
  cursor: pointer;
  flex-shrink: 0;
}
.mobile-drawer-body {
  display: flex;
  flex-direction: column;
  height: 100%;
}
.mobile-drawer-nav a {
  display: flex !important;
  align-items: center !important;
  justify-content: space-between !important;
  padding: 8px 12px !important;
}
@media (max-width: 767px) {
  .sidenav {
    display: none;
  }
  .mobile-menu-btn {
    display: inline-flex;
  }
  .admin-topbar {
    padding: 0 var(--v2-space-3);
    gap: var(--v2-space-2);
  }
}
.crumb {
  display: flex;
  align-items: center;
  gap: var(--v2-space-2);
  font-size: var(--v2-fs-2);
  color: var(--v2-text-3);
  min-width: 0;
}
.crumb-root {
  color: var(--v2-brand);
}
.crumb-item {
  color: var(--v2-text-1);
}
.crumb-sep {
  color: var(--v2-text-4);
}

.topbar-right {
  display: flex;
  align-items: center;
  gap: var(--v2-space-3);
}
.back-user {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: var(--v2-fs-2);
  color: var(--v2-text-2);
  border: 1px solid var(--v2-border-2);
  border-radius: var(--v2-radius-sm);
  padding: 5px 10px;
}
.back-user:hover {
  color: var(--v2-brand);
  border-color: var(--v2-brand);
}
.user-chip {
  display: flex;
  align-items: center;
  gap: var(--v2-space-2);
  border: none;
  background: transparent;
  border-radius: var(--v2-radius-full);
  padding: 3px 8px 3px 3px;
  cursor: pointer;
  color: var(--v2-text-2);
}
.user-chip:hover {
  background: var(--v2-bg-subtle);
}
.user-name {
  max-width: 96px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

/* 高密度主内容区：admin 用更紧凑的垂直节奏 */
.admin-main {
  flex: 1;
  width: 100%;
  padding-top: var(--v2-space-5);
  padding-bottom: var(--v2-space-8);
}
</style>
