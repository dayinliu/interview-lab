import { createApp } from 'vue'
import { createPinia } from 'pinia'
import ElementPlus from 'element-plus'
import zhCn from 'element-plus/es/locale/lang/zh-cn'
import 'element-plus/dist/index.css'
import '@/styles/tokens.css'
import '@/styles/global.css'
import App from './App.vue'
import router from './router'
import { configureHttpAuth } from '@/utils/http'
import { useAuthStore } from '@/stores/auth'
import { useThemeStore } from '@/stores/theme'

const app = createApp(App)
const pinia = createPinia()

app.use(pinia)
app.use(router)
app.use(ElementPlus, { locale: zhCn })

/* ---------- 装配 http ↔ auth 钩子（避免 http ↔ store 循环依赖） ---------- */
const auth = useAuthStore(pinia)

configureHttpAuth({
  getToken: () => auth.accessToken,
  getRefreshToken: () => auth.refreshToken,
  applyRefreshedToken: (token, refreshToken) => auth.applyRefreshedToken(token, refreshToken),
  getSessionGen: () => auth.sessionGen,
  onAuthFailure: () => {
    auth.clearLocal()
    const current = router.currentRoute.value
    if (current.path !== '/login') {
      router.push({ path: '/login', query: { redirect: current.fullPath } })
    }
  },
})

// 启动时同步一次用户资料/角色（避免 localStorage 中角色被回收后短暂展示管理端入口）
if (auth.isLoggedIn) void auth.fetchMe()

/* ---------- 主题初始化（index.html 内联脚本已防闪烁，此处对齐 store 状态） ---------- */
useThemeStore(pinia).init()

app.mount('#app')
