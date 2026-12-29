<script setup lang="ts">
/**
 * 登录 / 注册（U1/U2）——M7 基座唯一功能性页面（auth 基建自验入口）
 * 含账密登录、注册、微信扫码 mock（A8 配置探测）；第二批 impl-fe-user 可增强替换。
 */
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import ThemeToggle from '@/components/ThemeToggle.vue'
import { useAuthStore } from '@/stores/auth'
import { wechatConfig as wc, wechatMockConfirm as wmc, wechatQrcode as wq, wechatStatus as ws } from '@/api/user'
import { DEFAULT_POSITION, usePositionStore } from '@/stores/position'
import { resolveSafeRedirect } from '@/utils/redirect'
import { PASSWORD_RULE_TEXT, validateNewPassword } from '@/utils/password'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const positionStore = usePositionStore()

const mode = ref<'login' | 'register' | 'wechat'>('login')
const loading = ref(false)

// 登录表单
const loginForm = ref({ username: '', password: '' })
// 注册表单（行内错误定位到字段；规则与后端 AccountPolicy 同步）
const registerForm = ref({ username: '', nickname: '', password: '', password2: '' })
const registerErrors = ref({ username: '', nickname: '', password: '', password2: '' })

function clearRegisterErrors(): void {
  registerErrors.value = { username: '', nickname: '', password: '', password2: '' }
}

function validateRegister(): boolean {
  const f = registerForm.value
  const errs = { username: '', nickname: '', password: '', password2: '' }
  if (!f.username.trim()) errs.username = '请输入用户名'
  else if (f.username.length < 4 || f.username.length > 50) errs.username = '用户名长度需为 4~50 位'
  else if (/\s/.test(f.username)) errs.username = '用户名不能包含空格'
  if (f.nickname.length > 50) errs.nickname = '昵称最长 50 字'
  const pwdErr = validateNewPassword(f.password)
  errs.password = pwdErr ?? ''
  if (!pwdErr && !f.password2) errs.password2 = '请再次输入密码'
  else if (!pwdErr && f.password2 !== f.password) errs.password2 = '两次输入的密码不一致'
  registerErrors.value = errs
  return !errs.username && !errs.nickname && !errs.password && !errs.password2
}

// 微信 mock
const wxTicket = ref('')
const wxState = ref<'WAITING' | 'SCANNED' | 'CONFIRMED' | 'EXPIRED'>('WAITING')
const wxQrcodeContent = ref('')
let wxTimer: number | null = null
let wxPollSeq = 0
const WX_POLL_INTERVAL_MS = 1500
const WX_MAX_POLL_ATTEMPTS = 120

const redirectTarget = computed(() => resolveSafeRedirect(route.query.redirect))

// 重新进入注册页时清掉上次的行内错误
watch(mode, (m) => {
  if (m === 'register') clearRegisterErrors()
})

async function doLogin(): Promise<void> {
  if (!loginForm.value.username || !loginForm.value.password) {
    ElMessage.warning('请输入用户名和密码')
    return
  }
  loading.value = true
  try {
    await auth.login(loginForm.value.username, loginForm.value.password)
    ElMessage.success('登录成功')
    void router.push(redirectTarget.value)
  } catch {
    /* 错误提示由 http 全局处理（U2101/U2102 等） */
  } finally {
    loading.value = false
  }
}

async function doRegister(): Promise<void> {
  const f = registerForm.value
  if (!validateRegister()) return
  loading.value = true
  try {
    await auth.register(f.username, f.password, f.nickname || undefined)
    ElMessage.success('注册成功，请登录')
    loginForm.value.username = f.username
    registerForm.value = { username: '', nickname: '', password: '', password2: '' }
    clearRegisterErrors()
    mode.value = 'login'
  } catch {
    /* U1101/U1102/U4101/U2103 全局提示 */
  } finally {
    loading.value = false
  }
}

/* ---------- 微信扫码（本地 mock） ---------- */

const wxMockEnabled = ref(false)

async function openWechat(): Promise<void> {
  mode.value = 'wechat'
  try {
    const cfg = await wc()
    wxMockEnabled.value = cfg.mockEnabled
    if (!cfg.mockEnabled) return // U2104：未开放
    const qr = await wq()
    wxTicket.value = qr.ticket
    wxQrcodeContent.value = qr.qrcodeContent
    pollWechat()
  } catch {
    mode.value = 'login'
  }
}

function pollWechat(): void {
  stopPolling()
  const seq = wxPollSeq
  let attempts = 0
  const tick = async (): Promise<void> => {
    if (seq !== wxPollSeq || !wxTicket.value) return
    if (attempts >= WX_MAX_POLL_ATTEMPTS) {
      wxState.value = 'EXPIRED'
      stopPolling()
      return
    }
    attempts += 1
    try {
      const st = await ws(wxTicket.value)
      if (seq !== wxPollSeq) return
      wxState.value = st.state
      if (st.state === 'CONFIRMED' && st.token) {
        // mock 场景：服务端直接下发令牌（refreshToken 契约未含，置空走重新登录）
        auth.applyExternalLogin(st.user ?? null, st.token)
        stopPolling()
        ElMessage.success('登录成功')
        void router.push(redirectTarget.value)
        return
      }
      if (st.state === 'EXPIRED') {
        stopPolling()
        return
      }
    } catch {
      if (seq !== wxPollSeq) return
      // 单次网络抖动不立即终止轮询，由下一轮串行 setTimeout 重试并受次数上限约束
    }
    if (seq !== wxPollSeq) return
    wxTimer = window.setTimeout(() => void tick(), WX_POLL_INTERVAL_MS)
  }
  void tick()
}

async function mockScan(): Promise<void> {
  try {
    await wmc(wxTicket.value)
    wxState.value = 'SCANNED'
  } catch {
    /* U2104 全局提示 */
  }
}

function stopPolling(): void {
  wxPollSeq += 1
  if (wxTimer !== null) {
    window.clearTimeout(wxTimer)
    wxTimer = null
  }
}

onMounted(() => {
  void positionStore.fetchPositions()
  void auth.fetchMe().then((u) => {
    if (u) void router.replace(redirectTarget.value) // 已登录直接进工作台
  })
})

onBeforeUnmount(stopPolling)
</script>

<template>
  <div class="login-page">
    <header class="login-top">
      <RouterLink to="/" class="brand">
        <span class="logo" aria-hidden="true">面</span>
        <span>面试修炼场 v2</span>
      </RouterLink>
      <ThemeToggle />
    </header>

    <main class="login-body">
      <div class="login-hero hide-sm">
        <h1>精品题库 × 科学复习<br />× AI 模拟面试</h1>
        <p class="muted">
          9 维分层题解 · SRS 间隔复习 · 模拟考试组卷 · AI 助教与全真面试。<br />
          首版做深 Java 后端与前端岗位，测试 / 运维灰态预留。
        </p>
        <div class="hero-tags">
          <span class="v2-tag v2-tag-brand">Java 后端 ~500 题</span>
          <span class="v2-tag v2-tag-brand">前端 ~300 题</span>
          <span class="v2-tag">测试（建设中）</span>
          <span class="v2-tag">运维（建设中）</span>
        </div>
      </div>

      <div class="login-card">
        <div class="mode-tabs" role="tablist">
          <button type="button" :class="{ active: mode === 'login' }" @click="mode = 'login'">登录</button>
          <button type="button" :class="{ active: mode === 'register' }" @click="mode = 'register'">注册</button>
          <button type="button" :class="{ active: mode === 'wechat' }" @click="openWechat">微信扫码</button>
        </div>

        <!-- 账密登录 -->
        <form v-if="mode === 'login'" class="login-form" @submit.prevent="doLogin">
          <label class="field">
            <span class="small muted">用户名</span>
            <input v-model="loginForm.username" class="input" type="text" autocomplete="username" placeholder="用户名" />
          </label>
          <label class="field">
            <span class="small muted">密码</span>
            <input v-model="loginForm.password" class="input" type="password" autocomplete="current-password" placeholder="密码" />
          </label>
          <el-button type="primary" native-type="submit" :loading="loading" class="submit-btn">登 录</el-button>
          <p class="tiny muted center">还没有账号？<a href="#" @click.prevent="mode = 'register'">立即注册</a></p>
        </form>

        <!-- 注册 -->
        <form v-else-if="mode === 'register'" class="login-form" @submit.prevent="doRegister">
          <label class="field">
            <span class="small muted">用户名（4~50 位，不含空格）</span>
            <input v-model="registerForm.username" class="input" :class="{ 'input-error': registerErrors.username }" type="text" autocomplete="username" placeholder="用户名" />
            <span v-if="registerErrors.username" class="field-error" role="alert">{{ registerErrors.username }}</span>
          </label>
          <label class="field">
            <span class="small muted">昵称（选填，最长 50 字）</span>
            <input v-model="registerForm.nickname" class="input" :class="{ 'input-error': registerErrors.nickname }" type="text" maxlength="50" placeholder="昵称" />
            <span v-if="registerErrors.nickname" class="field-error" role="alert">{{ registerErrors.nickname }}</span>
          </label>
          <label class="field">
            <span class="small muted">密码（{{ PASSWORD_RULE_TEXT }}）</span>
            <input v-model="registerForm.password" class="input" :class="{ 'input-error': registerErrors.password }" type="password" autocomplete="new-password" placeholder="输入密码" />
            <span v-if="registerErrors.password" class="field-error" role="alert">{{ registerErrors.password }}</span>
          </label>
          <label class="field">
            <span class="small muted">确认密码</span>
            <input v-model="registerForm.password2" class="input" :class="{ 'input-error': registerErrors.password2 }" type="password" autocomplete="new-password" placeholder="再次输入密码" />
            <span v-if="registerErrors.password2" class="field-error" role="alert">{{ registerErrors.password2 }}</span>
          </label>
          <el-button type="primary" native-type="submit" :loading="loading" class="submit-btn">注 册</el-button>
          <p class="tiny muted center">已有账号？<a href="#" @click.prevent="mode = 'login'">直接登录</a></p>
        </form>

        <!-- 微信扫码（本地 mock） -->
        <div v-else class="login-form wechat-form">
          <template v-if="wxMockEnabled">
            <div class="qr-box" :class="{ scanned: wxState !== 'WAITING' }">
              <pre class="qr-content">{{ wxQrcodeContent || '生成中…' }}</pre>
            </div>
            <p class="tiny muted center">
              <template v-if="wxState === 'WAITING'">本地 mock：点击下方按钮模拟手机扫码确认</template>
              <template v-else-if="wxState === 'SCANNED'">已扫码，等待确认…</template>
              <template v-else-if="wxState === 'CONFIRMED'">登录成功，正在跳转…</template>
              <template v-else>二维码已过期，<a href="#" @click.prevent="openWechat">刷新</a></template>
            </p>
            <el-button v-if="wxState === 'WAITING'" type="primary" class="submit-btn" @click="mockScan">模拟扫码确认</el-button>
          </template>
          <template v-else>
            <p class="center muted">微信登录未开放（mockEnabled=false）</p>
            <el-button class="submit-btn" @click="mode = 'login'">返回账密登录</el-button>
          </template>
        </div>

        <div class="hairline" />
        <p class="tiny muted center tip">
          当前岗位：<strong>{{ positionStore.currentCode || DEFAULT_POSITION }}</strong>
          （登录后可随时在顶部切换）
        </p>
      </div>
    </main>
  </div>
</template>

<style scoped>
.login-page {
  min-height: 100vh;
  display: flex;
  flex-direction: column;
  background: var(--v2-bg-page);
}
.login-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: var(--v2-space-4) var(--v2-page-pad);
}
.brand {
  display: flex;
  align-items: center;
  gap: var(--v2-space-2);
  font-weight: 700;
  font-size: var(--v2-fs-4);
  color: var(--v2-text-1);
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

.login-body {
  flex: 1;
  display: grid;
  grid-template-columns: 1.1fr 420px;
  gap: var(--v2-space-8);
  align-items: center;
  width: 100%;
  max-width: 1080px;
  margin: 0 auto;
  padding: var(--v2-space-7) var(--v2-page-pad) var(--v2-space-8);
}
@media (max-width: 1365px) {
  .login-body {
    grid-template-columns: 1fr 400px;
  }
}
@media (max-width: 767px) {
  .login-body {
    grid-template-columns: 1fr;
  }
}

.login-hero h1 {
  font-size: var(--v2-fs-7);
  line-height: var(--v2-lh-tight);
  margin: 0 0 var(--v2-space-4);
  color: var(--v2-text-1);
}
.login-hero p {
  margin-bottom: var(--v2-space-4);
}
.hero-tags {
  display: flex;
  gap: var(--v2-space-2);
  flex-wrap: wrap;
}

.login-card {
  background: var(--v2-bg-card);
  border: 1px solid var(--v2-border-2);
  border-radius: var(--v2-radius-lg);
  box-shadow: var(--v2-shadow-md);
  padding: var(--v2-space-6);
}

.mode-tabs {
  display: flex;
  gap: var(--v2-space-1);
  background: var(--v2-bg-subtle);
  border-radius: var(--v2-radius-md);
  padding: 4px;
  margin-bottom: var(--v2-space-5);
}
.mode-tabs button {
  flex: 1;
  border: none;
  background: transparent;
  color: var(--v2-text-2);
  font-size: var(--v2-fs-3);
  padding: 7px 0;
  border-radius: var(--v2-radius-sm);
  cursor: pointer;
}
.mode-tabs button.active {
  background: var(--v2-bg-card);
  color: var(--v2-brand);
  font-weight: 600;
  box-shadow: var(--v2-shadow-sm);
}

.login-form {
  display: flex;
  flex-direction: column;
  gap: var(--v2-space-4);
}
.field {
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.input {
  height: 38px;
  border: 1px solid var(--v2-border-1);
  border-radius: var(--v2-radius-sm);
  background: var(--v2-bg-card);
  color: var(--v2-text-1);
  padding: 0 12px;
  font-size: var(--v2-fs-3);
  outline: none;
  transition: all 0.15s ease;
}
.input:focus {
  border-color: var(--v2-brand);
  box-shadow: 0 0 0 2px var(--v2-brand-weak);
}
.input-error {
  border-color: var(--v2-danger);
}
.input-error:focus {
  border-color: var(--v2-danger);
  box-shadow: 0 0 0 2px var(--v2-danger-weak);
}
.field-error {
  font-size: var(--v2-fs-1);
  color: var(--v2-danger);
}
.input::placeholder {
  color: var(--v2-text-4);
}
.submit-btn {
  width: 100%;
  height: 40px;
  font-size: var(--v2-fs-3);
}
.center {
  text-align: center;
  margin: 0;
}
.tip {
  margin-top: var(--v2-space-3);
}
.hairline {
  border-top: 1px solid var(--v2-border-2);
  margin-top: var(--v2-space-5);
}

.wechat-form {
  align-items: center;
}
.qr-box {
  width: 180px;
  height: 180px;
  display: grid;
  place-items: center;
  border: 1px dashed var(--v2-border-1);
  border-radius: var(--v2-radius-md);
  background: var(--v2-bg-sunken);
  padding: var(--v2-space-3);
}
.qr-box.scanned {
  border-color: var(--v2-success);
  background: var(--v2-success-weak);
}
.qr-content {
  font-family: var(--v2-font-mono);
  font-size: var(--v2-fs-1);
  color: var(--v2-text-2);
  word-break: break-all;
  white-space: pre-wrap;
  margin: 0;
  max-height: 100%;
  overflow: hidden;
}
</style>
