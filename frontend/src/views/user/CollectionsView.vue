<script setup lang="ts">
/**
 * U15 专题题单列表（B10）——按知识点 / 企业 / 场景组织的官方题单，随岗位联动
 */
import { onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { listCollections } from '@/api/bank'
import type { CollectionVO } from '@/api/types'
import EmptyState from '@/components/EmptyState.vue'
import PageHeader from '@/components/PageHeader.vue'
import { usePositionStore } from '@/stores/position'

const router = useRouter()
const pos = usePositionStore()

const loading = ref(false)
const error = ref('')
const collections = ref<CollectionVO[]>([])

async function load(): Promise<void> {
  loading.value = true
  error.value = ''
  try {
    collections.value = await listCollections(pos.currentCode)
  } catch {
    error.value = '题单加载失败，请稍后重试'
  } finally {
    loading.value = false
  }
}

function open(slug: string): void {
  void router.push({ name: 'collection-detail', params: { slug } })
}

onMounted(load)
watch(() => pos.currentCode, load)
</script>

<template>
  <div class="collections-page">
    <PageHeader
      title="专题题单"
      :subtitle="`按知识点 / 企业 / 场景组织的官方题单 · 当前岗位：${pos.current?.name ?? pos.currentCode}`"
    >
      <template #actions>
        <el-button @click="router.push('/routes')">查看学习路线 →</el-button>
      </template>
    </PageHeader>

    <div v-if="error" class="v2-card v2-card-pad error-box">
      <p class="muted">{{ error }}</p>
      <el-button size="small" type="primary" plain @click="load">重试</el-button>
    </div>

    <div v-else-if="loading" class="grid col-grid">
      <div v-for="i in 6" :key="i" class="v2-card pl-card">
        <div class="v2-skeleton sk-title" />
        <div class="v2-skeleton sk-line" />
        <div class="v2-skeleton sk-line short" />
      </div>
    </div>

    <EmptyState v-else-if="!collections.length" description="当前岗位暂无专题题单" glyph="📚">
      <template #action>
        <el-button type="primary" plain @click="load">刷新看看</el-button>
      </template>
    </EmptyState>

    <div v-else class="grid col-grid">
      <article
        v-for="c in collections"
        :key="c.id"
        class="v2-card pl-card"
        role="button"
        tabindex="0"
        @click="open(c.slug)"
        @keyup.enter="open(c.slug)"
      >
        <div class="pl-top">
          <span class="pl-ico" aria-hidden="true">🔥</span>
          <h3 class="pl-name">{{ c.name }}</h3>
        </div>
        <p class="pl-desc clamp-2">{{ c.description || '围绕一个主题精选的题目清单，适合集中突破。' }}</p>
        <div class="pl-foot">
          <span class="v2-tag v2-tag-brand">{{ c.questionCount }} 题</span>
          <span class="muted small">开始刷 →</span>
        </div>
      </article>
    </div>
  </div>
</template>

<style scoped>
.error-box {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--v2-space-4);
}

.col-grid {
  grid-template-columns: repeat(auto-fill, minmax(320px, 1fr));
}
@media (max-width: 767px) {
  .col-grid {
    grid-template-columns: minmax(0, 1fr);
  }
}

.pl-card {
  padding: var(--v2-space-5);
  cursor: pointer;
  display: flex;
  flex-direction: column;
  gap: var(--v2-space-3);
  transition: border-color 0.15s ease, box-shadow 0.15s ease, transform 0.15s ease;
}
.pl-card:hover {
  border-color: var(--v2-brand);
  box-shadow: var(--v2-shadow-md);
  transform: translateY(-2px);
}

.pl-top {
  display: flex;
  align-items: center;
  gap: var(--v2-space-3);
}
.pl-ico {
  width: 34px;
  height: 34px;
  border-radius: var(--v2-radius-sm);
  background: var(--v2-brand-weak);
  display: grid;
  place-items: center;
  flex-shrink: 0;
}
.pl-name {
  font-size: var(--v2-fs-4);
  font-weight: 700;
  color: var(--v2-text-1);
  min-width: 0;
}
.pl-desc {
  color: var(--v2-text-2);
  font-size: var(--v2-fs-2);
  min-height: 2.6em;
}
.pl-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  border-top: 1px dashed var(--v2-border-2);
  padding-top: var(--v2-space-3);
  margin-top: auto;
}

.sk-title {
  height: 20px;
  width: 55%;
}
.sk-line {
  height: 12px;
  width: 100%;
}
.sk-line.short {
  width: 40%;
}
.pl-card .v2-skeleton + .v2-skeleton {
  margin-top: var(--v2-space-3);
}
</style>
