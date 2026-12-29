<script setup lang="ts">
/**
 * U15 题单详情（B11）——题单信息 + 题目清单（可连跳详情 / 一键进入刷题）
 */
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { collectionDetail } from '@/api/bank'
import type { CollectionDetailVO } from '@/api/types'
import EmptyState from '@/components/EmptyState.vue'

const route = useRoute()
const router = useRouter()

const slug = computed(() => String(route.params.slug ?? ''))

const loading = ref(false)
const error = ref('')
const data = ref<CollectionDetailVO | null>(null)

async function load(): Promise<void> {
  loading.value = true
  error.value = ''
  try {
    data.value = await collectionDetail(slug.value)
  } catch {
    error.value = '题单详情加载失败，请稍后重试'
  } finally {
    loading.value = false
  }
}

function goQuestion(id: number): void {
  void router.push({ name: 'question-detail', params: { id } })
}

function goDrill(): void {
  void router.push({ name: 'drill' })
}

const diffLabel = (d: number): string => (d === 1 ? '简单' : d === 2 ? '中等' : '困难')
const freqLabel = (f: number): string => (f === 3 ? '高频' : f === 2 ? '常考' : '拓展')

onMounted(load)
</script>

<template>
  <div class="collection-detail-page">
    <div class="row-between back-bar">
      <el-button text @click="router.push({ name: 'collections' })">← 返回专题题单</el-button>
      <el-button size="small" type="primary" plain @click="goDrill">随机刷题练手感</el-button>
    </div>

    <div v-if="error" class="v2-card v2-card-pad error-box">
      <p class="muted">{{ error }}</p>
      <el-button size="small" type="primary" plain @click="load">重试</el-button>
    </div>

    <template v-else-if="loading">
      <div class="v2-card v2-card-pad head-skeleton">
        <div class="v2-skeleton sk-h1" />
        <div class="v2-skeleton sk-line" />
        <div class="v2-skeleton sk-line short" />
      </div>
    </template>

    <EmptyState v-else-if="!data" description="题单不存在或已下线" glyph="📚">
      <template #action>
        <el-button type="primary" @click="router.push({ name: 'collections' })">返回题单列表</el-button>
      </template>
    </EmptyState>

    <template v-else>
      <!-- 题单头卡 -->
      <header class="v2-card v2-card-pad head-card">
        <div class="row-between wrap">
          <div>
            <h1 class="head-name">{{ data.collection.name }}</h1>
            <p v-if="data.collection.description" class="muted small head-desc">{{ data.collection.description }}</p>
          </div>
          <div class="head-side">
            <span class="v2-tag v2-tag-brand">{{ data.collection.questionCount }} 题</span>
            <span class="tiny muted">官方题单 · {{ data.items.length }} 题在列</span>
          </div>
        </div>
      </header>

      <!-- 题目清单 -->
      <section class="v2-card">
        <div class="v2-card-hd">
          <h3>题目清单</h3>
          <span class="sub">点击任意题目进入 9 维题解详情</span>
        </div>
        <EmptyState v-if="!data.items.length" description="题单下暂无题目" glyph="📄" />
        <ul v-else class="pl-list">
          <li
            v-for="(item, i) in data.items"
            :key="item.id"
            class="pl-row"
            role="button"
            tabindex="0"
            @click="goQuestion(item.id)"
            @keyup.enter="goQuestion(item.id)"
          >
            <span class="pl-idx" aria-hidden="true">{{ i + 1 }}</span>
            <span class="pl-title flex1 truncate">{{ item.title }}</span>
            <span class="v2-tag hide-sm" :class="`diff-${item.difficulty}`">{{ diffLabel(item.difficulty) }}</span>
            <span class="v2-tag hide-sm" :class="`freq-${item.frequency}`">{{ freqLabel(item.frequency) }}</span>
            <span v-for="t in item.tags.slice(0, 2)" :key="t" class="v2-tag hide-sm">{{ t }}</span>
            <span class="tiny muted hide-sm">👁 {{ item.viewCount }}</span>
            <span class="pl-arrow muted" aria-hidden="true">→</span>
          </li>
        </ul>
      </section>
    </template>
  </div>
</template>

<style scoped>
.back-bar {
  margin-bottom: var(--v2-space-4);
}
.error-box {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--v2-space-4);
}

.head-skeleton .v2-skeleton + .v2-skeleton {
  margin-top: var(--v2-space-3);
}
.sk-h1 {
  height: 26px;
  width: 45%;
}
.sk-line {
  height: 12px;
  width: 100%;
}
.sk-line.short {
  width: 45%;
}

.head-card {
  margin-bottom: var(--v2-space-5);
}
.head-name {
  font-size: var(--v2-fs-6);
  font-weight: 700;
  color: var(--v2-text-1);
}
.head-desc {
  margin-top: var(--v2-space-2);
}
.head-side {
  display: flex;
  align-items: center;
  gap: var(--v2-space-3);
}

.pl-list {
  list-style: none;
  padding: var(--v2-space-2) var(--v2-space-4);
}
.pl-row {
  display: flex;
  align-items: center;
  gap: var(--v2-space-3);
  padding: 10px var(--v2-space-3);
  border-bottom: 1px dashed var(--v2-border-2);
  cursor: pointer;
  border-radius: var(--v2-radius-sm);
}
.pl-row:last-child {
  border-bottom: 0;
}
.pl-row:hover {
  background: var(--v2-bg-subtle);
}
.pl-row:hover .pl-title {
  color: var(--v2-brand);
}
.pl-idx {
  width: 26px;
  height: 26px;
  border-radius: var(--v2-radius-sm);
  background: var(--v2-bg-subtle);
  color: var(--v2-text-3);
  display: grid;
  place-items: center;
  font-size: var(--v2-fs-1);
  flex-shrink: 0;
  font-variant-numeric: tabular-nums;
}
.pl-title {
  color: var(--v2-text-1);
  font-size: var(--v2-fs-3);
}
.pl-arrow {
  flex-shrink: 0;
}

.diff-1 {
  background: var(--v2-success-weak);
  color: var(--v2-success);
  border-color: transparent;
}
.diff-2 {
  background: var(--v2-warning-weak);
  color: var(--v2-warning);
  border-color: transparent;
}
.diff-3 {
  background: var(--v2-danger-weak);
  color: var(--v2-danger);
  border-color: transparent;
}
.freq-3 {
  color: var(--v2-frequency-high);
  font-weight: 600;
}
.freq-2 {
  color: var(--v2-frequency-mid);
}
.freq-1 {
  color: var(--v2-frequency-low);
}
</style>
