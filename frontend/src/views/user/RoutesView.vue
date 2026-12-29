<script setup lang="ts">
/**
 * U15 学习路线列表（B8）——官方路线卡片墙，随岗位联动（watch currentCode）
 */
import { onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { listRoutes } from '@/api/bank'
import type { RouteVO } from '@/api/types'
import EmptyState from '@/components/EmptyState.vue'
import PageHeader from '@/components/PageHeader.vue'
import { usePositionStore } from '@/stores/position'

const router = useRouter()
const pos = usePositionStore()

const loading = ref(false)
const error = ref('')
const routes = ref<RouteVO[]>([])

const LEVEL_META: Record<number, { label: string; cls: string }> = {
  1: { label: '入门', cls: 'lv-1' },
  2: { label: '进阶', cls: 'lv-2' },
  3: { label: '冲刺', cls: 'lv-3' },
}

function levelMeta(level: number): { label: string; cls: string } {
  return LEVEL_META[level] ?? { label: `Lv.${level}`, cls: 'lv-2' }
}

async function load(): Promise<void> {
  loading.value = true
  error.value = ''
  try {
    routes.value = await listRoutes(pos.currentCode)
  } catch {
    error.value = '学习路线加载失败，请稍后重试'
  } finally {
    loading.value = false
  }
}

function open(slug: string): void {
  void router.push({ name: 'route-detail', params: { slug } })
}

onMounted(load)
watch(() => pos.currentCode, load)
</script>

<template>
  <div class="routes-page">
    <PageHeader
      title="学习路线"
      :subtitle="`官方出品 · 按阶段循序渐进 · 当前岗位：${pos.current?.name ?? pos.currentCode}`"
    >
      <template #actions>
        <el-button @click="router.push('/collections')">浏览专题题单 →</el-button>
      </template>
    </PageHeader>

    <!-- 错误态 -->
    <div v-if="error" class="v2-card v2-card-pad error-box">
      <p class="muted">{{ error }}</p>
      <el-button size="small" type="primary" plain @click="load">重试</el-button>
    </div>

    <!-- 加载骨架 -->
    <div v-else-if="loading" class="grid route-grid">
      <div v-for="i in 6" :key="i" class="v2-card route-card">
        <div class="v2-skeleton sk-title" />
        <div class="v2-skeleton sk-line" />
        <div class="v2-skeleton sk-line short" />
      </div>
    </div>

    <!-- 空态 -->
    <EmptyState v-else-if="!routes.length" description="当前岗位暂无学习路线，换个岗位或稍后再来看看" glyph="🧭">
      <template #action>
        <el-button type="primary" plain @click="load">刷新看看</el-button>
      </template>
    </EmptyState>

    <!-- 路线卡片墙 -->
    <div v-else class="grid route-grid">
      <article
        v-for="r in routes"
        :key="r.id"
        class="v2-card route-card"
        role="button"
        tabindex="0"
        @click="open(r.slug)"
        @keyup.enter="open(r.slug)"
      >
        <div class="route-top">
          <h3 class="route-name">{{ r.name }}</h3>
          <span class="v2-tag level-badge" :class="levelMeta(r.level).cls">{{ levelMeta(r.level).label }}</span>
        </div>
        <p class="route-desc clamp-2">{{ r.description || '官方精选路线，按阶段循序渐进拿下目标岗位。' }}</p>
        <div class="route-meta">
          <span class="v2-tag v2-tag-brand">{{ r.stageCount }} 个阶段</span>
          <span class="v2-tag">{{ r.questionCount }} 题</span>
          <span class="v2-tag">约 {{ r.estDays }} 天</span>
        </div>
        <div class="route-foot muted small">查看阶段任务与我的进度 →</div>
      </article>
    </div>
  </div>
</template>

<style scoped>
.routes-page {
  max-width: none;
}

.error-box {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--v2-space-4);
}

.route-grid {
  grid-template-columns: repeat(auto-fill, minmax(340px, 1fr));
}
@media (max-width: 767px) {
  .route-grid {
    grid-template-columns: minmax(0, 1fr);
  }
}

.route-card {
  padding: var(--v2-space-5);
  cursor: pointer;
  display: flex;
  flex-direction: column;
  gap: var(--v2-space-3);
  transition: border-color 0.15s ease, box-shadow 0.15s ease, transform 0.15s ease;
}
.route-card:hover {
  border-color: var(--v2-brand);
  box-shadow: var(--v2-shadow-md);
  transform: translateY(-2px);
}

.route-top {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--v2-space-3);
}
.route-name {
  font-size: var(--v2-fs-4);
  font-weight: 700;
  color: var(--v2-text-1);
  line-height: var(--v2-lh-tight);
  min-width: 0;
}
.level-badge {
  flex-shrink: 0;
  font-weight: 600;
}
.lv-1 {
  background: var(--v2-success-weak);
  color: var(--v2-success);
}
.lv-2 {
  background: var(--v2-warning-weak);
  color: var(--v2-warning);
}
.lv-3 {
  background: var(--v2-danger-weak);
  color: var(--v2-danger);
}

.route-desc {
  color: var(--v2-text-2);
  font-size: var(--v2-fs-2);
  min-height: 2.6em;
}

.route-meta {
  display: flex;
  flex-wrap: wrap;
  gap: var(--v2-space-2);
}

.route-foot {
  border-top: 1px dashed var(--v2-border-2);
  padding-top: var(--v2-space-3);
  margin-top: auto;
}

/* 骨架占位 */
.sk-title {
  height: 20px;
  width: 60%;
}
.sk-line {
  height: 12px;
  width: 100%;
}
.sk-line.short {
  width: 40%;
}
.route-card .v2-skeleton + .v2-skeleton {
  margin-top: var(--v2-space-3);
}
</style>
