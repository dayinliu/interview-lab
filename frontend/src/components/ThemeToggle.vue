<script setup lang="ts">
/**
 * 深浅色切换按钮（U21 深色模式全局入口）
 */
import { computed } from 'vue'
import { Moon, Sunny } from '@element-plus/icons-vue'
import { useThemeStore } from '@/stores/theme'

const theme = useThemeStore()
const isDark = computed(() => theme.isDark)
</script>

<template>
  <el-tooltip :content="isDark ? '切换到浅色模式' : '切换到深色模式'" placement="bottom">
    <button
      class="theme-toggle"
      type="button"
      :aria-label="isDark ? '切换到浅色模式' : '切换到深色模式'"
      @click="theme.toggle()"
    >
      <el-icon :size="18">
        <Sunny v-if="isDark" />
        <Moon v-else />
      </el-icon>
    </button>
  </el-tooltip>
</template>

<style scoped>
.theme-toggle {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 34px;
  height: 34px;
  border-radius: var(--v2-radius-full);
  border: 1px solid var(--v2-border-2);
  background: var(--v2-bg-card);
  color: var(--v2-text-2);
  cursor: pointer;
  transition: all 0.15s ease;
}
.theme-toggle:hover {
  border-color: var(--v2-brand);
  color: var(--v2-brand);
  background: var(--v2-brand-weak);
}
</style>
