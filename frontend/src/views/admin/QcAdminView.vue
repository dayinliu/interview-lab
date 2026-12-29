<script setup lang="ts">
/**
 * A5 质检工作台（B21/B22）：质检总览卡片 + 待修复 / 阻断题目列表
 * - 总览四卡：待处理 / 阻断(severity=3) / 警告(2) / 提示(1)，点击即应用筛选
 * - 处理：标记已修复（重算 quality_score 解除上架门禁）/ 忽略
 * - 一键跳转编辑器修复（/admin/questions/editor/:questionId）
 * 支持从驾驶舱待办携带 query（status/severity）自动应用筛选。
 */
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import PageHeader from '@/components/PageHeader.vue'
import EmptyState from '@/components/EmptyState.vue'
import { adminListQcIssues, adminResolveQcIssue } from '@/api/bank'
import type { QcIssueVO } from '@/api/types'

const route = useRoute()
const router = useRouter()

const loading = ref(false)
const rows = ref<QcIssueVO[]>([])
const total = ref(0)
const page = ref(1)
const size = ref(20)

const filters = reactive({
  status: 0 as 0 | 1 | 2,
  severity: '' as '' | 1 | 2 | 3,
  rule: '',
})

const RULE_OPTIONS = ['R01', 'R02', 'R03', 'R04', 'R05', 'R06', 'R07', 'R08', 'R09', 'R10', 'R11', 'R12', 'R13', 'R14']

async function load(): Promise<void> {
  loading.value = true
  try {
    const res = await adminListQcIssues({
      page: page.value,
      size: size.value,
      status: filters.status,
      severity: filters.severity === '' ? undefined : filters.severity,
      rule: filters.rule.trim() || undefined,
    })
    rows.value = res.list
    total.value = res.total
  } catch {
    /* 全局提示 */
  } finally {
    loading.value = false
  }
}

function search(): void {
  page.value = 1
  void load()
}

/* ---------------- 总览卡片（size=1 只取 total） ---------------- */

const stats = reactive({ pending: 0, blocking: 0, warning: 0, hint: 0, loading: true })

async function loadStats(): Promise<void> {
  stats.loading = true
  try {
    const [p, b, w, h] = await Promise.all([
      adminListQcIssues({ page: 1, size: 1, status: 0 }),
      adminListQcIssues({ page: 1, size: 1, status: 0, severity: 3 }),
      adminListQcIssues({ page: 1, size: 1, status: 0, severity: 2 }),
      adminListQcIssues({ page: 1, size: 1, status: 0, severity: 1 }),
    ])
    stats.pending = p.total
    stats.blocking = b.total
    stats.warning = w.total
    stats.hint = h.total
  } catch {
    /* 全局提示 */
  } finally {
    stats.loading = false
  }
}

interface StatTile {
  key: string
  label: string
  value: number
  desc: string
  tone: 'danger' | 'warning' | 'brand' | 'muted'
  apply: () => void
}

const statTiles = computed<StatTile[]>(() => [
  {
    key: 'pending',
    label: '待处理',
    value: stats.pending,
    desc: '库内待处理问题（阻断在导入期已拒绝）',
    tone: 'brand',
    apply: () => {
      filters.status = 0
      filters.severity = ''
      search()
    },
  },
  {
    key: 'blocking',
    label: '阻断级',
    value: stats.blocking,
    desc: 'severity=3，阻塞上架与导入',
    tone: 'danger',
    apply: () => {
      filters.status = 0
      filters.severity = 3
      search()
    },
  },
  {
    key: 'warning',
    label: '警告级',
    value: stats.warning,
    desc: 'severity=2，建议修复',
    tone: 'warning',
    apply: () => {
      filters.status = 0
      filters.severity = 2
      search()
    },
  },
  {
    key: 'hint',
    label: '提示级',
    value: stats.hint,
    desc: 'severity=1，优化建议',
    tone: 'muted',
    apply: () => {
      filters.status = 0
      filters.severity = 1
      search()
    },
  },
])

/* ---------------- 展示映射 ---------------- */

const SEV_TEXT: Record<number, { label: string; tag: 'danger' | 'warning' | 'info' }> = {
  3: { label: '阻断', tag: 'danger' },
  2: { label: '警告', tag: 'warning' },
  1: { label: '提示', tag: 'info' },
}
const ISSUE_STATUS: Record<0 | 1 | 2, { label: string; tag: 'warning' | 'success' | 'info' }> = {
  0: { label: '待处理', tag: 'warning' },
  1: { label: '已修复', tag: 'success' },
  2: { label: '已忽略', tag: 'info' },
}

function sevOf(row: QcIssueVO): { label: string; tag: 'danger' | 'warning' | 'info' } {
  return SEV_TEXT[row.severity] ?? { label: `L${row.severity}`, tag: 'info' }
}
function stOf(row: QcIssueVO): { label: string; tag: 'warning' | 'success' | 'info' } {
  return ISSUE_STATUS[row.status] ?? { label: `未知(${row.status})`, tag: 'info' }
}

/* ---------------- 处理动作 ---------------- */

async function resolve(row: QcIssueVO, status: 1 | 2): Promise<void> {
  if (status === 2) {
    try {
      await ElMessageBox.confirm(
        `确认忽略问题 #${row.id}（R${row.ruleCode}）？忽略后不再阻塞统计，可随时改回。`,
        '忽略确认',
        { confirmButtonText: '确认忽略', cancelButtonText: '取消', type: 'warning' },
      )
    } catch {
      return
    }
  }
  try {
    await adminResolveQcIssue(row.id, status)
    ElMessage.success(status === 1 ? `问题 #${row.id} 已标记修复：quality_score 将重算，上架门禁随之解除` : `问题 #${row.id} 已忽略`)
    await Promise.all([load(), loadStats()])
  } catch {
    /* 全局提示 */
  }
}

function goFix(row: QcIssueVO): void {
  void router.push(`/admin/questions/editor/${row.questionId}`)
}

/* ---------------- 初始化 ---------------- */

function applyQuery(): void {
  const s = route.query.status
  const sev = route.query.severity
  if (s === '0' || s === '1' || s === '2') filters.status = Number(s) as 0 | 1 | 2
  if (sev === '1' || sev === '2' || sev === '3') filters.severity = Number(sev) as 1 | 2 | 3
}

onMounted(() => {
  applyQuery()
  void load()
  void loadStats()
})

watch(
  () => route.query,
  () => {
    if (route.path === '/admin/qc') {
      applyQuery()
      void load()
    }
  },
)
</script>

<template>
  <div>
    <PageHeader title="质检工作台" subtitle="机检问题闭环：总览 → 修复 / 忽略 → 解除上架门禁（B21/B22）" />

    <!-- 总览卡片 -->
    <div class="stat-grid">
      <button v-for="t in statTiles" :key="t.key" type="button" class="stat v2-card" :class="`tone-${t.tone}`" @click="t.apply()">
        <span class="stat-label">{{ t.label }}</span>
        <span v-if="stats.loading" class="stat-value v2-skeleton">&nbsp;</span>
        <span v-else class="stat-value">{{ t.value }}</span>
        <span class="stat-desc">{{ t.desc }}</span>
      </button>
    </div>

    <!-- 筛选工具栏 -->
    <div class="toolbar">
      <el-select v-model="filters.status" class="sel" @change="search">
        <el-option :value="0" label="状态：待处理" />
        <el-option :value="1" label="已修复" />
        <el-option :value="2" label="已忽略" />
      </el-select>
      <el-select v-model="filters.severity" class="sel" clearable placeholder="全部严重度" @change="search">
        <el-option :value="3" label="阻断（3）" />
        <el-option :value="2" label="警告（2）" />
        <el-option :value="1" label="提示（1）" />
      </el-select>
      <el-select v-model="filters.rule" class="sel" clearable filterable placeholder="全部规则 R01~R14" @change="search">
        <el-option v-for="r in RULE_OPTIONS" :key="r" :value="r" :label="`规则 ${r}`" />
      </el-select>
      <span class="flex1" />
      <span class="muted small">共 {{ total }} 条</span>
    </div>

    <!-- 问题列表 -->
    <div class="v2-card">
      <el-table :data="rows" v-loading="loading" size="small">
        <el-table-column label="#" prop="id" width="72" />
        <el-table-column label="严重度" width="86" align="center">
          <template #default="{ row }">
            <el-tag size="small" :type="sevOf(row).tag" effect="light">{{ sevOf(row).label }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="规则" width="90" align="center">
          <template #default="{ row }">
            <span class="v2-tag mono">{{ row.ruleCode }}</span>
          </template>
        </el-table-column>
        <el-table-column label="题目" width="110">
          <template #default="{ row }">
            <el-link type="primary" :underline="false" @click="goFix(row as QcIssueVO)">#{{ row.questionId }} 去修复</el-link>
          </template>
        </el-table-column>
        <el-table-column label="问题摘要" min-width="280">
          <template #default="{ row }">
            <span class="small">{{ row.detail }}</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="88" align="center">
          <template #default="{ row }">
            <el-tag size="small" :type="stOf(row).tag" effect="light">{{ stOf(row).label }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="发现时间" width="160">
          <template #default="{ row }">
            <span class="small muted mono">{{ row.createdAt }}</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="180" fixed="right">
          <template #default="{ row }">
            <template v-if="row.status === 0">
              <el-button size="small" text type="primary" @click="goFix(row as QcIssueVO)">修复</el-button>
              <el-button size="small" text type="success" @click="resolve(row as QcIssueVO, 1)">标记已修复</el-button>
              <el-button size="small" text type="info" @click="resolve(row as QcIssueVO, 2)">忽略</el-button>
            </template>
            <el-button v-else size="small" text @click="resolve(row as QcIssueVO, 1)">重新打开</el-button>
          </template>
        </el-table-column>
        <template #empty>
          <EmptyState description="没有符合条件的质检问题" glyph="✓" />
        </template>
      </el-table>
    </div>

    <div class="table-footer">
      <span class="muted small">处理「已修复」会重算 quality_score 并解除上架门禁（qc=1 且 score≥80，B1103）；驾驶舱与侧栏角标实时联动。</span>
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
.stat-grid {
  display: grid;
  gap: var(--v2-space-4);
  grid-template-columns: repeat(4, minmax(0, 1fr));
  margin-bottom: var(--v2-space-5);
}
@media (max-width: 1365px) {
  .stat-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
@media (max-width: 767px) {
  .stat-grid {
    grid-template-columns: minmax(0, 1fr);
  }
}
.stat {
  display: flex;
  flex-direction: column;
  gap: var(--v2-space-1);
  padding: var(--v2-space-4) var(--v2-space-5);
  text-align: left;
  cursor: pointer;
  font: inherit;
  color: inherit;
  border: inherit;
  transition: box-shadow 0.15s ease, transform 0.15s ease;
}
.stat:hover {
  box-shadow: var(--v2-shadow-md);
  transform: translateY(-1px);
}
.stat-label {
  font-size: var(--v2-fs-2);
  color: var(--v2-text-3);
}
.stat-value {
  font-size: var(--v2-fs-6);
  font-weight: 700;
  line-height: var(--v2-lh-tight);
  color: var(--v2-text-1);
  font-variant-numeric: tabular-nums;
}
.stat.tone-danger .stat-value {
  color: var(--v2-danger);
}
.stat.tone-warning .stat-value {
  color: var(--v2-warning);
}
.stat.tone-brand .stat-value {
  color: var(--v2-brand);
}
.stat-desc {
  font-size: var(--v2-fs-1);
  color: var(--v2-text-3);
}
.stat .v2-skeleton {
  display: block;
  width: 48px;
}

.toolbar {
  display: flex;
  align-items: center;
  gap: var(--v2-space-2);
  flex-wrap: wrap;
  margin-bottom: var(--v2-space-4);
}
.sel {
  width: 168px;
}

.table-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--v2-space-3);
  flex-wrap: wrap;
  margin-top: var(--v2-space-4);
}
</style>
