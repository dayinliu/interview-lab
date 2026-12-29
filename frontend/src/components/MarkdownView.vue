<script setup lang="ts">
/**
 * Markdown 渲染容器（9 维题解 / 笔记 / AI 回答）
 * 内部经 renderMarkdown() 完成高亮 + DOMPurify 净化，样式走 global.css 的 .md-view。
 */
import { computed } from 'vue'
import { renderMarkdown } from '@/utils/markdown'

const props = withDefaults(
  defineProps<{
    content: string | null | undefined
    /** 空内容时的提示文案 */
    emptyText?: string
  }>(),
  { emptyText: '暂无内容' },
)

const html = computed(() => renderMarkdown(props.content ?? ''))
const hasContent = computed(() => Boolean(props.content && props.content.trim()))
</script>

<template>
  <div v-if="hasContent" class="md-view" v-html="html" />
  <div v-else class="md-view md-empty">{{ emptyText }}</div>
</template>

<style scoped>
.md-empty {
  color: var(--v2-text-4);
  font-size: var(--v2-fs-2);
}
</style>
