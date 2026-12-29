/**
 * 统一 HTTP 客户端（严格对齐 docs/v2/05 §1 / 03 §3）
 * - 自动注入 Authorization: Bearer <accessToken>
 * - 解包统一 envelope {code, message, data, traceId}（code === 0 为成功，数字）
 * - 失败抛结构化 ApiError(code, message, status, traceId)
 * - 401 单飞刷新（并发只发一次 /api/user/auth/refresh，绑定会话代数防迟到回写），失败清理登录态跳 /login；
 *   明确豁免的业务性 401（PUT /api/user/me/password 返回 U2101 旧密码错误）只按业务错误抛出，不刷新不清会话
 * - 请求配置支持 silent（跳过全局错误提示）与 skipAuth（跳过令牌注入/刷新重试）
 */
import axios, { AxiosError, type AxiosInstance, type AxiosRequestConfig, type AxiosResponse, type InternalAxiosRequestConfig } from 'axios'
import { ElMessage } from 'element-plus'

export type ApiCode = number | string

/** 03 §3.1 统一响应 envelope */
export interface ApiEnvelope<T = unknown> {
  code: ApiCode
  message: string
  data: T
  traceId?: string
  timestamp?: string
}

/** 结构化 API 错误（含服务端错误码与 HTTP 状态） */
export class ApiError extends Error {
  readonly code: ApiCode
  readonly status: number
  readonly traceId?: string
  /** 参数校验失败（G0101）时 data 为字段错误数组 */
  readonly data: unknown

  constructor(code: ApiCode, message: string, status: number, traceId?: string, data?: unknown) {
    super(message)
    this.name = 'ApiError'
    this.code = code
    this.status = status
    this.traceId = traceId
    this.data = data
  }

  /** 是否未认证/凭证失效（G0201） */
  get isUnauthorized(): boolean {
    return this.status === 401
  }

  /** 是否配额/限流（x51x） */
  get isRateLimited(): boolean {
    return this.status === 429
  }
}

/** 刷新在途期间发生登出/换号：刷新结果作废，不回写也不触发登出清理 */
export class SessionChangedError extends Error {
  constructor() {
    super('登录状态已变更')
    this.name = 'SessionChangedError'
  }
}

/** 认证钩子（由 main.ts 注入 auth store 实现，避免 http ↔ store 循环依赖） */
export interface HttpAuthHooks {
  getToken(): string | null
  getRefreshToken(): string | null
  applyRefreshedToken(accessToken: string, refreshToken?: string): void
  onAuthFailure(): void
  getSessionGen?(): number
}

const defaultHooks: HttpAuthHooks = {
  getToken: () => null,
  getRefreshToken: () => null,
  applyRefreshedToken: () => {},
  onAuthFailure: () => {
    // 兜底：钩子未配置时退化为整页跳转
    window.location.assign('/login')
  },
}

let hooks: HttpAuthHooks = { ...defaultHooks }

export function configureHttpAuth(partial: Partial<HttpAuthHooks>): void {
  hooks = { ...hooks, ...partial }
}

export function resetHttpAuthHooks(): void {
  hooks = { ...defaultHooks }
}

/** 对外暴露当前 accessToken（供 SSE fetch 客户端复用） */
export function getAccessToken(): string | null {
  return hooks.getToken()
}

/** Bearer 请求头（无令牌时返回空对象） */
export function authHeaders(): Record<string, string> {
  const token = hooks.getToken()
  return token ? { Authorization: `Bearer ${token}` } : {}
}

interface HttpInternalConfig {
  /** 跳过全局错误提示（由调用方自行 UI 化） */
  silent?: boolean
  /** 跳过令牌注入与 401 刷新重试（登录/刷新等匿名接口用） */
  skipAuth?: boolean
  /** 内部标记：已因 401 刷新重试过一次，防止死循环 */
  __retried?: boolean
}

export type HttpRequestConfig = HttpInternalConfig & AxiosRequestConfig

/** 业务实例：挂载请求/响应拦截器 */
export const http: AxiosInstance = axios.create({
  timeout: 30_000,
  headers: { 'Content-Type': 'application/json;charset=UTF-8' },
})

/** 刷新专用实例：独立于业务实例，避免拦截器递归 */
export const refreshClient: AxiosInstance = axios.create({
  timeout: 15_000,
  headers: { 'Content-Type': 'application/json;charset=UTF-8' },
})

/* ---------------- envelope 解包 ---------------- */

/** 校验并解包 envelope；失败抛 ApiError（03 §3：HTTP 语义化，无 200 假成功） */
export function unwrapEnvelope<T>(payload: unknown, status: number, traceId?: string): T {
  const env = payload as Partial<ApiEnvelope<T>> | undefined
  if (env && typeof env === 'object' && 'code' in env) {
    if (env.code === 0) return env.data as T
    throw new ApiError(env.code ?? 'UNKNOWN', env.message ?? '请求失败', status, env.traceId ?? traceId, env.data)
  }
  // 非 envelope（理论不该出现）：直接透传
  return payload as T
}

/* ---------------- 全局错误提示（带 2s 去重窗口，防止风暴） ---------------- */

let lastToast = { message: '', at: 0 }

function toastError(message: string): void {
  const now = Date.now()
  if (message === lastToast.message && now - lastToast.at < 2000) return
  lastToast = { message, at: now }
  ElMessage.error(message)
}

function friendlyMessage(err: unknown): string {
  if (err instanceof ApiError) return err.message
  const ax = err as AxiosError
  if (ax?.code === 'ECONNABORTED') return '请求超时，请稍后重试'
  return '网络异常，请检查网络后重试'
}

/* ---------------- 401 单飞刷新（供 http 与 sse 共用） ---------------- */

const AUTH_FREE_PATHS = [
  '/api/user/auth/login',
  '/api/user/auth/register',
  '/api/user/auth/refresh',
  '/api/user/auth/wechat/config',
  '/api/user/auth/wechat/qrcode',
  '/api/user/auth/wechat/status',
  '/api/user/auth/wechat/mock/confirm',
]

let refreshing: Promise<string> | null = null
let internalSessionGen = 0
let authFailureNotifying = false

/** 递增会话代数（登出/换号/重新登录时调用，使在途刷新结果失效） */
export function bumpSessionGen(): void {
  internalSessionGen += 1
  authFailureNotifying = false
}

function currentSessionGen(): number {
  return hooks.getSessionGen ? hooks.getSessionGen() : internalSessionGen
}

/** 登录失败通知去重（同一并发批次的 401 只触发一次 onAuthFailure，不误伤后续新会话） */
export function notifyAuthFailureOnce(): void {
  if (authFailureNotifying) return
  authFailureNotifying = true
  try {
    hooks.onAuthFailure()
  } finally {
    Promise.resolve().then(() => {
      authFailureNotifying = false
    })
  }
}

function isAuthFree(url?: string): boolean {
  if (!url) return false
  const rawPath = (url.split(/[?#]/)[0] ?? '').replace(/^https?:\/\/[^/]+/i, '')
  return AUTH_FREE_PATHS.some((p) => rawPath === p || rawPath.endsWith(p) || rawPath === p.replace('/api/user', ''))
}

/** 单飞：并发 401 只发一次刷新请求；成功返回新 accessToken */
function singleFlightRefresh(): Promise<string> {
  if (!refreshing) {
    const refreshToken = hooks.getRefreshToken()
    if (!refreshToken) {
      return Promise.reject(new ApiError('G0201', '缺少 refreshToken，无法自动刷新', 401))
    }
    const startGen = currentSessionGen()
    refreshing = refreshClient
      .post<ApiEnvelope<{ accessToken: string; refreshToken?: string; expiresIn: number }>>(
        '/api/user/auth/refresh',
        null,
        { headers: { Authorization: `Bearer ${refreshToken}` } },
      )
      .then((res) => {
        // refreshClient 不挂业务拦截器，此处手动解包
        const data = unwrapEnvelope<{ accessToken: string; refreshToken?: string; expiresIn: number }>(res.data, res.status)
        if (currentSessionGen() !== startGen || hooks.getRefreshToken() !== refreshToken) {
          throw new SessionChangedError()
        }
        if (!data.accessToken) throw new ApiError('G0201', '刷新响应缺少 accessToken', 401)
        hooks.applyRefreshedToken(data.accessToken, data.refreshToken)
        return data.accessToken
      })
      .finally(() => {
        refreshing = null
      })
  }
  return refreshing
}

export function isSessionChangedError(err: unknown): boolean {
  return err instanceof SessionChangedError
}

/** 供 SSE 复用的单飞刷新入口（与 HTTP 共享同一在途 Promise） */
export function refreshAccessToken(): Promise<string> {
  return singleFlightRefresh()
}

/* ---------------- 拦截器 ---------------- */

function toApiError(error: AxiosError<ApiEnvelope<unknown>>, status: number): ApiError {
  const env = error.response?.data
  return env && typeof env === 'object' && 'code' in env
    ? new ApiError(env.code ?? 'UNKNOWN', env.message ?? '请求失败', status, env.traceId, env.data)
    : new ApiError('NETWORK', friendlyMessage(error), status)
}

http.interceptors.request.use((config) => {
  const c = config as InternalAxiosRequestConfig & HttpInternalConfig
  if (!c.skipAuth) {
    const token = hooks.getToken()
    if (token) c.headers.set('Authorization', `Bearer ${token}`)
  }
  return config
})

http.interceptors.response.use(
  // 成功：HTTP 2xx → 校验 code===0 并解包 data（非 0 envelope 同样走全局提示，受 silent 控制）
  (response: AxiosResponse) => {
    const cfg = response.config as (AxiosRequestConfig & HttpInternalConfig) | undefined
    try {
      return unwrapEnvelope(response.data, response.status, response.headers?.['x-trace-id'] as string | undefined) as unknown as AxiosResponse
    } catch (err) {
      if (err instanceof ApiError && !cfg?.silent) toastError(err.message)
      return Promise.reject(err)
    }
  },
  // 失败：4xx/5xx → 单飞刷新重试一次，否则抛 ApiError
  async (error: AxiosError<ApiEnvelope<unknown>>) => {
    const original = (error.config ?? {}) as AxiosRequestConfig & HttpInternalConfig
    const status = error.response?.status ?? 0
    const silent = original.silent

    if (status === 401 && !original.skipAuth && !isAuthFree(original.url)) {
      // A7 的 U2101 仅表示当前密码不正确，保留其他接口的会话刷新逻辑。
      const envCode = error.response?.data && typeof error.response.data === 'object' && 'code' in error.response.data
        ? (error.response.data as ApiEnvelope<unknown>).code
        : undefined
      if (envCode === 'U2101' && original.method?.toLowerCase() === 'put'
        && original.url?.split(/[?#]/)[0] === '/api/user/me/password') {
        const bizErr = toApiError(error, status)
        if (!silent) toastError(bizErr.message)
        return Promise.reject(bizErr)
      }
      if (original.__retried) {
        // 重试后再次 401：登录态已确认失效，清理本地登录态
        const apiErr = toApiError(error, status)
        if (!silent) toastError(apiErr.message)
        notifyAuthFailureOnce()
        return Promise.reject(apiErr)
      }
      original.__retried = true
      try {
        await singleFlightRefresh()
      } catch (refreshErr) {
        if (refreshErr instanceof SessionChangedError) {
          return Promise.reject(new ApiError('G0201', '登录状态已变更', 401))
        }
        notifyAuthFailureOnce()
        if (!silent && !(refreshErr instanceof ApiError)) {
          toastError('登录已过期，请重新登录')
        }
        return Promise.reject(
          refreshErr instanceof ApiError
            ? refreshErr
            : new ApiError('G0201', '登录已过期，请重新登录', 401),
        )
      }
      // 请求拦截器会以新 token 重新注入 Authorization；重试自身 401 由上面的 __retried 分支收敛
      return http.request(original)
    }

    const apiErr = toApiError(error, status)
    if (!silent) toastError(apiErr.message)
    return Promise.reject(apiErr)
  },
)

/* ---------------- 请求快捷方法 ---------------- */

function cleanParams(params?: object): Record<string, unknown> | undefined {
  if (!params) return undefined
  const out: Record<string, unknown> = {}
  for (const [k, v] of Object.entries(params)) {
    if (v !== undefined && v !== null && v !== '') out[k] = v
  }
  return Object.keys(out).length ? out : undefined
}

export async function request<T>(config: HttpRequestConfig): Promise<T> {
  return http.request(config) as unknown as Promise<T>
}

export function httpGet<T>(url: string, params?: object, config?: HttpRequestConfig): Promise<T> {
  return request<T>({ ...config, method: 'GET', url, params: cleanParams(params) })
}

export function httpPost<T>(url: string, data?: unknown, config?: HttpRequestConfig): Promise<T> {
  return request<T>({ ...config, method: 'POST', url, data })
}

export function httpPut<T>(url: string, data?: unknown, params?: object, config?: HttpRequestConfig): Promise<T> {
  return request<T>({ ...config, method: 'PUT', url, data, params: cleanParams(params) })
}

export function httpDelete<T>(url: string, params?: object, config?: HttpRequestConfig): Promise<T> {
  return request<T>({ ...config, method: 'DELETE', url, params: cleanParams(params) })
}

/** multipart 上传（B18 批量导入 files[]） */
export function httpUpload<T>(url: string, form: FormData, config?: HttpRequestConfig): Promise<T> {
  return request<T>({
    ...config,
    method: 'POST',
    url,
    data: form,
    headers: { 'Content-Type': 'multipart/form-data' },
    timeout: 120_000,
  })
}
