<script setup lang="ts">
/**
 * U10 学习进度 / 学习记录（L5 分页列表 + L6 状态流转）
 * - 状态筛选：全部 / 未学 / 已掌握 / 待复习；岗位跟随 usePositionStore
 * - 行内直接流转学习状态（L6 不增加阅读次数）
 */
import { onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { listRecords, updateLearnStatus } from '@/api/learning'
import type { LearnStatus, RecordVO } from '@/api/types'
import EmptyState from '@/components/EmptyState.vue'
import PageHeader from '@/components/PageHeader.vue'
import { usePositionStore } from '@/stores/position'

const router = useRouter()
const pos = usePositionStore()

const loading = ref(false)
const error = ref('')
const items = ref<RecordVO[]>([])
const total = ref(0)
const page = ref(1)
const size = ref(20)
/** '' 全部 / 0 未学 / 1 已掌握 / 2 待复习 */
const status = ref<LearnStatus | ''>('')

const STATUS_OPTS: { value: LearnStatus; label: string }[] = [
  { value: 0, label: '未学' },
  { value: 1, label: '已掌握' },
  { value: 2, label: '待复习' },
]

async function load(): Promise<void> {
  loading.value = true
  error.value = ''
  try {
    const res = await listRecords({
      page: page.value,
      size: size.value,
      status: status.value === '' ? undefined : status.value,
      position: pos.currentCode,
    })
    items.value = res.list
    total.value = res.total
  } catch {
    error.value = '学习记录加载失败，请稍后重试'
  } finally {
    loading.value = false
  }
}

function setStatusFilter(v: LearnStatus | ''): void {
  status.value = v
  page.value = 1
  void load()
}

function onSizeChange(): void {
  page.value = 1
  void load()
}

/** 行内修改学习状态（乐观更新，失败回滚由 reload 兜底） */
async function changeStatus(row: RecordVO, next: LearnStatus): Promise<void> {
  const prev = row.status
  if (prev === next) return
  row.status = next
  try {
    await updateLearnStatus(row.questionId, next)
    ElMessage.success(`已标记为「${next === 1 ? '已掌握' : next === 2 ? '待复习' : '未学'}」`)
  } catch {
    row.status = prev
  }
}

function goQuestion(id: number): void {
  void router.push({ name: 'question-detail', params: { id } })
}

function fmtTime(iso?: string): string {
  if (!iso) return '—'
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return iso
  const p = (n: number): string => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`
}

const diffLabel = (d: number): string => (d === 1 ? '简单' : d === 2 ? '中等' : '困难')
const statusLabel = (s: LearnStatus): string => (s === 1 ? '已掌握' : s === 2 ? '待复习' : '未学')

onMounted(load)
watch(() => pos.currentCode, () => {
  page.value = 1
  void load()
})
</script>

<template>
  <div class="records-page">
    <PageHeader
      title="学习进度"
      :subtitle="`阅读过的题目都会留档 · 共 ${total} 条记录 · 当前岗位：${pos.current?.name ?? pos.currentCode}`"
    >
      <template #actions>
        <el-radio-group :model-value="status" size="small" @change="(v: LearnStatus | '') => setStatusFilter(v)">
          <el-radio-button :value="''">全部</el-radio-button>
          <el-radio-button :value="2">待复习</el-radio-button>
          <el-radio-button :value="1">已掌握</el-radio-button>
          <el-radio-button :value="0">未学</el-radio-button>
        </el-radio-group>
      </template>
    </PageHeader>

    <div v-if="error" class="v2-card v2-card-pad error-box">
      <p class="muted">{{ error }}</p>
      <el-button size="small" type="primary" plain @click="load">重试</el-button>
    </div>

    <!-- 加载骨架 -->
    <div v-else-if="loading" class="v2-card list-card">
      <div v-for="i in Math.min(size, 8)" :key="i" class="sk-row">
        <div class="v2-skeleton sk-line" />
      </div>
    </div>

    <div v-else class="v2-card list-card">
      <EmptyState v-if="!items.length" description="还没有学习记录，先去题库读两道题吧" glyph="📖">
        <template #action>
          <el-button type="primary" @click="router.push('/bank')">进入题库中心</el-button>
        </template>
      </EmptyState>

      <ul v-else class="rec-list">
        <li v-for="row in items" :key="row.questionId" class="rec-row">
          <div class="rec-main flex1" role="button" tabindex="0" @click="goQuestion(row.questionId)" @keyup.enter="goQuestion(row.questionId)">
            <span class="rec-title truncate">{{ row.title }}</span>
            <div class="row wrap tiny muted" style="gap: var(--v2-space-3); margin-top: 4px">
              <span class="v2-tag" :class="`diff-${row.difficulty}`">{{ diffLabel(row.difficulty) }}</span>
              <span>读过 {{ row.readCount }} 次</span>
              <span>最近阅读 {{ fmtTime(row.lastReadAt) }}</span>
            </div>
          </div>
          <div class="rec-side">
            <el-tag
              size="small"
              :type="row.status === 1 ? 'success' : row.status === 2 ? 'warning' : 'info'"
              effect="light"
            >
              {{ statusLabel(row.status) }}
            </el-tag>
            <el-select
              size="small"
              class="rec-status"
              :model-value="row.status"
              aria-label="修改学习状态"
              @change="(v: LearnStatus) => changeStatus(row, v)"
            >
              <el-option v-for="o in STATUS_OPTS" :key="o.value" :value="o.value" :label="`改为${o.label}`" />
            </el-select>
          </div>
        </li>
      </ul>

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
.rec-list {
  list-style: none;
  padding: var(--v2-space-2) var(--v2-space-4);
}
.rec-row {
  display: flex;
  align-items: center;
  gap: var(--v2-space-4);
  padding: 11px var(--v2-space-3);
  border-bottom: 1px dashed var(--v2-border-2);
}
.rec-row:last-child {
  border-bottom: 0;
}
.rec-main {
  cursor: pointer;
  min-width: 0;
}
.rec-main:hover .rec-title {
  color: var(--v2-brand);
}
.rec-title {
  color: var(--v2-text-1);
  font-weight: 600;
  display: block;
}
.rec-side {
  display: flex;
  align-items: center;
  gap: var(--v2-space-3);
  flex-shrink: 0;
}
.rec-status {
  width: 118px;
}

.sk-row {
  padding: 14px var(--v2-space-4);
}
.sk-row + .sk-row {
  border-top: 1px solid var(--v2-border-2);
}
.sk-line {
  height: 14px;
  width: 60%;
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

@media (max-width: 767px) {
  .rec-row {
    flex-direction: column;
    align-items: stretch;
  }
  .rec-side {
    justify-content: flex-end;
  }
}
</style>
