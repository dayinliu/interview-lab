/**
 * 登录态（accessToken / refreshToken / userInfo）
 * - 持久化 localStorage['v2-auth']（与 utils/http.ts 的钩子经 main.ts 装配）
 * - 提供 login / register / logout / fetchMe / isAdmin / isLoggedIn
 */
import { defineStore } from 'pinia'
import * as userApi from '@/api/user'
import type { UserInfo } from '@/api/types'
import { bumpSessionGen, SessionChangedError, type HttpRequestConfig } from '@/utils/http'
import { clearAvatarCache } from '@/utils/avatarCache'

const STORAGE_KEY = 'v2-auth'

interface AuthState {
  accessToken: string | null
  refreshToken: string | null
  userInfo: UserInfo | null
  /** 会话代数：登录/换号/登出递增，防止迟到刷新回写 */
  sessionGen: number
}

function loadPersisted(): AuthState {
  const empty: AuthState = { accessToken: null, refreshToken: null, userInfo: null, sessionGen: 0 }
  try {
    const raw = localStorage.getItem(STORAGE_KEY)
    if (!raw) return empty
    const parsed = JSON.parse(raw) as Partial<AuthState>
    return {
      accessToken: typeof parsed.accessToken === 'string' ? parsed.accessToken : null,
      refreshToken: typeof parsed.refreshToken === 'string' ? parsed.refreshToken : null,
      userInfo: parsed.userInfo && typeof parsed.userInfo === 'object' ? (parsed.userInfo as UserInfo) : null,
      sessionGen: 0,
    }
  } catch {
    return empty
  }
}

function persist(s: Pick<AuthState, 'accessToken' | 'refreshToken' | 'userInfo'>): void {
  try {
    if (s.accessToken || s.refreshToken) {
      localStorage.setItem(STORAGE_KEY, JSON.stringify(s))
    } else {
      localStorage.removeItem(STORAGE_KEY)
    }
  } catch {
    /* 忽略 */
  }
}

export const useAuthStore = defineStore('auth', {
  state: (): AuthState => loadPersisted(),

  getters: {
    isLoggedIn: (s): boolean => Boolean(s.accessToken),
    /** 管理员判定（网关强制校验 /api/admin/**，前端仅做入口展示控制） */
    isAdmin: (s): boolean => s.userInfo?.role === 'ADMIN',
    nickname: (s): string => s.userInfo?.nickname || s.userInfo?.username || '',
    avatar: (s): string => s.userInfo?.avatar || '',
  },

  actions: {
    persistSelf(): void {
      persist({
        accessToken: this.accessToken,
        refreshToken: this.refreshToken,
        userInfo: this.userInfo,
      })
    },

    /** A2 登录：写入双令牌与用户信息 */
    async login(username: string, password: string): Promise<UserInfo> {
      const res = await userApi.login({ username, password })
      clearAvatarCache() // 换号防串图：头像内容缓存按会话隔离
      this.accessToken = res.accessToken
      this.refreshToken = res.refreshToken
      this.userInfo = {
        ...res.user,
        targetPosition: this.userInfo?.id === res.user.id ? this.userInfo?.targetPosition : undefined,
      }
      this.sessionGen += 1
      bumpSessionGen()
      this.persistSelf()
      return this.userInfo as UserInfo
    },

    /** A1 注册（注册成功不自动登录，引导用户去登录） */
    async register(username: string, password: string, nickname?: string): Promise<number> {
      const res = await userApi.register({ username, password, nickname })
      return res.userId
    },

    /** A10 微信扫码 CONFIRMED：直接落外部下发的令牌（refreshToken 契约未含，置空） */
    applyExternalLogin(user: UserInfo | null, accessToken: string): void {
      clearAvatarCache()
      this.accessToken = accessToken
      this.refreshToken = null
      if (user) {
        this.userInfo = {
          ...user,
          targetPosition: this.userInfo?.id === user.id ? this.userInfo?.targetPosition : undefined,
        }
      }
      this.sessionGen += 1
      bumpSessionGen()
      this.persistSelf()
    },

    /** A5 拉取当前用户（登录后 / 页面刷新时同步；失败吞掉错误返回缓存，保证 UI 可用） */
    async fetchMe(): Promise<UserInfo | null> {
      if (!this.accessToken) return null
      try {
        const gen = this.sessionGen
        const me = await userApi.fetchMe()
        if (gen !== this.sessionGen) return null
        this.userInfo = me
      } catch {
        // 401 已由 http 统一处理；这里吞掉其余错误保证 UI 可用
      }
      this.persistSelf()
      return this.userInfo
    },

    /**
     * A5 严格拉取：失败向上抛出（供个人中心区分「最新资料」与缓存，
     * 加载失败不得把缓存当作最新可编辑资料）。令牌刷新仍由 http 单飞处理。
     */
    async fetchMeStrict(): Promise<UserInfo | null> {
      if (!this.accessToken) return null
      const gen = this.sessionGen
      const me = await userApi.fetchMe({ silent: true })
      if (gen !== this.sessionGen) throw new SessionChangedError()
      this.userInfo = me
      this.persistSelf()
      return this.userInfo
    },

    /** A6 更新本地资料 */
    async updateProfile(data: { nickname?: string; avatar?: string }): Promise<UserInfo | null> {
      const gen = this.sessionGen
      const me = await userApi.updateMe(data, { silent: true })
      if (gen !== this.sessionGen) throw new SessionChangedError()
      this.userInfo = me
      this.persistSelf()
      return this.userInfo
    },

    /** 头像上传 / 删除后以服务端返回的 MeVO 刷新本地（含新版本号地址） */
    async applyMeUpdate(me: UserInfo): Promise<UserInfo> {
      if (me.id !== this.userInfo?.id) throw new Error('登录账号已变更')
      clearAvatarCache()
      this.userInfo = { ...me, targetPosition: this.userInfo?.targetPosition }
      this.persistSelf()
      return this.userInfo
    },

    /** A7 修改密码（成功后建议强制重登；config 由对话框接管行内错误展示） */
    async changePassword(oldPassword: string, newPassword: string, config?: HttpRequestConfig): Promise<void> {
      await userApi.changePassword({ oldPassword, newPassword }, config)
    },

    /** 令牌刷新回调（由 http.ts 单飞刷新成功后调用） */
    applyRefreshedToken(accessToken: string, refreshToken?: string): void {
      this.accessToken = accessToken
      if (refreshToken) this.refreshToken = refreshToken
      this.persistSelf()
    },

    /** A4 登出（尽力通知服务端拉黑 jti，然后无条件清理本地） */
    async logout(): Promise<void> {
      try {
        if (this.accessToken) await userApi.logout()
      } catch {
        /* 服务端不可达也要清理本地 */
      }
      this.clearLocal()
    },

    /** 清理登录态（http.ts 刷新失败时调用；跳转由 main.ts 装配的钩子负责） */
    clearLocal(): void {
      clearAvatarCache()
      this.accessToken = null
      this.refreshToken = null
      this.userInfo = null
      this.sessionGen += 1
      bumpSessionGen()
      persist({ accessToken: null, refreshToken: null, userInfo: null })
    },
  },
})
