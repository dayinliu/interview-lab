<script setup lang="ts">
/**
 * 用户端布局壳：顶部固定导航 + 移动端抽屉/底部导航 + 流式宽屏主内容区
 * - 1366/1440/1920 充分利用宽度（03 §6.5：fluid 容器，≥1920 上限 1560）
 * - 岗位切换器：java/frontend 可选，test/ops 灰态「建设中」（01 §2）
 * - 全局搜索入口 → /bank?q=
 */
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { CaretBottom, Search, SwitchButton, User as UserIcon } from '@element-plus/icons-vue'
import ThemeToggle from '@/components/ThemeToggle.vue'
import UserAvatar from '@/components/UserAvatar.vue'
import { useAuthStore } from '@/stores/auth'
import { usePositionStore } from '@/stores/position'
import { runLogoutFlow } from '@/utils/logoutFlow'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const positionStore = usePositionStore()

const searchKeyword = ref('')
const mobileDrawer = ref(false)

const NAV_ITEMS = [
  { path: '/', label: '工作台' },
  { path: '/bank', label: '题库' },
  { path: '/drill', label: '刷题' },
  { path: '/review', label: '复习' },
  { path: '/routes', label: '路线' },
  { path: '/exam', label: '考试' },
  { path: '/ai', label: 'AI 助教' },
  { path: '/interview', label: '面试' },
]

const BOTTOM_NAV_ITEMS = NAV_ITEMS.filter((i) => ['/', '/bank', '/review', '/exam', '/ai'].includes(i.path))

const activePath = computed(() => {
  const p = route.path
  if (p === '/') return '/'
  const hit = NAV_ITEMS.find((i) => i.path !== '/' && p.startsWith(i.path))
  return hit?.path ?? ''
})

const positionOptions = computed(() =>
  positionStore.positions.map((p) => ({
    code: p.code,
    name: p.name,
    reserved: p.status !== 1,
    label: p.status !== 1 ? `${p.name}（建设中）` : p.name,
  })),
)

onMounted(() => {
  void positionStore.fetchPositions()
})

// 移动端路由跳转后收起抽屉
watch(
  () => route.fullPath,
  () => {
    mobileDrawer.value = false
  },
)

function onSearch(): void {
  const q = searchKeyword.value.trim()
  if (!q) return
  mobileDrawer.value = false
  router.push({ path: '/bank', query: { q } })
}

function onLogout(): void {
  // 共用退出流程：未保存检查 → 二次确认 → 登出（顶栏 / 抽屉 / 个人中心一致）
  void runLogoutFlow()
}

function handleUserCommand(cmd: string): void {
  if (cmd === 'profile') void router.push('/profile')
  else if (cmd === 'admin') void router.push('/admin/dashboard')
  else if (cmd === 'logout') onLogout()
}
</script>

<template>
  <div class="user-shell">
    <!-- 顶部固定导航 -->
    <header class="topbar">
      <div class="topbar-inner v2-container">
        <RouterLink to="/" class="brand" aria-label="回到工作台">
          <span class="logo" aria-hidden="true">面</span>
          <span class="brand-name hide-sm">面试修炼场</span>
        </RouterLink>

        <!-- 岗位切换器 -->
        <el-select
          class="position-select"
          :model-value="positionStore.currentCode"
          size="default"
          aria-label="切换岗位"
          @change="(code: string) => positionStore.switchTo(code)"
        >
          <template #prefix>
            <span class="tiny muted">岗位</span>
          </template>
          <el-option
            v-for="p in positionOptions"
            :key="p.code"
            :value="p.code"
            :label="p.label"
            :disabled="p.reserved"
          />
        </el-select>

        <!-- 主导航 -->
        <nav class="nav-links" aria-label="主导航">
          <RouterLink
            v-for="item in NAV_ITEMS"
            :key="item.path"
            :to="item.path"
            :class="{ active: activePath === item.path }"
          >
            {{ item.label }}
          </RouterLink>
        </nav>

        <!-- 全局搜索入口 -->
        <div class="search-box">
          <el-icon class="search-icon"><Search /></el-icon>
          <input
            v-model="searchKeyword"
            class="search-input"
            type="search"
            placeholder="搜索题目 / 知识点…"
            aria-label="全局搜索"
            @keyup.enter="onSearch"
          />
        </div>

        <div class="topbar-right">
          <ThemeToggle />

          <!-- 用户菜单 -->
          <el-dropdown v-if="auth.isLoggedIn" trigger="click" @command="(cmd: string) => handleUserCommand(cmd)">
            <button type="button" class="user-chip" aria-label="用户菜单">
              <UserAvatar :size="28" alt="当前用户头像" />
              <span class="user-name hide-sm">{{ auth.nickname }}</span>
              <el-icon class="tiny muted"><CaretBottom /></el-icon>
            </button>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item command="profile">
                  <el-icon><UserIcon /></el-icon>个人资料
                </el-dropdown-item>
                <el-dropdown-item v-if="auth.isAdmin" command="admin" divided>管理端控制台</el-dropdown-item>
                <el-dropdown-item command="logout" divided>
                  <el-icon><SwitchButton /></el-icon>退出登录
                </el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
          <RouterLink v-else to="/login">
            <el-button type="primary" size="small">登录 / 注册</el-button>
          </RouterLink>

          <!-- 平板/移动端菜单按钮（≤1365px 均可点击打开抽屉） -->
          <button type="button" class="menu-toggle" aria-label="打开菜单" @click="mobileDrawer = true">
            <span class="menu-bars" aria-hidden="true">☰</span>
          </button>
        </div>
      </div>
    </header>

    <!-- 流式主内容区 -->
    <main class="user-main v2-container">
      <RouterView />
    </main>

    <footer class="user-footer hide-xs">
      <span class="tiny muted">面试修炼场 v2.0 · 精品题库 × 科学复习 × AI 模拟面试</span>
    </footer>

    <!-- 移动端抽屉菜单 -->
    <el-drawer v-model="mobileDrawer" direction="ltr" size="78%" :with-header="false" class="mobile-drawer">
      <div class="drawer-body">
        <RouterLink to="/" class="drawer-brand">面试修炼场</RouterLink>
        <el-select
          class="position-select drawer-position"
          :model-value="positionStore.currentCode"
          @change="(code: string) => positionStore.switchTo(code)"
        >
          <el-option
            v-for="p in positionOptions"
            :key="p.code"
            :value="p.code"
            :label="p.label"
            :disabled="p.reserved"
          />
        </el-select>
        <div class="drawer-search">
          <el-input v-model="searchKeyword" placeholder="搜索题目 / 知识点…" clearable @keyup.enter="onSearch">
            <template #append>
              <el-button @click="onSearch">搜索</el-button>
            </template>
          </el-input>
        </div>
        <nav class="drawer-nav" aria-label="移动端导航">
          <RouterLink v-for="item in NAV_ITEMS" :key="item.path" :to="item.path" :class="{ active: activePath === item.path }">
            {{ item.label }}
          </RouterLink>
        </nav>
        <div class="drawer-foot">
          <ThemeToggle />
          <el-button v-if="auth.isLoggedIn" size="small" @click="onLogout">退出登录</el-button>
          <el-button v-else type="primary" size="small" @click="router.push('/login')">登录 / 注册</el-button>
        </div>
      </div>
    </el-drawer>

    <!-- 移动端底部导航 -->
    <nav class="bottom-nav" aria-label="底部导航">
      <RouterLink v-for="item in BOTTOM_NAV_ITEMS" :key="item.path" :to="item.path" :class="{ active: activePath === item.path }">
        {{ item.label }}
      </RouterLink>
    </nav>
  </div>
</template>

<style scoped>
.user-shell {
  min-height: 100vh;
  display: flex;
  flex-direction: column;
}

.topbar {
  position: sticky;
  top: 0;
  z-index: var(--v2-z-nav);
  background: var(--v2-bg-card);
  border-bottom: 1px solid var(--v2-border-2);
}
.topbar-inner {
  display: flex;
  align-items: center;
  gap: var(--v2-space-5);
  height: var(--v2-topbar-h);
}

.brand {
  display: flex;
  align-items: center;
  gap: var(--v2-space-2);
  font-size: var(--v2-fs-4);
  font-weight: 700;
  color: var(--v2-text-1);
  white-space: nowrap;
}
.brand .logo {
  width: 28px;
  height: 28px;
  border-radius: var(--v2-radius-sm);
  background: var(--v2-brand);
  color: var(--v2-on-brand);
  display: grid;
  place-items: center;
  font-size: 15px;
  font-weight: 800;
}

.position-select {
  width: 150px;
  flex-shrink: 0;
}
.drawer-position {
  width: 100%;
}

.nav-links {
  display: flex;
  gap: var(--v2-space-1);
  flex: 1;
  min-width: 0;
}
.nav-links a {
  padding: 6px 12px;
  border-radius: var(--v2-radius-sm);
  color: var(--v2-text-2);
  font-size: var(--v2-fs-3);
  white-space: nowrap;
}
.nav-links a:hover {
  background: var(--v2-bg-subtle);
  color: var(--v2-text-1);
}
.nav-links a.active {
  background: var(--v2-brand-weak);
  color: var(--v2-brand);
  font-weight: 600;
}
@media (max-width: 1365px) {
  .nav-links {
    display: none;
  }
  .topbar-inner {
    gap: var(--v2-space-3);
  }
  .position-select {
    width: 124px;
  }
  .topbar .position-select :deep(.el-select__prefix) {
    display: none;
  }
}

.search-box {
  position: relative;
  width: 220px;
  flex-shrink: 0;
}
@media (min-width: 768px) and (max-width: 1365px) {
  .search-box {
    width: 160px;
  }
}
.search-icon {
  position: absolute;
  left: 10px;
  top: 50%;
  transform: translateY(-50%);
  color: var(--v2-text-3);
  font-size: 14px;
}
.search-input {
  width: 100%;
  height: 32px;
  border: 1px solid var(--v2-border-1);
  border-radius: var(--v2-radius-full);
  background: var(--v2-bg-sunken);
  color: var(--v2-text-1);
  padding: 0 12px 0 32px;
  font-size: var(--v2-fs-2);
  outline: none;
  transition: all 0.15s ease;
}
.search-input:focus {
  border-color: var(--v2-brand);
  background: var(--v2-bg-card);
  box-shadow: 0 0 0 2px var(--v2-brand-weak);
}
.search-input::placeholder {
  color: var(--v2-text-4);
}

.topbar-right {
  display: flex;
  margin-left: auto;
  align-items: center;
  gap: var(--v2-space-3);
  flex-shrink: 0;
}
.user-chip {
  display: flex;
  align-items: center;
  gap: var(--v2-space-2);
  border: 1px solid transparent;
  background: transparent;
  border-radius: var(--v2-radius-full);
  padding: 3px 8px 3px 3px;
  cursor: pointer;
  color: var(--v2-text-2);
}
.user-chip:hover {
  background: var(--v2-bg-subtle);
  color: var(--v2-text-1);
}
.user-name {
  max-width: 96px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.menu-toggle {
  border: 1px solid var(--v2-border-2);
  background: var(--v2-bg-card);
  color: var(--v2-text-2);
  border-radius: var(--v2-radius-sm);
  width: 34px;
  height: 34px;
  display: none;
  align-items: center;
  justify-content: center;
  cursor: pointer;
  flex-shrink: 0;
}
@media (max-width: 1365px) {
  .menu-toggle {
    display: inline-flex;
  }
}
@media (max-width: 767px) {
  .search-box {
    display: none;
  }
  .topbar-inner {
    gap: var(--v2-space-2);
  }
  .topbar-right {
    gap: var(--v2-space-2);
  }
}
.menu-bars {
  font-size: var(--v2-fs-4);
  line-height: 1;
}

.user-main {
  flex: 1;
  padding-top: var(--v2-space-6);
  padding-bottom: var(--v2-space-8);
  width: 100%;
}
@media (max-width: 767px) {
  .user-main {
    padding-bottom: 72px; /* 底部导航让位 */
  }
}

.user-footer {
  padding: var(--v2-space-4) 0;
  text-align: center;
  border-top: 1px solid var(--v2-border-2);
}

.drawer-body {
  display: flex;
  flex-direction: column;
  gap: var(--v2-space-4);
  height: 100%;
}
.drawer-brand {
  font-size: var(--v2-fs-5);
  font-weight: 700;
  color: var(--v2-text-1);
}
.drawer-nav {
  display: flex;
  flex-direction: column;
  gap: 2px;
  flex: 1;
}
.drawer-nav a {
  padding: 10px 12px;
  border-radius: var(--v2-radius-sm);
  color: var(--v2-text-2);
}
.drawer-nav a.active {
  background: var(--v2-brand-weak);
  color: var(--v2-brand);
  font-weight: 600;
}
.drawer-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  border-top: 1px solid var(--v2-border-2);
  padding-top: var(--v2-space-4);
}

.bottom-nav {
  display: none;
  flex-direction: row;
  align-items: center;
  position: fixed;
  bottom: 0;
  left: 0;
  right: 0;
  z-index: var(--v2-z-nav);
  background: var(--v2-bg-card);
  border-top: 1px solid var(--v2-border-2);
  padding: 6px 8px calc(6px + env(safe-area-inset-bottom, 0px));
}
@media (max-width: 767px) {
  .bottom-nav {
    display: flex;
  }
}
.bottom-nav a {
  flex: 1;
  display: grid;
  place-items: center;
  font-size: var(--v2-fs-1);
  color: var(--v2-text-3);
  padding: 4px 0;
}
.bottom-nav a.active {
  color: var(--v2-brand);
  font-weight: 600;
}
</style>
