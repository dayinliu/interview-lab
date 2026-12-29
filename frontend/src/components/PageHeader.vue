<script setup lang="ts">
/**
 * 页头：标题 + 副标题 + 右侧动作区
 */
import { computed, useSlots } from 'vue'

defineProps<{
  title: string
  subtitle?: string
}>()

const slots = useSlots()
const hasActions = computed(() => Boolean(slots.actions))
</script>

<template>
  <header class="page-header">
    <div class="ph-main">
      <div class="ph-titles">
        <h1 class="ph-title">{{ title }}</h1>
        <p v-if="subtitle" class="ph-subtitle">{{ subtitle }}</p>
      </div>
      <slot name="extra" />
    </div>
    <div v-if="hasActions" class="ph-actions">
      <slot name="actions" />
    </div>
  </header>
</template>

<style scoped>
.page-header {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: var(--v2-space-4);
  margin-bottom: var(--v2-space-5);
  flex-wrap: wrap;
}
.ph-main {
  display: flex;
  align-items: center;
  gap: var(--v2-space-4);
  min-width: 0;
}
.ph-titles {
  min-width: 0;
}
.ph-title {
  font-size: var(--v2-fs-6);
  font-weight: 700;
  line-height: var(--v2-lh-tight);
  color: var(--v2-text-1);
  margin: 0;
}
.ph-subtitle {
  margin: var(--v2-space-1) 0 0;
  color: var(--v2-text-3);
  font-size: var(--v2-fs-2);
}
.ph-actions {
  display: flex;
  align-items: center;
  gap: var(--v2-space-2);
  flex-wrap: wrap;
}
</style>
