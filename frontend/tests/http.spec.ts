/**
 * http.ts 单测：envelope 解包、结构化错误、401 单飞刷新、静默选项
 */
import { AxiosError, type AxiosResponse, type InternalAxiosRequestConfig } from 'axios'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { ApiError, bumpSessionGen, configureHttpAuth, http, httpGet, refreshClient, resetHttpAuthHooks } from '@/utils/http'

vi.mock('element-plus', () => ({
  ElMessage: { error: vi.fn(), success: vi.fn(), warning: vi.fn(), info: vi.fn() },
}))

import { ElMessage } from 'element-plus'

interface FakeResponse {
  status: number
  body: unknown
}

/** 自定义 adapter：2xx 直接 resolve，非 2xx 抛带 response 的 AxiosError（贴近真实 adapter 行为） */
function makeAdapter(
  handler: (url: string, config: InternalAxiosRequestConfig) => FakeResponse,
): (config: InternalAxiosRequestConfig) => Promise<AxiosResponse> {
  return (config) => {
    const res = handler(config.url ?? '', config)
    const response: AxiosResponse = {
      data: res.body,
      status: res.status,
      statusText: String(res.status),
      headers: {},
      config,
    }
    if (res.status >= 200 && res.status < 300) return Promise.resolve(response)
    return Promise.reject(
      new AxiosError(
        `Request failed with status code ${res.status}`,
        AxiosError.ERR_BAD_REQUEST,
        config,
        {},
        response,
      ),
    )
  }
}

function getAuthHeader(config: InternalAxiosRequestConfig): string {
  return String(config.headers.get?.('Authorization') ?? '')
}

describe('http envelope 解包', () => {
  beforeEach(() => {
    resetHttpAuthHooks()
    ElMessage.error = vi.fn()
  })

  afterEach(() => {
    vi.restoreAllMocks()
  })

  it('code=0 解包返回 data', async () => {
    http.defaults.adapter = makeAdapter(() => ({
      status: 200,
      body: { code: 0, message: 'ok', data: { hello: 'world' }, traceId: 'tr-1' },
    }))
    const data = await httpGet<{ hello: string }>('/api/user/me')
    expect(data).toEqual({ hello: 'world' })
  })

  it('业务错误（B1102/400）抛 ApiError 携带 code/message/status/traceId', async () => {
    http.defaults.adapter = makeAdapter(() => ({
      status: 400,
      body: { code: 'B1102', message: '难度参数不合法（1简单/2中等/3困难）', data: null, traceId: 'tr-2' },
    }))
    const err = await httpGet('/api/bank/questions', { difficulty: 9 }, { silent: true }).catch((e) => e)
    expect(err).toBeInstanceOf(ApiError)
    expect((err as ApiError).code).toBe('B1102')
    expect((err as ApiError).status).toBe(400)
    expect((err as ApiError).traceId).toBe('tr-2')
    expect((err as ApiError).message).toContain('难度')
  })

  it('G0101 参数校验错误 data（字段数组）随 ApiError 透传', async () => {
    http.defaults.adapter = makeAdapter(() => ({
      status: 400,
      body: { code: 'G0101', message: '参数校验失败', data: [{ field: 'size', msg: '最大 100' }], traceId: 'tr-3' },
    }))
    const err = await httpGet('/api/bank/questions', { size: 999 }, { silent: true }).catch((e) => e)
    expect((err as ApiError).code).toBe('G0101')
    expect((err as ApiError).data).toEqual([{ field: 'size', msg: '最大 100' }])
  })

  it('非 silent 请求失败时弹全局错误提示；silent 不弹', async () => {
    http.defaults.adapter = makeAdapter(() => ({
      status: 409,
      body: { code: 'L4101', message: '已收藏，请勿重复操作', data: null },
    }))
    await httpPostLike()
    expect(ElMessage.error).toHaveBeenCalledTimes(1)
    expect(ElMessage.error).toHaveBeenCalledWith('已收藏，请勿重复操作')

    await httpGet('/api/learning/favorites/1', undefined, { silent: true }).catch(() => undefined)
    expect(ElMessage.error).toHaveBeenCalledTimes(1)
  })

  async function httpPostLike(): Promise<unknown> {
    const { httpPost } = await import('@/utils/http')
    return httpPost('/api/learning/favorites/1').catch((e) => e)
  }
})

describe('401 单飞刷新', () => {
  let authFailureCount: number
  let refreshCount: number
  let accessToken: string

  beforeEach(() => {
    vi.restoreAllMocks()
    ElMessage.error = vi.fn()
    accessToken = 'tok-1'
    authFailureCount = 0
    refreshCount = 0

    configureHttpAuth({
      getToken: () => accessToken,
      getRefreshToken: () => 'refresh-xyz',
      applyRefreshedToken: (t) => {
        accessToken = t
      },
      onAuthFailure: () => {
        authFailureCount += 1
      },
    })
  })

  afterEach(() => {
    resetHttpAuthHooks()
    vi.restoreAllMocks()
  })

  function installAdapters(): { learningCalls: string[]; refreshAuthHeaders: string[] } {
    const learningCalls: string[] = []
    const refreshAuthHeaders: string[] = []

    http.defaults.adapter = makeAdapter((url, config) => {
      const auth = getAuthHeader(config)
      if (url.includes('/api/learning/workbench')) {
        learningCalls.push(auth)
        // 旧 token → 401；新 token → 200
        if (auth === 'Bearer tok-1') {
          return { status: 401, body: { code: 'G0201', message: '未登录或登录已过期', data: null, traceId: 'tr-401' } }
        }
        return { status: 200, body: { code: 0, message: 'ok', data: { ok: true } } }
      }
      return { status: 404, body: { code: 'G9901', message: '系统开小差了', data: null } }
    })

    refreshClient.defaults.adapter = makeAdapter((url, config) => {
      if (url.includes('/auth/refresh')) {
        refreshCount += 1
        refreshAuthHeaders.push(getAuthHeader(config))
        return {
          status: 200,
          body: { code: 0, message: 'ok', data: { accessToken: 'tok-2', expiresIn: 900 } },
        }
      }
      return { status: 404, body: { code: 'G9901', message: 'not found', data: null } }
    })

    return { learningCalls, refreshAuthHeaders }
  }

  it('并发 401：只发一次刷新，全部请求以新令牌重试成功', async () => {
    const { learningCalls, refreshAuthHeaders } = installAdapters()

    const [a, b] = await Promise.all([
      httpGet<{ ok: boolean }>('/api/learning/workbench'),
      httpGet<{ ok: boolean }>('/api/learning/workbench'),
    ])

    expect(a).toEqual({ ok: true })
    expect(b).toEqual({ ok: true })
    expect(refreshCount).toBe(1) // 单飞
    expect(refreshAuthHeaders).toEqual(['Bearer refresh-xyz']) // 刷新带 refreshToken
    expect(learningCalls.filter((h) => h === 'Bearer tok-1')).toHaveLength(2) // 两次原始 401
    expect(learningCalls.filter((h) => h === 'Bearer tok-2')).toHaveLength(2) // 两次重试均带新令牌
    expect(authFailureCount).toBe(0)
  })

  it('刷新失败：清理登录态回调触发一次，请求以 G0201 ApiError 拒绝', async () => {
    refreshClient.defaults.adapter = makeAdapter((url) => {
      if (url.includes('/auth/refresh')) {
        refreshCount += 1
        return { status: 401, body: { code: 'G0201', message: 'refresh 无效', data: null } }
      }
      return { status: 404, body: { code: 'G9901', message: 'not found', data: null } }
    })
    http.defaults.adapter = makeAdapter(() => ({
      status: 401,
      body: { code: 'G0201', message: '未登录或登录已过期', data: null },
    }))

    const [e1, e2] = await Promise.all([
      httpGet('/api/learning/workbench').catch((e) => e),
      httpGet('/api/learning/workbench').catch((e) => e),
    ])

    expect(refreshCount).toBe(1)
    expect(authFailureCount).toBe(1) // 去重后只通知一次
    expect(e1).toBeInstanceOf(ApiError)
    expect(e2).toBeInstanceOf(ApiError)
    expect((e1 as ApiError).code).toBe('G0201')
  })

  it('登录/刷新等匿名接口 401 不触发刷新重试', async () => {
    const { learningCalls } = installAdapters()
    void learningCalls

    refreshClient.defaults.adapter = makeAdapter(() => {
      refreshCount += 1
      return { status: 200, body: { code: 0, message: 'ok', data: { accessToken: 'x', expiresIn: 1 } } }
    })
    http.defaults.adapter = makeAdapter((url) => {
      if (url.includes('/auth/login')) {
        return { status: 401, body: { code: 'U2101', message: '用户名或密码错误', data: null } }
      }
      return { status: 404, body: { code: 'G9901', message: 'x', data: null } }
    })

    const err = await httpPostLogin()
    expect(refreshCount).toBe(0) // 未触发刷新
    expect((err as ApiError).code).toBe('U2101')
    expect((err as ApiError).status).toBe(401)
  })

  async function httpPostLogin(): Promise<unknown> {
    const { httpPost } = await import('@/utils/http')
    return httpPost('/api/user/auth/login', { username: 'u', password: 'p' }).catch((e) => e)
  }
})

describe('http 认证与会话代数加固回归（R1）', () => {
  let accessToken: string | null = 'tok-1'
  let refreshToken: string | null = 'rt-1'
  let authFailureCount = 0
  let refreshCount = 0
  let appliedTokens: Array<{ access: string; refresh?: string }> = []

  beforeEach(() => {
    vi.restoreAllMocks()
    ElMessage.error = vi.fn()
    accessToken = 'tok-1'
    refreshToken = 'rt-1'
    authFailureCount = 0
    refreshCount = 0
    appliedTokens = []

    configureHttpAuth({
      getToken: () => accessToken,
      getRefreshToken: () => refreshToken,
      applyRefreshedToken: (t, rt) => {
        appliedTokens.push({ access: t, refresh: rt })
        accessToken = t
        if (rt) refreshToken = rt
      },
      onAuthFailure: () => {
        authFailureCount += 1
      },
    })
  })

  afterEach(() => {
    resetHttpAuthHooks()
    refreshClient.defaults.adapter = undefined
    http.defaults.adapter = undefined
    vi.restoreAllMocks()
  })

  function refreshOk(body: unknown): AxiosResponse {
    return { data: body, status: 200, statusText: '200', headers: {}, config: {} as InternalAxiosRequestConfig }
  }

  it('重试后再次 401：调用 onAuthFailure 清理登录态并抛出 401', async () => {
    http.defaults.adapter = makeAdapter(() => ({
      status: 401,
      body: { code: 'G0201', message: '重试后依然过期-unique-msg', data: null },
    }))
    refreshClient.defaults.adapter = makeAdapter(() => {
      refreshCount += 1
      return { status: 200, body: { code: 0, message: 'ok', data: { accessToken: 'tok-2', expiresIn: 900 } } }
    })

    const err = await httpGet('/api/user/me', undefined, { silent: true }).catch((e) => e)
    expect(err).toBeInstanceOf(ApiError)
    expect((err as ApiError).status).toBe(401)
    expect(refreshCount).toBe(1)
    expect(authFailureCount).toBe(1)
  })

  it('无 refreshToken 时不发起空刷新请求，直接清理登录态', async () => {
    refreshToken = null
    accessToken = 'wechat-only-token'
    http.defaults.adapter = makeAdapter(() => ({
      status: 401,
      body: { code: 'G0201', message: 'access 过期', data: null },
    }))
    refreshClient.defaults.adapter = makeAdapter(() => {
      refreshCount += 1
      return { status: 200, body: { code: 0, message: 'ok', data: { accessToken: 'should-not-happen' } } }
    })

    const err = await httpGet('/api/user/me', undefined, { silent: true }).catch((e) => e)
    expect(refreshCount).toBe(0)
    expect(authFailureCount).toBe(1)
    expect((err as ApiError).status).toBe(401)
  })

  it('会话代数变更（刷新在途时登出/换号）：迟到刷新结果不回写也不误触发新会话登出', async () => {
    let resolveRefresh!: (res: AxiosResponse) => void
    refreshClient.defaults.adapter = (config) => {
      refreshCount += 1
      return new Promise<AxiosResponse>((resolve) => {
        resolveRefresh = resolve
      }).then((res) => ({ ...res, config }))
    }
    http.defaults.adapter = makeAdapter(() => ({
      status: 401,
      body: { code: 'G0201', message: '原始 token 过期', data: null },
    }))

    const p = httpGet('/api/user/me', undefined, { silent: true }).catch((e) => e)
    await new Promise((r) => setTimeout(r, 20))
    expect(refreshCount).toBe(1)
    expect(resolveRefresh).toBeTypeOf('function')

    // 模拟用户在刷新在途时换号登录了账号 B
    accessToken = 'tok-account-B'
    refreshToken = 'rt-account-B'
    bumpSessionGen()

    resolveRefresh(refreshOk({ code: 0, message: 'ok', data: { accessToken: 'tok-account-A-late', expiresIn: 900 } }))
    const err = await p

    expect(appliedTokens).toEqual([]) // 旧账号刷新结果未写回
    expect(accessToken).toBe('tok-account-B')
    expect(refreshToken).toBe('rt-account-B')
    expect(authFailureCount).toBe(0) // 不误伤新会话
    expect((err as ApiError).status).toBe(401)
  })

  it('applyRefreshedToken 轮换字段透传到钩子', async () => {
    let n = 0
    http.defaults.adapter = makeAdapter((_url, config) => {
      n += 1
      if (n === 1) return { status: 401, body: { code: 'G0201', message: 'expired', data: null } }
      void config
      return { status: 200, body: { code: 0, message: 'ok', data: { ok: true } } }
    })
    refreshClient.defaults.adapter = makeAdapter(() => ({
      status: 200,
      body: { code: 0, message: 'ok', data: { accessToken: 'tok-rotated', refreshToken: 'rt-rotated', expiresIn: 900 } },
    }))

    const res = await httpGet<{ ok: boolean }>('/api/learning/workbench')
    expect(res.ok).toBe(true)
    expect(appliedTokens).toEqual([{ access: 'tok-rotated', refresh: 'rt-rotated' }])
    expect(refreshToken).toBe('rt-rotated')
  })

  it('isAuthFree 路径精确匹配：查询参数包含 /auth/login 不误判为免刷新', async () => {
    http.defaults.adapter = makeAdapter((_url, config) => {
      if (getAuthHeader(config) === 'Bearer tok-2') {
        return { status: 200, body: { code: 0, message: 'ok', data: { ok: true } } }
      }
      return { status: 401, body: { code: 'G0201', message: 'need auth', data: null } }
    })
    refreshClient.defaults.adapter = makeAdapter(() => {
      refreshCount += 1
      return { status: 200, body: { code: 0, message: 'ok', data: { accessToken: 'tok-2', expiresIn: 900 } } }
    })

    const res = await httpGet<{ ok: boolean }>('/api/bank/questions?next=/auth/login')
    expect(res.ok).toBe(true)
    expect(refreshCount).toBe(1)
  })

  it('HTTP 200 但 envelope code 非 0：抛 ApiError 并按 silent 控制全局提示', async () => {
    http.defaults.adapter = makeAdapter(() => ({
      status: 200,
      body: { code: 'B9999', message: '200假成功业务错误-unique-r1', data: null },
    }))
    const err = await httpGet('/api/bank/questions').catch((e) => e)
    expect(err).toBeInstanceOf(ApiError)
    expect((err as ApiError).code).toBe('B9999')
    expect(ElMessage.error).toHaveBeenCalledWith('200假成功业务错误-unique-r1')

    ;(ElMessage.error as unknown as ReturnType<typeof vi.fn>).mockClear()
    const err2 = await httpGet('/api/bank/questions', undefined, { silent: true }).catch((e) => e)
    expect((err2 as ApiError).code).toBe('B9999')
    expect(ElMessage.error).not.toHaveBeenCalled()
  })
})
