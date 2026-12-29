/**
 * 业务性 401 处理单测（PW02 / A7）：
 * - A7 错旧密码 401 U2101：不触发刷新、不重试、不清会话、不误踢出；
 * - 真正令牌失效 401 G0201：仍走单飞刷新并以新令牌重试成功。
 */
import { AxiosError, type AxiosResponse, type InternalAxiosRequestConfig } from 'axios'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { ApiError, configureHttpAuth, http, httpPut, refreshClient, resetHttpAuthHooks } from '@/utils/http'

vi.mock('element-plus', () => ({
  ElMessage: { error: vi.fn(), success: vi.fn(), warning: vi.fn(), info: vi.fn() },
}))

import { ElMessage } from 'element-plus'

function makeAdapter(
  handler: (url: string, config: InternalAxiosRequestConfig) => { status: number; body: unknown },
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
    return Promise.reject(new AxiosError(`Request failed ${res.status}`, AxiosError.ERR_BAD_REQUEST, config, {}, response))
  }
}

function getAuthHeader(config: InternalAxiosRequestConfig): string {
  return String(config.headers.get?.('Authorization') ?? '')
}

describe('业务性 401（A7 U2101）与令牌 401（G0201）分流', () => {
  let accessToken: string
  let authFailureCount: number
  let refreshCount: number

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
    refreshClient.defaults.adapter = undefined
    http.defaults.adapter = undefined
    vi.restoreAllMocks()
  })

  it('PW02：改密 401 U2101 不刷新、不重试、不清会话，仅抛业务错误', async () => {
    let meCalls = 0
    http.defaults.adapter = makeAdapter((url, config) => {
      if (url.includes('/me/password')) {
        return { status: 401, body: { code: 'U2101', message: '用户名或密码错误', data: null, traceId: 'tr-u2101' } }
      }
      void config
      meCalls += 1
      return { status: 404, body: { code: 'G9901', message: 'x', data: null } }
    })
    refreshClient.defaults.adapter = makeAdapter(() => {
      refreshCount += 1
      return { status: 200, body: { code: 0, message: 'ok', data: { accessToken: 'tok-2', expiresIn: 900 } } }
    })

    const err = await httpPut('/api/user/me/password', { oldPassword: 'bad', newPassword: 'good1234' }, undefined, { silent: true }).catch((e) => e)
    expect(err).toBeInstanceOf(ApiError)
    expect((err as ApiError).code).toBe('U2101')
    expect((err as ApiError).status).toBe(401)
    expect((err as ApiError).traceId).toBe('tr-u2101')
    expect(refreshCount).toBe(0) // 不刷新
    expect(authFailureCount).toBe(0) // 不清会话/踢出
    expect(accessToken).toBe('tok-1') // 令牌未被改动
    expect(meCalls).toBe(0) // 未重试其他请求
    void ElMessage.error
  })

  it('非 silent 时业务 401 弹一次全局提示', async () => {
    http.defaults.adapter = makeAdapter(() => ({
      status: 401,
      body: { code: 'U2101', message: '用户名或密码错误', data: null },
    }))
    refreshClient.defaults.adapter = makeAdapter(() => {
      refreshCount += 1
      return { status: 200, body: { code: 0, message: 'ok', data: { accessToken: 'x', expiresIn: 1 } } }
    })

    await httpPut('/api/user/me/password', { oldPassword: 'bad', newPassword: 'good1234' }).catch(() => undefined)
    expect(ElMessage.error).toHaveBeenCalledTimes(1)
    expect(ElMessage.error).toHaveBeenCalledWith('用户名或密码错误')
    expect(refreshCount).toBe(0)
  })

  it('G0201 401 仍走单飞刷新并以新令牌重试成功', async () => {
    const authHeaders: string[] = []
    http.defaults.adapter = makeAdapter((url, config) => {
      if (url.includes('/me/password')) {
        authHeaders.push(getAuthHeader(config))
        if (getAuthHeader(config) === 'Bearer tok-1') {
          return { status: 401, body: { code: 'G0201', message: '登录已过期', data: null } }
        }
        return { status: 200, body: { code: 0, message: 'ok', data: null } }
      }
      return { status: 404, body: { code: 'G9901', message: 'x', data: null } }
    })
    refreshClient.defaults.adapter = makeAdapter(() => {
      refreshCount += 1
      return { status: 200, body: { code: 0, message: 'ok', data: { accessToken: 'tok-2', expiresIn: 900 } } }
    })

    const res = await httpPut('/api/user/me/password', { oldPassword: 'a', newPassword: 'b' }, undefined, { silent: true })
    expect(res).toBeNull()
    expect(refreshCount).toBe(1)
    expect(authFailureCount).toBe(0)
    expect(authHeaders).toEqual(['Bearer tok-1', 'Bearer tok-2'])
    expect(accessToken).toBe('tok-2')
  })

  it('重试后仍 G0201：按令牌失效清理会话（现状保留）', async () => {
    http.defaults.adapter = makeAdapter(() => ({
      status: 401,
      body: { code: 'G0201', message: '仍过期', data: null },
    }))
    refreshClient.defaults.adapter = makeAdapter(() => {
      refreshCount += 1
      return { status: 200, body: { code: 0, message: 'ok', data: { accessToken: 'tok-2', expiresIn: 900 } } }
    })

    const err = await httpPut('/api/user/me/password', { oldPassword: 'a', newPassword: 'b' }, undefined, { silent: true }).catch((e) => e)
    expect((err as ApiError).status).toBe(401)
    expect(refreshCount).toBe(1)
    expect(authFailureCount).toBe(1) // 令牌确认失效才清会话
  })
})
