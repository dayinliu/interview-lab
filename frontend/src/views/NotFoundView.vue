<script setup lang="ts">
import { useRouter } from 'vue-router'
import EmptyState from '@/components/EmptyState.vue'

const router = useRouter()
</script>

<template>
  <div class="nf-wrap v2-container">
    <EmptyState glyph="404" description="页面不存在或已被移除">
      <template #action>
        <el-button type="primary" @click="router.push('/')">回到工作台</el-button>
      </template>
    </EmptyState>
  </div>
</template>

<style scoped>
.nf-wrap {
  display: grid;
  place-items: center;
  min-height: 60vh;
}
</style>
