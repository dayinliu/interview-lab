<script setup lang="ts">
/**
 * 修改密码对话框（A7）
 * - 纵向三字段：当前密码 / 新密码 / 确认新密码，支持显隐与正确 autocomplete，回车提交、防重复；
 * - 新密码规则与后端 AccountPolicy 一致（8～50 位、含字母和数字、无空白），新旧不得相同；
 * - 行内错误定位到字段（错旧密码 401 U2101 由 http 层按业务错误处理，不刷新不清会话）；
 * - 打开 / 取消 / 关闭 / 成功均清空密码，成功提示不重复。
 */
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { ApiError } from '@/utils/http'
import { useAuthStore } from '@/stores/auth'
import { PASSWORD_RULE_TEXT, isSameAsOld, validateNewPassword } from '@/utils/password'

const props = defineProps<{ modelValue: boolean }>()
const emit = defineEmits<{
  (e: 'update:modelValue', v: boolean): void
  (e: 'success'): void
}>()

const auth = useAuthStore()

const visible = computed({
  get: () => props.modelValue,
  set: (v: boolean) => emit('update:modelValue', v),
})

const form = reactive({ oldPassword: '', newPassword: '', confirmPassword: '' })
const errors = reactive({ oldPassword: '', newPassword: '', confirmPassword: '' })
const submitting = ref(false)

function clearAll(): void {
  form.oldPassword = ''
  form.newPassword = ''
  form.confirmPassword = ''
  errors.oldPassword = ''
  errors.newPassword = ''
  errors.confirmPassword = ''
}

watch(
  () => props.modelValue,
  (open) => {
    if (open) clearAll() // 打开即为空（PW01：输入取消后重开字段为空）
  },
)

function validate(): boolean {
  errors.oldPassword = form.oldPassword ? '' : '请输入当前密码'
  const nextErr = validateNewPassword(form.newPassword)
  errors.newPassword = nextErr ?? (isSameAsOld(form.oldPassword, form.newPassword) ? '新密码不能与当前密码相同' : '')
  if (!errors.newPassword && !form.confirmPassword) errors.confirmPassword = '请再次输入新密码'
  else if (!errors.newPassword && form.confirmPassword !== form.newPassword) errors.confirmPassword = '两次输入的新密码不一致'
  else errors.confirmPassword = ''
  return !errors.oldPassword && !errors.newPassword && !errors.confirmPassword
}

/** 输入即清除该字段行内错误 */
function onInput(field: keyof typeof errors): void {
  errors[field] = ''
}

async function submit(): Promise<void> {
  if (submitting.value) return
  if (!validate()) return
  submitting.value = true
  try {
    // silent：错误在行内展示，不经全局 toast（避免重复反馈）
    await auth.changePassword(form.oldPassword, form.newPassword, { silent: true })
    ElMessage.success('密码修改成功，下次登录请使用新密码')
    clearAll()
    emit('success')
    visible.value = false
  } catch (err) {
    if (err instanceof ApiError) {
      if (err.code === 'U2101') {
        // 旧密码错误：定位到当前密码字段（http 层已保证不触发刷新/清会话）
        errors.oldPassword = '当前密码不正确，请重新输入'
      } else if (err.code === 'U1102') {
        errors.newPassword = err.message || `新密码需${PASSWORD_RULE_TEXT}`
      } else {
        errors.newPassword = err.message
      }
    } else {
      errors.newPassword = '网络异常，请稍后重试'
    }
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <el-dialog
    v-model="visible"
    title="修改登录密码"
    width="min(420px, 94vw)"
    :close-on-click-modal="false"
    :close-on-press-escape="!submitting"
    :show-close="!submitting"
    append-to-body
    @closed="clearAll"
  >
    <form class="pwd-form" @submit.prevent="submit">
      <p class="small muted rule-line">新密码需{{ PASSWORD_RULE_TEXT }}。</p>

      <div class="field">
        <label class="field-label" for="pwd-old">当前密码</label>
        <el-input
          id="pwd-old"
          v-model="form.oldPassword"
          type="password"
          show-password
          autocomplete="current-password"
          placeholder="输入当前密码"
          :class="{ 'is-error': errors.oldPassword }"
          @input="onInput('oldPassword')"
        />
        <p v-if="errors.oldPassword" class="field-error" role="alert">{{ errors.oldPassword }}</p>
      </div>

      <div class="field">
        <label class="field-label" for="pwd-new">新密码</label>
        <el-input
          id="pwd-new"
          v-model="form.newPassword"
          type="password"
          show-password
          autocomplete="new-password"
          placeholder="输入新密码"
          :class="{ 'is-error': errors.newPassword }"
          @input="onInput('newPassword')"
        />
        <p v-if="errors.newPassword" class="field-error" role="alert">{{ errors.newPassword }}</p>
      </div>

      <div class="field">
        <label class="field-label" for="pwd-confirm">确认新密码</label>
        <el-input
          id="pwd-confirm"
          v-model="form.confirmPassword"
          type="password"
          show-password
          autocomplete="new-password"
          placeholder="再次输入新密码"
          :class="{ 'is-error': errors.confirmPassword }"
          @input="onInput('confirmPassword')"
        />
        <p v-if="errors.confirmPassword" class="field-error" role="alert">{{ errors.confirmPassword }}</p>
      </div>

      <div class="form-actions">
      <el-button native-type="button" :disabled="submitting" @click="visible = false">取消</el-button>
        <el-button type="primary" native-type="submit" :loading="submitting">确认修改</el-button>
      </div>
    </form>
  </el-dialog>
</template>

<style scoped>
.pwd-form {
  display: flex;
  flex-direction: column;
  gap: var(--v2-space-4);
}
.rule-line {
  margin: 0;
}
.field {
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.field-label {
  font-size: var(--v2-fs-2);
  color: var(--v2-text-2);
}
.field-error {
  margin: 0;
  font-size: var(--v2-fs-1);
  color: var(--v2-danger);
}
.is-error :deep(.el-input__wrapper) {
  box-shadow: 0 0 0 1px var(--v2-danger) inset;
}
.form-actions {
  display: flex;
  justify-content: flex-end;
  gap: var(--v2-space-2);
  margin-top: var(--v2-space-2);
}
</style>
