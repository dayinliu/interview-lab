/**
 * ChangePasswordDialog 组件业务单测：
 * - 旧密码 / 新密码 / 确认密码校验规则（8~50 位、含字母和数字、无空白、新旧相同拒绝、两次不一致拒绝）
 * - 输入即时清除对应字段行内错误；打开/关闭清空表单
 * - 提交成功清空表单、提示成功、触发 success 与关闭事件
 * - 业务 401（U2101）原位提示旧密码错误，不关闭弹窗、不清理登录态
 * - 防重复提交锁定
 */
import { createPinia, setActivePinia } from 'pinia'
import ElementPlus, { ElMessage } from 'element-plus'
import { mount, flushPromises } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const { changePasswordApiMock } = vi.hoisted(() => ({
  changePasswordApiMock: vi.fn(),
}))

vi.mock('@/api/user', () => ({
  changePassword: changePasswordApiMock,
  login: vi.fn(),
  logout: vi.fn(),
  register: vi.fn(),
  fetchMe: vi.fn(),
  updateMe: vi.fn(),
  fetchAvatar: vi.fn(),
  uploadAvatar: vi.fn(),
  deleteAvatar: vi.fn(),
}))

import ChangePasswordDialog from '@/components/ChangePasswordDialog.vue'
import { useAuthStore } from '@/stores/auth'
import { ApiError } from '@/utils/http'

function mountDialog(modelValue = true) {
  return mount(ChangePasswordDialog, {
    props: { modelValue },
    global: {
      plugins: [ElementPlus],
      stubs: {
        ElDialog: {
          name: 'ElDialog',
          props: ['modelValue'],
          emits: ['update:modelValue', 'closed'],
          template: '<div v-if="modelValue" class="el-dialog-stub"><slot /></div>',
        },
      },
    },
  })
}

async function fillForm(
  wrapper: ReturnType<typeof mountDialog>,
  oldPwd: string,
  newPwd: string,
  confirmPwd: string,
) {
  const inputs = wrapper.findAll('.field input')
  await inputs[0].setValue(oldPwd)
  await inputs[1].setValue(newPwd)
  await inputs[2].setValue(confirmPwd)
}

describe('ChangePasswordDialog', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    localStorage.clear()
    changePasswordApiMock.mockReset()
    vi.restoreAllMocks()
  })

  it('空表单提交：提示当前密码与新密码必填，不发起接口请求', async () => {
    const wrapper = mountDialog(true)
    await wrapper.find('form').trigger('submit')
    await flushPromises()

    const alerts = wrapper.findAll('[role="alert"]').map((n) => n.text())
    expect(alerts).toContain('请输入当前密码')
    expect(alerts).toContain('请输入新密码')
    expect(changePasswordApiMock).not.toHaveBeenCalled()
  })

  it('新密码不符合 8~50 位含字母数字无空白规则：原位拦截', async () => {
    const wrapper = mountDialog(true)

    // 7 位不足
    await fillForm(wrapper, 'OldPass123', 'abc1234', 'abc1234')
    await wrapper.find('form').trigger('submit')
    expect(wrapper.findAll('[role="alert"]').map((n) => n.text()).join('|')).toContain('不能少于')

    // 51 位超长
    const tooLong = `a1${'x'.repeat(49)}`
    await fillForm(wrapper, 'OldPass123', tooLong, tooLong)
    await wrapper.find('form').trigger('submit')
    expect(wrapper.findAll('[role="alert"]').map((n) => n.text()).join('|')).toContain('不能超过')

    // 缺数字
    await fillForm(wrapper, 'OldPass123', 'abcdefgh', 'abcdefgh')
    await wrapper.find('form').trigger('submit')
    expect(wrapper.findAll('[role="alert"]').map((n) => n.text()).join('|')).toContain('字母和数字')

    // 含空白
    await fillForm(wrapper, 'OldPass123', 'abcd 1234', 'abcd 1234')
    await wrapper.find('form').trigger('submit')
    expect(wrapper.findAll('[role="alert"]').map((n) => n.text()).join('|')).toContain('空格')

    expect(changePasswordApiMock).not.toHaveBeenCalled()
  })

  it('新旧密码相同拒绝；两次新密码不一致拒绝', async () => {
    const wrapper = mountDialog(true)

    // 新旧相同
    await fillForm(wrapper, 'SamePass123', 'SamePass123', 'SamePass123')
    await wrapper.find('form').trigger('submit')
    expect(wrapper.findAll('[role="alert"]').map((n) => n.text())).toContain('新密码不能与当前密码相同')

    // 确认密码不一致
    await fillForm(wrapper, 'OldPass123', 'NewPass123', 'NewPass456')
    await wrapper.find('form').trigger('submit')
    expect(wrapper.findAll('[role="alert"]').map((n) => n.text())).toContain('两次输入的新密码不一致')

    // 修改确认密码输入后即时清除行内错误
    await wrapper.findAll('.field input')[2].setValue('NewPass123')
    expect(wrapper.findAll('[role="alert"]')).toHaveLength(0)
    expect(changePasswordApiMock).not.toHaveBeenCalled()
  })

  it('提交成功：调用接口（silent: true）、清空表单、提示成功并关闭弹窗', async () => {
    changePasswordApiMock.mockResolvedValueOnce(undefined)
    const successSpy = vi.spyOn(ElMessage, 'success').mockImplementation(() => ({ close: () => {} }) as never)
    const wrapper = mountDialog(true)

    await fillForm(wrapper, 'OldPass123', 'NewPass123', 'NewPass123')
    await wrapper.find('form').trigger('submit')
    await flushPromises()

    expect(changePasswordApiMock).toHaveBeenCalledWith(
      { oldPassword: 'OldPass123', newPassword: 'NewPass123' },
      { silent: true },
    )
    expect(successSpy).toHaveBeenCalledWith('密码修改成功，下次登录请使用新密码')
    expect(wrapper.emitted('success')).toHaveLength(1)
    expect(wrapper.emitted('update:modelValue')?.at(-1)).toEqual([false])

    // 表单已清空
    const inputs = wrapper.findAll('.field input')
    expect((inputs[0].element as HTMLInputElement).value).toBe('')
    expect((inputs[1].element as HTMLInputElement).value).toBe('')
    expect((inputs[2].element as HTMLInputElement).value).toBe('')
  })

  it('业务 401（U2101）：原位提示当前密码不正确，不关闭弹窗且不清理登录态', async () => {
    const auth = useAuthStore()
    auth.accessToken = 'valid-token'
    auth.userInfo = { id: 1, username: 'alice', nickname: 'Alice', role: 'USER' }

    changePasswordApiMock.mockRejectedValueOnce(new ApiError('U2101', '原密码错误', 401))
    const wrapper = mountDialog(true)

    await fillForm(wrapper, 'WrongOld1', 'NewPass123', 'NewPass123')
    await wrapper.find('form').trigger('submit')
    await flushPromises()

    const oldField = wrapper.findAll('.field')[0]
    expect(oldField.find('[role="alert"]').text()).toBe('当前密码不正确，请重新输入')
    expect(wrapper.emitted('success')).toBeUndefined()
    expect(wrapper.emitted('update:modelValue')).toBeUndefined()
    expect(auth.isLoggedIn).toBe(true)
    expect(auth.accessToken).toBe('valid-token')
  })

  it('提交中锁定：并发触发提交仅发起一次请求', async () => {
    let resolveReq!: () => void
    changePasswordApiMock.mockImplementationOnce(
      () => new Promise<void>((r) => { resolveReq = r }),
    )
    vi.spyOn(ElMessage, 'success').mockImplementation(() => ({ close: () => {} }) as never)
    const wrapper = mountDialog(true)

    await fillForm(wrapper, 'OldPass123', 'NewPass123', 'NewPass123')
    await wrapper.find('form').trigger('submit')
    await wrapper.find('form').trigger('submit')
    expect(changePasswordApiMock).toHaveBeenCalledTimes(1)

    resolveReq()
    await flushPromises()
    expect(wrapper.emitted('success')).toHaveLength(1)
  })
})
