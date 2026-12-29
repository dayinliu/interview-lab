/**
 * 密码策略（前后端统一口径）
 * - 与后端 AccountPolicy 对齐：长度 8～50、同时包含字母与数字、不含空白字符（A7 改密 / A15 管理端重置统一 U1102）
 * - 注册（A1）沿用同一强度提示（格式 6～50 由强度规则覆盖）；登录不加规则（防枚举，不本地校验）
 * - 仅做 UI 前置校验，服务端仍是唯一权威
 */

export const PASSWORD_MIN = 8
export const PASSWORD_MAX = 50

/** 展示给用户的规则说明（注册 / 改密 / 管理端重置共用同一文案） */
export const PASSWORD_RULE_TEXT = '8～50 位，需同时包含字母和数字，不能包含空格'

/** 是否包含字母（含 Unicode 字母，与后端 Character.isLetter 口径一致） */
function hasLetter(value: string): boolean {
  for (const ch of value) if (/\p{L}/u.test(ch)) return true
  return false
}

/** 是否包含数字（与后端 Character.isDigit 口径一致） */
function hasDigit(value: string): boolean {
  for (const ch of value) if (/\p{Nd}/u.test(ch)) return true
  return false
}

/** 是否包含空白字符（与后端 Character.isWhitespace 口径一致） */
function hasWhitespace(value: string): boolean {
  return /\s/.test(value)
}

/**
 * 校验新密码是否符合策略。
 * @returns 错误提示文案；合法时返回 null
 */
export function validateNewPassword(value: string): string | null {
  if (!value) return '请输入新密码'
  if (value.length < PASSWORD_MIN) return `新密码长度不能少于 ${PASSWORD_MIN} 位`
  if (value.length > PASSWORD_MAX) return `新密码长度不能超过 ${PASSWORD_MAX} 位`
  if (hasWhitespace(value)) return '新密码不能包含空格'
  if (!hasLetter(value) || !hasDigit(value)) return '新密码需同时包含字母和数字'
  return null
}

/** 新密码是否与旧密码相同（业务规则：不允许原地换皮） */
export function isSameAsOld(oldPassword: string, newPassword: string): boolean {
  return Boolean(oldPassword) && oldPassword === newPassword
}
