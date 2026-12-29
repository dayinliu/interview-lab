/**
 * 密码策略校验单测（PW01 矩阵：7/8/50/51 位、缺字母数字、空白、新旧相同、确认不一致）
 * 口径与后端 AccountPolicy（A7/A15 统一 U1102）一致：8～50 位、含字母和数字、无空白。
 */
import { describe, expect, it } from 'vitest'
import { PASSWORD_MAX, PASSWORD_MIN, PASSWORD_RULE_TEXT, isSameAsOld, validateNewPassword } from '@/utils/password'

describe('validateNewPassword（PW01）', () => {
  it('空值拒绝', () => {
    expect(validateNewPassword('')).toBe('请输入新密码')
  })

  it('7 位不足 → 拒绝；8 位合法 → 通过', () => {
    expect(validateNewPassword('abc1234')).toContain('不能少于')
    expect(validateNewPassword('abcd1234')).toBeNull()
  })

  it('50 位合法 → 通过；51 位超长 → 拒绝', () => {
    expect(validateNewPassword(`a1${'x'.repeat(48)}`)).toBeNull()
    expect(validateNewPassword(`a1${'x'.repeat(49)}`)).toContain('不能超过')
  })

  it('常量与后端 AccountPolicy 一致（8~50）', () => {
    expect(PASSWORD_MIN).toBe(8)
    expect(PASSWORD_MAX).toBe(50)
  })

  it('纯字母 / 纯数字 → 拒绝', () => {
    expect(validateNewPassword('abcdefgh')).toContain('字母和数字')
    expect(validateNewPassword('12345678')).toContain('字母和数字')
  })

  it('含空白字符 → 拒绝（含首尾空格与内部空格）', () => {
    expect(validateNewPassword(' abcd123')).toContain('空格')
    expect(validateNewPassword('abcd1234 ')).toContain('空格')
    expect(validateNewPassword('abcd 1234')).toContain('空格')
    expect(validateNewPassword('abcd\t1234')).toContain('空格')
  })

  it('规则文案与改密 / 注册 / 管理端共用同一份', () => {
    expect(PASSWORD_RULE_TEXT).toBe('8～50 位，需同时包含字母和数字，不能包含空格')
  })
})

describe('isSameAsOld（新旧不得相同）', () => {
  it('相同 → true', () => {
    expect(isSameAsOld('abcd1234', 'abcd1234')).toBe(true)
  })

  it('不同 → false', () => {
    expect(isSameAsOld('abcd1234', 'abcd1235')).toBe(false)
  })

  it('旧密码为空 → false（避免首帧误报）', () => {
    expect(isSameAsOld('', 'abcd1234')).toBe(false)
  })
})
