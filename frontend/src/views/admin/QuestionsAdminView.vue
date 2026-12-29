<script setup lang="ts">
/**
 * A2 题目管理（B12/B16/B17）：高密度管理表
 * - 多维筛选：关键词 / 岗位 / 分类 / 上架状态 / 质检状态（服务端）+ 难度（当前页过滤）
 * - 上架门禁：qc=1 且 score≥80（B1103 → 友好提示并引导质检工作台）
 * - 上架中禁删（B4104）、新建/编辑跳转 A3 编辑器、分页
 * 支持从驾驶舱待办携带 query（qStatus/qcStatus）进入并自动应用筛选。
 */
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Delete, Edit, Plus, Search, Upload } from '@element-plus/icons-vue'
import PageHeader from '@/components/PageHeader.vue'
import EmptyState from '@/components/EmptyState.vue'
import { adminDeleteQuestion, adminListQuestions, adminSetQuestionStatus, listCategories } from '@/api/bank'
import { ApiError } from '@/utils/http'
import type { CategoryVO, Difficulty, QuestionAdminVO } from '@/api/types'
import { usePositionStore } from '@/stores/position'

const route = useRoute()
const router = useRouter()
const positionStore = usePositionStore()

const loading = ref(false)
const rows = ref<QuestionAdminVO[]>([])
const total = ref(0)
const page = ref(1)
const size = ref(20)

const filters = reactive({
  keyword: '',
  position: '',
  category: '',
  qStatus: '' as '' | 0 | 1 | 2,
  qcStatus: '' as '' | 0 | 1 | 2,
  /** 难度筛选（B12 服务端未支持，当前页过滤） */
  difficulty: '' as '' | Difficulty,
})

const categories = ref<CategoryVO[]>([])

const qStatusOptions: { value: '' | 0 | 1 | 2; label: string }[] = [
  { value: '', label: '状态全部' },
  { value: 0, label: '草稿' },
  { value: 1, label: '已上架' },
  { value: 2, label: '已下架' },
]
const qcStatusOptions: { value: '' | 0 | 1 | 2; label: string }[] = [
  { value: '', label: '质检全部' },
  { value: 0, label: '未检' },
  { value: 1, label: '通过' },
  { value: 2, label: '有问题' },
]
const difficultyOptions: { value: '' | Difficulty; label: string }[] = [
  { value: '', label: '难度全部' },
  { value: 1, label: '简单' },
  { value: 2, label: '中等' },
  { value: 3, label: '困难' },
]

/** 当前页难度过滤后的展示行 */
const displayRows = computed<QuestionAdminVO[]>(() =>
  filters.difficulty === '' ? rows.value : rows.value.filter((r) => r.difficulty === filters.difficulty),
)

async function load(): Promise<void> {
  loading.value = true
  try {
    const res = await adminListQuestions({
      page: page.value,
      size: size.value,
      keyword: filters.keyword.trim() || undefined,
      position: filters.position || undefined,
      category: filters.category || undefined,
      qStatus: filters.qStatus === '' ? undefined : filters.qStatus,
      qcStatus: filters.qcStatus === '' ? undefined : filters.qcStatus,
    })
    rows.value = res.list
    total.value = res.total
  } catch {
    /* 全局提示 */
  } finally {
    loading.value = false
  }
}

async function loadCategories(): Promise<void> {
  filters.category = ''
  categories.value = []
  if (!filters.position) return
  try {
    categories.value = await listCategories(filters.position)
  } catch {
    /* 全局提示 */
  }
}

function search(): void {
  page.value = 1
  void load()
}

function resetFilters(): void {
  filters.keyword = ''
  filters.position = ''
  filters.category = ''
  filters.qStatus = ''
  filters.qcStatus = ''
  filters.difficulty = ''
  search()
}

/* 驾驶舱待办跳转携带的筛选参数 */
function applyQueryFilters(): void {
  const qs = route.query.qStatus
  const qc = route.query.qcStatus
  const parse = (v: unknown): 0 | 1 | 2 | '' =>
    v === '0' || v === '1' || v === '2' ? (Number(v) as 0 | 1 | 2) : ''
  if (qs !== undefined) filters.qStatus = parse(qs)
  if (qc !== undefined) filters.qcStatus = parse(qc)
}

onMounted(async () => {
  applyQueryFilters()
  try {
    await positionStore.fetchPositions()
  } catch {
    /* 全局提示 */
  }
  await load()
})

/* ---------------- 展示映射 ---------------- */

const DIFF_TEXT: Record<Difficulty, string> = { 1: '简单', 2: '中等', 3: '困难' }
const DIFF_TAG: Record<Difficulty, 'success' | 'warning' | 'danger'> = { 1: 'success', 2: 'warning', 3: 'danger' }
const Q_STATUS: Record<0 | 1 | 2, { label: string; tag: 'info' | 'success' | 'warning' }> = {
  0: { label: '草稿', tag: 'info' },
  1: { label: '已上架', tag: 'success' },
  2: { label: '已下架', tag: 'warning' },
}
const QC_STATUS: Record<0 | 1 | 2, { label: string; tag: 'info' | 'success' | 'danger' }> = {
  0: { label: '未检', tag: 'info' },
  1: { label: '通过', tag: 'success' },
  2: { label: '有问题', tag: 'danger' },
}

function statusOf(row: QuestionAdminVO): { label: string; tag: 'info' | 'success' | 'warning' } {
  return Q_STATUS[row.status] ?? { label: `未知(${row.status})`, tag: 'info' }
}
function qcOf(row: QuestionAdminVO): { label: string; tag: 'info' | 'success' | 'danger' } {
  return QC_STATUS[row.qcStatus] ?? { label: `未知(${row.qcStatus})`, tag: 'info' }
}

/* ---------------- 状态流转 / 删除 / 编辑 ---------------- */

async function publish(row: QuestionAdminVO): Promise<void> {
  try {
    await adminSetQuestionStatus(row.id, 1)
    ElMessage.success(`题目 #${row.id} 已上架`)
    void load()
  } catch (e) {
    if (e instanceof ApiError && String(e.code) === 'B1103') {
      ElMessage({
        type: 'warning',
        duration: 5000,
        message: `上架被质检门禁拦截（B1103）：${e.message}。请前往「质检工作台」修复后重试。`,
      })
    }
  }
}

async function unpublish(row: QuestionAdminVO): Promise<void> {
  try {
    await ElMessageBox.confirm(`确认下架题目 #${row.id}「${row.title}」？用户端将不可见。`, '下架确认', {
      confirmButtonText: '确认下架',
      cancelButtonText: '取消',
      type: 'warning',
    })
  } catch {
    return
  }
  try {
    await adminSetQuestionStatus(row.id, 2)
    ElMessage.success(`题目 #${row.id} 已下架`)
    void load()
  } catch {
    /* 全局提示 */
  }
}

async function remove(row: QuestionAdminVO): Promise<void> {
  if (row.status === 1) {
    ElMessage.warning('上架中的题目禁止删除（B4104），请先下架')
    return
  }
  try {
    await ElMessageBox.confirm(`确认物理删除题目 #${row.id}「${row.title}」？该操作不可恢复。`, '删除确认', {
      confirmButtonText: '确认删除',
      cancelButtonText: '取消',
      type: 'error',
    })
  } catch {
    return
  }
  try {
    await adminDeleteQuestion(row.id)
    ElMessage.success(`题目 #${row.id} 已删除`)
    void load()
  } catch {
    /* 全局提示 */
  }
}

function openEditor(id?: number): void {
  void router.push(id ? `/admin/questions/editor/${id}` : '/admin/questions/editor')
}

watch(
  () => route.query,
  () => {
    if (route.path === '/admin/questions') {
      applyQueryFilters()
      void load()
    }
  },
)
</script>

<template>
  <div>
    <PageHeader title="题目管理" subtitle="高密度题目运营：多维筛选 / 上下架流转 / 删除保护 / 编辑入口（B12~B17）">
      <template #actions>
        <el-button :icon="Upload" @click="router.push('/admin/import')">批量导入</el-button>
        <el-button type="primary" :icon="Plus" @click="openEditor()">新建题目</el-button>
      </template>
    </PageHeader>

    <!-- 筛选工具栏 -->
    <div class="toolbar">
      <el-input
        v-model="filters.keyword"
        class="kw"
        placeholder="搜索标题 / ID"
        clearable
        :prefix-icon="Search"
        @keyup.enter="search"
        @clear="search"
      />
      <el-select v-model="filters.position" placeholder="全部岗位" clearable class="sel" @change="loadCategories(); search()">
        <el-option v-for="p in positionStore.positions" :key="p.code" :value="p.code" :label="`${p.name}${p.status !== 1 ? '（预留）' : ''}`" />
      </el-select>
      <el-select v-model="filters.category" placeholder="全部分类" clearable class="sel" :disabled="!filters.position" @change="search">
        <el-option v-for="c in categories" :key="c.slug" :value="c.slug" :label="c.name" />
      </el-select>
      <el-select v-model="filters.qStatus" class="sel" @change="search">
        <el-option v-for="o in qStatusOptions" :key="String(o.value)" :value="o.value" :label="o.label" />
      </el-select>
      <el-select v-model="filters.qcStatus" class="sel" @change="search">
        <el-option v-for="o in qcStatusOptions" :key="String(o.value)" :value="o.value" :label="o.label" />
      </el-select>
      <el-select v-model="filters.difficulty" class="sel" @change="search">
        <el-option v-for="o in difficultyOptions" :key="String(o.value)" :value="o.value" :label="o.label" />
      </el-select>
      <el-button :icon="Search" type="primary" plain @click="search">查询</el-button>
      <el-button text @click="resetFilters">重置</el-button>
      <span class="flex1" />
      <span class="muted small">共 {{ total }} 题</span>
    </div>

    <!-- 高密度表格 -->
    <div class="v2-card">
      <el-table :data="displayRows" v-loading="loading" size="small" style="width: 100%">
        <el-table-column label="ID" prop="id" width="72" />
        <el-table-column label="标题" min-width="260" show-overflow-tooltip>
          <template #default="{ row }">
            <el-link type="primary" :underline="false" @click="openEditor(row.id as number)">{{ row.title }}</el-link>
          </template>
        </el-table-column>
        <el-table-column label="岗位 / 分类" width="170">
          <template #default="{ row }">
            <span class="mono small">{{ row.positionCode }} / {{ row.categorySlug }}</span>
          </template>
        </el-table-column>
        <el-table-column label="难度" width="76" align="center">
          <template #default="{ row }">
            <el-tag size="small" :type="DIFF_TAG[row.difficulty as Difficulty]" effect="light">{{ DIFF_TEXT[row.difficulty as Difficulty] }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="频度" width="76" align="center">
          <template #default="{ row }">
            <span class="v2-tag" :class="`v2-tag-freq${4 - (row.frequency as number)}`">{{ { 1: '拓展', 2: '常考', 3: '高频' }[row.frequency as 1 | 2 | 3] }}</span>
          </template>
        </el-table-column>
        <el-table-column label="质检" width="86" align="center">
          <template #default="{ row }">
            <el-tag size="small" :type="qcOf(row).tag" effect="light">{{ qcOf(row).label }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="质量分" width="120">
          <template #default="{ row }">
            <div class="score-cell">
              <div class="v2-progress" :class="(row.qualityScore as number) >= 80 ? 'success' : 'warning'">
                <i :style="{ width: `${Math.min(100, row.qualityScore as number)}%` }" />
              </div>
              <span class="tiny mono">{{ row.qualityScore }}</span>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="88" align="center">
          <template #default="{ row }">
            <el-tag size="small" :type="statusOf(row).tag" effect="light">{{ statusOf(row).label }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="更新时间" width="104">
          <template #default="{ row }">
            <span class="small muted">{{ String(row.updatedAt ?? '').slice(0, 10) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="180" fixed="right">
          <template #default="{ row }">
            <el-button size="small" text type="primary" :icon="Edit" @click="openEditor(row.id as number)">编辑</el-button>
            <el-button
              v-if="row.status !== 1"
              size="small"
              text
              type="success"
              @click="publish(row as QuestionAdminVO)"
            >上架</el-button>
            <el-button v-else size="small" text type="warning" @click="unpublish(row as QuestionAdminVO)">下架</el-button>
            <el-button
              size="small"
              text
              type="danger"
              :icon="Delete"
              :disabled="row.status === 1"
              @click="remove(row as QuestionAdminVO)"
            />
          </template>
        </el-table-column>
        <template #empty>
          <EmptyState description="没有符合条件的题目" glyph="⌕">
            <template #action>
              <el-button size="small" @click="resetFilters">清空筛选</el-button>
              <el-button size="small" type="primary" @click="openEditor()">新建题目</el-button>
            </template>
          </EmptyState>
        </template>
      </el-table>
    </div>

    <div class="table-footer">
      <span class="muted small">上架门禁：qc_status=1 且 quality_score≥80（B1103）；上架中禁止物理删除（B4104）。</span>
      <el-pagination
        v-model:current-page="page"
        v-model:page-size="size"
        :total="total"
        :page-sizes="[20, 50, 100]"
        layout="total, sizes, prev, pager, next, jumper"
        background
        @current-change="load"
        @size-change="search"
      />
    </div>
  </div>
</template>

<style scoped>
.toolbar {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: var(--v2-space-2);
  margin-bottom: var(--v2-space-4);
}
.kw {
  width: 220px;
}
.sel {
  width: 128px;
}

.score-cell {
  display: flex;
  align-items: center;
  gap: var(--v2-space-2);
}
.score-cell .v2-progress {
  flex: 1;
  min-width: 48px;
}

.table-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--v2-space-3);
  flex-wrap: wrap;
  margin-top: var(--v2-space-4);
}

@media (max-width: 767px) {
  .kw {
    width: 100%;
  }
  .sel {
    width: calc(50% - 4px);
  }
}
</style>
