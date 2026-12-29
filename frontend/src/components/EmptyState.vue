<script setup lang="ts">
/**
 * 空状态组件
 */
import { computed, useSlots } from 'vue'

withDefaults(
  defineProps<{
    description?: string
    /** 简单的图形标识（用字符拼出，避免引入图片资源） */
    glyph?: string
  }>(),
  { description: '暂无数据', glyph: '◌' },
)

const slots = useSlots()
const hasAction = computed(() => Boolean(slots.action))
</script>

<template>
  <div class="empty-state">
    <div class="empty-glyph" aria-hidden="true">{{ glyph }}</div>
    <p class="empty-desc">{{ description }}</p>
    <div v-if="hasAction" class="empty-action">
      <slot name="action" />
    </div>
  </div>
</template>

<style scoped>
.empty-state {
  display: grid;
  place-items: center;
  gap: var(--v2-space-2);
  padding: var(--v2-space-8) var(--v2-space-6);
  text-align: center;
}
.empty-glyph {
  width: 56px;
  height: 56px;
  display: grid;
  place-items: center;
  font-size: var(--v2-fs-6);
  color: var(--v2-text-4);
  background: var(--v2-bg-subtle);
  border-radius: var(--v2-radius-full);
}
.empty-desc {
  color: var(--v2-text-3);
  font-size: var(--v2-fs-3);
  margin: 0;
}
.empty-action {
  margin-top: var(--v2-space-2);
}
</style>
