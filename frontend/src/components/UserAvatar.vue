<script setup lang="ts">
/**
 * 统一账号头像组件（用户端 / 管理端顶栏、个人中心概览共用）
 * - 读取 auth.userInfo.avatar（已保存值）：本人头像接口经鉴权取内容后渲染，历史外链直接渲染；
 * - 加载失败 / 无头像回退昵称首字；头像版本变更（?v=N）自动刷新，换号不串图；
 * - 概览只展示已保存值，编辑预览由编辑区单独承载。
 */
import { computed, ref, watch } from 'vue'
import { useAuthStore } from '@/stores/auth'
import { resolveAvatar } from '@/utils/avatarCache'

const props = withDefaults(
  defineProps<{
    /** 像素尺寸（正方形） */
    size?: number
    /** 无障碍描述 */
    alt?: string
  }>(),
  { size: 28, alt: '用户头像' },
)

const auth = useAuthStore()
const resolvedSrc = ref('')
const failed = ref(false)

const fallbackChar = computed(() => (auth.nickname || auth.userInfo?.username || '友').slice(0, 1))

let sequence = 0
async function reload(): Promise<void> {
  const request = ++sequence
  const url = auth.avatar
  failed.value = false
  resolvedSrc.value = ''
  if (!url) return
  try {
    const src = await resolveAvatar(url, auth.userInfo?.id)
    if (request !== sequence) return
    if (src) resolvedSrc.value = src
    else failed.value = true
  } catch {
    if (request === sequence) failed.value = true
  }
}

watch(
  () => [auth.userInfo?.id, auth.avatar] as const,
  () => void reload(),
  { immediate: true },
)
</script>

<template>
  <span
    class="user-avatar"
    :style="{ width: `${props.size}px`, height: `${props.size}px`, fontSize: `${Math.max(11, Math.round(props.size * 0.44))}px` }"
    :aria-label="props.alt"
    role="img"
  >
    <img v-if="resolvedSrc && !failed" :src="resolvedSrc" :alt="props.alt" @error="failed = true" />
    <span v-else class="user-avatar-fallback" aria-hidden="true">{{ fallbackChar }}</span>
  </span>
</template>

<style scoped>
.user-avatar {
  display: inline-grid;
  place-items: center;
  border-radius: var(--v2-radius-full);
  overflow: hidden;
  background: var(--v2-brand);
  color: var(--v2-on-brand);
  flex-shrink: 0;
  user-select: none;
}
.user-avatar img {
  width: 100%;
  height: 100%;
  object-fit: cover;
  display: block;
}
.user-avatar-fallback {
  font-weight: 600;
  line-height: 1;
}
</style>
