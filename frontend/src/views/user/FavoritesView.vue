<script setup lang="ts">
/**
 * U9 我的收藏（L2 标准分页——修复 1.0 收藏分页缺陷 / L4 取消收藏）
 */
import { onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { listFavorites, removeFavorite } from '@/api/learning'
import type { FavoriteVO } from '@/api/types'
import EmptyState from '@/components/EmptyState.vue'
import PageHeader from '@/components/PageHeader.vue'
import { usePositionStore } from '@/stores/position'

const router = useRouter()
const pos = usePositionStore()

const loading = ref(false)
const error = ref('')
const items = ref<FavoriteVO[]>([])
const total = ref(0)
const page = ref(1)
const size = ref(20)

async function load(): Promise<void> {
  loading.value = true
  error.value = ''
  try {
    const res = await listFavorites({ page: page.value, size: size.value, position: pos.currentCode })
    items.value = res.list
    total.value = res.total
  } catch {
    error.value = '收藏加载失败，请稍后重试'
  } finally {
    loading.value = false
  }
}

function onSizeChange(): void {
  page.value = 1
  void load()
}

async function unfav(item: FavoriteVO): Promise<void> {
  try {
    await ElMessageBox.confirm(`取消收藏「${item.title}」？`, '取消收藏', {
      type: 'warning',
      confirmButtonText: '取消收藏',
      cancelButtonText: '保留',
    })
  } catch {
    return
  }
  try {
    await removeFavorite(item.questionId)
    ElMessage.success('已取消收藏')
    // 末页删完自动回退一页，保持列表不空转
    if (items.value.length === 1 && page.value > 1) page.value -= 1
    void load()
  } catch {
    /* 错误提示由 http 全局处理 */
  }
}

function goQuestion(id: number): void {
  void router.push({ name: 'question-detail', params: { id } })
}

function fmtTime(iso: string): string {
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return iso
  const p = (n: number): string => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`
}

const diffLabel = (d: number): string => (d === 1 ? '简单' : d === 2 ? '中等' : '困难')

onMounted(load)
watch(() => pos.currentCode, () => {
  page.value = 1
  void load()
})
</script>

<template>
  <div class="favorites-page">
    <PageHeader
      title="我的收藏"
      :subtitle="`重点题随时回看 · 共 ${total} 道收藏 · 当前岗位：${pos.current?.name ?? pos.currentCode}`"
    >
      <template #actions>
        <el-button @click="router.push('/bank')">去题库收藏更多</el-button>
      </template>
    </PageHeader>

    <div v-if="error" class="v2-card v2-card-pad error-box">
      <p class="muted">{{ error }}</p>
      <el-button size="small" type="primary" plain @click="load">重试</el-button>
    </div>

    <!-- 加载骨架 -->
    <div v-else-if="loading" class="v2-card list-card">
      <div v-for="i in Math.min(size, 6)" :key="i" class="sk-row">
        <div class="v2-skeleton sk-line" />
      </div>
    </div>

    <div v-else class="v2-card list-card">
      <EmptyState v-if="!items.length" description="还没有收藏任何题目，去题库看到好题就标星吧" glyph="⭐">
        <template #action>
          <el-button type="primary" @click="router.push('/bank')">进入题库中心</el-button>
        </template>
      </EmptyState>

      <ul v-else class="fav-list">
        <li
          v-for="item in items"
          :key="item.questionId"
          class="fav-row"
          role="button"
          tabindex="0"
          @click="goQuestion(item.questionId)"
          @keyup.enter="goQuestion(item.questionId)"
        >
          <span class="fav-star" aria-hidden="true">★</span>
          <span class="fav-title flex1 truncate">{{ item.title }}</span>
          <span class="v2-tag" :class="`diff-${item.difficulty}`">{{ diffLabel(item.difficulty) }}</span>
          <span class="v2-tag hide-sm">{{ item.positionCode.toUpperCase() }}</span>
          <span class="tiny muted hide-sm">收藏于 {{ fmtTime(item.favoritedAt) }}</span>
          <el-button size="small" text type="danger" class="fav-remove" @click.stop="unfav(item)">取消收藏</el-button>
        </li>
      </ul>

      <!-- 真分页（L2 PageResult） -->
      <div v-if="total > size" class="pager">
        <el-pagination
          v-model:current-page="page"
          v-model:page-size="size"
          background
          layout="total, prev, pager, next, sizes"
          :total="total"
          :page-sizes="[20, 50, 100]"
          @current-change="load"
          @size-change="onSizeChange"
        />
      </div>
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

.list-card {
  overflow: hidden;
}
.fav-list {
  list-style: none;
  padding: var(--v2-space-2) var(--v2-space-4);
}
.fav-row {
  display: flex;
  align-items: center;
  gap: var(--v2-space-3);
  padding: 11px var(--v2-space-3);
  border-bottom: 1px dashed var(--v2-border-2);
  cursor: pointer;
  border-radius: var(--v2-radius-sm);
}
.fav-row:last-child {
  border-bottom: 0;
}
.fav-row:hover {
  background: var(--v2-bg-subtle);
}
.fav-row:hover .fav-title {
  color: var(--v2-brand);
}
.fav-star {
  color: var(--v2-warning);
  flex-shrink: 0;
}
.fav-title {
  color: var(--v2-text-1);
}
.fav-remove {
  flex-shrink: 0;
}

.sk-row {
  padding: 14px var(--v2-space-4);
}
.sk-row + .sk-row {
  border-top: 1px solid var(--v2-border-2);
}
.sk-line {
  height: 14px;
  width: 70%;
}

.pager {
  display: flex;
  justify-content: center;
  padding: var(--v2-space-4);
  border-top: 1px solid var(--v2-border-2);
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
</style>
