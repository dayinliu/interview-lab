/**
 * 账号与认证 API（docs/v2/05 §5.4.1，前缀 /api/user）
 * A1~A15：注册/登录/刷新/登出/微信 mock/资料/改密/管理端用户列表与操作
 * （A16~A18 为服务间 internal 契约，前端不调用）
 */
import { httpDelete, httpGet, httpPost, httpPut, httpUpload, type HttpRequestConfig } from '@/utils/http'
import type { PageQuery, PageResult, UserAdminVO, UserInfo, WechatState } from './types'

const BASE = '/api/user'

/* ---------- 认证（匿名） ---------- */

/** A1 注册 */
export function register(data: { username: string; password: string; nickname?: string }, config?: HttpRequestConfig): Promise<{ userId: number }> {
  return httpPost(`${BASE}/auth/register`, data, config)
}

/** A2 登录 */
export function login(data: { username: string; password: string }, config?: HttpRequestConfig): Promise<{
  accessToken: string
  refreshToken: string
  expiresIn: number
  user: Pick<UserInfo, 'id' | 'username' | 'nickname' | 'role' | 'avatar'>
}> {
  return httpPost(`${BASE}/auth/login`, data, config)
}

/** A4 登出（jti 入黑名单） */
export function logout(): Promise<null> {
  return httpPost(`${BASE}/auth/logout`)
}

/* ---------- 我的信息（登录） ---------- */

/** A5 当前用户信息 */
export function fetchMe(config?: HttpRequestConfig): Promise<UserInfo> {
  return httpGet(`${BASE}/me`, undefined, config)
}

/** A6 修改资料 */
export function updateMe(data: { nickname?: string; avatar?: string }, config?: HttpRequestConfig): Promise<UserInfo> {
  return httpPut(`${BASE}/me`, data, undefined, config)
}

/** A7 修改密码（silent 由调用方接管错误展示，如改密对话框行内提示） */
export function changePassword(data: { oldPassword: string; newPassword: string }, config?: HttpRequestConfig): Promise<null> {
  return httpPut(`${BASE}/me/password`, data, undefined, config)
}

/* ---------- 本人头像（登录，A5 增量契约） ---------- */

/** 上传头像：multipart file 字段（裁剪后 320×320 JPEG ≤512 KiB），返回最新 MeVO */
export function uploadAvatar(file: File, config?: HttpRequestConfig): Promise<UserInfo> {
  const form = new FormData()
  form.append('file', file, file.name || 'avatar.jpg')
  return httpUpload(`${BASE}/me/avatar`, form, config)
}

/** 读取本人头像内容：data 为 {imageBase64}（无 data URL 前缀）或 null */
export function fetchAvatar(config?: HttpRequestConfig): Promise<{ imageBase64: string } | null> {
  return httpGet<{ imageBase64: string } | null>(`${BASE}/me/avatar`, undefined, config)
}

/** 删除头像（恢复默认，幂等），返回最新 MeVO */
export function deleteAvatar(config?: HttpRequestConfig): Promise<UserInfo> {
  return httpDelete<UserInfo>(`${BASE}/me/avatar`, undefined, config)
}

/* ---------- 微信扫码（本地 mock，A8~A11） ---------- */

/** A8 微信登录配置（mockEnabled 决定是否展示扫码入口） */
export function wechatConfig(): Promise<{ mockEnabled: boolean }> {
  return httpGet(`${BASE}/auth/wechat/config`)
}

/** A9 获取扫码 ticket 与二维码内容 */
export function wechatQrcode(): Promise<{ ticket: string; qrcodeContent: string; expireInSeconds: number }> {
  return httpPost(`${BASE}/auth/wechat/qrcode`)
}

/** A10 轮询扫码状态 */
export function wechatStatus(ticket: string): Promise<{ state: WechatState; token?: string; user?: UserInfo }> {
  return httpGet(`${BASE}/auth/wechat/status`, { ticket })
}

/** A11 mock 确认扫码（仅 mockEnabled） */
export function wechatMockConfirm(ticket: string): Promise<{ state: WechatState }> {
  return httpPost(`${BASE}/auth/wechat/mock/confirm`, undefined, { params: { ticket }, skipAuth: true })
}

/* ---------- 管理端用户管理（A12~A15，ADMIN） ---------- */

/** A12 用户列表 */
export function adminListUsers(params: PageQuery & { keyword?: string; status?: 0 | 1 }): Promise<PageResult<UserAdminVO>> {
  return httpGet(`${BASE}/admin/users`, params)
}

/** A13 启用/禁用用户 */
export function adminSetUserStatus(id: number, status: 0 | 1): Promise<null> {
  return httpPut(`${BASE}/admin/users/${id}/status`, undefined, { status })
}

/** A14 调整角色 */
export function adminSetUserRole(id: number, role: 'USER' | 'ADMIN'): Promise<null> {
  return httpPut(`${BASE}/admin/users/${id}/role`, undefined, { role })
}

/** A15 重置密码（silent 由调用方接管行内错误展示） */
export function adminResetUserPassword(id: number, password: string, config?: HttpRequestConfig): Promise<null> {
  return httpPut(`${BASE}/admin/users/${id}/password`, { password }, undefined, config)
}
