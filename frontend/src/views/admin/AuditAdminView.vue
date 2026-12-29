<script setup lang="ts">
/**
 * A11 审计日志（O4）：管理操作审计表
 * - 筛选：动作类型 / 操作人（M01：复用 A12 用户搜索按用户名/昵称选择，以 @用户名 区分同名，
 *   输入纯数字可作精确 ID 直查；未选中操作人时明确为"全部"，不静默退化）；来源服务（当前页过滤）
 * - 分页浏览；点击「详情」打开抽屉，detail JSON 格式化展示（解析失败时原文展示）
 */
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { Search } from '@element-plus/icons-vue'
import PageHeader from '@/components/PageHeader.vue'
import EmptyState from '@/components/EmptyState.vue'
import { adminAuditLogs } from '@/api/admin'
import { adminListUsers } from '@/api/user'
import { createSeqGuard } from '@/utils/queryState'
import type { AuditLogVO, UserAdminVO } from '@/api/types'

const loading = ref(false)
const rows = ref<AuditLogVO[]>([])
const total = ref(0)
const page = ref(1)
const size = ref(20)

const filters = reactive({
  action: '',
  /** 操作人：经用户选择器落为精确 ID（undefined = 不按人筛选，查询全部为显式行为） */
  actorId: undefined as number | undefined,
  /** 来源服务（当前页过滤，选项由已加载数据派生） */
  service: '',
})

const ACTION_OPTIONS = [
  'IMPORT',
  'QUESTION_CREATE',
  'QUESTION_UPDATE',
  'QUESTION_DELETE',
  'QUESTION_STATUS',
  'QC_RESOLVE',
  'USER_DISABLE',
  'USER_ROLE',
  'USER_RESET_PWD',
  'CONFIG_UPDATE',
  'CONTENT_UPDATE',
]

/* ---------------- 操作人选择器（M01：A12 用户搜索，内部提交精确 ID） ---------------- */

/** 候选项：真实用户，或输入纯数字时的"按精确 ID 查询"快捷项 */
interface ActorOption {
  id: number
  /** 昵称（@用户名）区分同名用户 */
  label: string
  sub: string
  synthetic?: boolean
}

const USER_SEARCH_SIZE = 50
const userOptions = ref<UserAdminVO[]>([])
const userTotal = ref(0)
const userSearching = ref(false)
const userKeyword = ref('')
let userSearchTimer: ReturnType<typeof setTimeout> | undefined
const userSearchGuard = createSeqGuard()
const auditLoadGuard = createSeqGuard()

/** 输入为纯数字时提供精确 ID 直查项（与既有按 ID 筛选方式兼容） */
const numericQuery = computed<number | null>(() => {
  const t = userKeyword.value.trim()
  return /^\d{1,10}$/.test(t) ? Number(t) : null
})

const actorOptions = computed<ActorOption[]>(() => {
  const opts: ActorOption[] = userOptions.value.map((u) => ({
    id: u.id,
    label: `${u.nickname}（@${u.username}）`,
    sub: `#${u.id}`,
  }))
  if (numericQuery.value !== null && !opts.some((o) => o.id === numericQuery.value)) {
    opts.unshift({ id: numericQuery.value, label: '按精确 ID 查询', sub: `#${numericQuery.value}`, synthetic: true })
  }
  return opts
})

async function searchUsers(keyword: string): Promise<void> {
  const seq = userSearchGuard.next()
  userKeyword.value = keyword
  userSearching.value = true
  try {
    const res = await adminListUsers({ page: 1, size: USER_SEARCH_SIZE, keyword: keyword.trim() || undefined })
    if (!userSearchGuard.isCurrent(seq)) return
    userOptions.value = res.list
    userTotal.value = res.total
  } catch {
    if (!userSearchGuard.isCurrent(seq)) return
    userOptions.value = []
    userTotal.value = 0
  } finally {
    if (userSearchGuard.isCurrent(seq)) userSearching.value = false
  }
}

/** 下拉搜索防抖 300ms，避免逐键打接口 */
function onActorSearch(query: string): void {
  if (userSearchTimer) clearTimeout(userSearchTimer)
  userSearchTimer = setTimeout(() => {
    void searchUsers(query)
  }, 300)
}

/** 首次展开时预载一页候选 */
function onActorPickerVisible(visible: boolean): void {
  if (visible && userOptions.value.length === 0) void searchUsers('')
}

/** 选中 / 清除时归一化为精确 ID（清除 = 显式查询全部，不经静默退化） */
function onActorChange(v: number | string | undefined): void {
  filters.actorId = typeof v === 'number' && Number.isFinite(v) && v > 0 ? v : undefined
  search()
}

async function load(): Promise<void> {
  const seq = auditLoadGuard.next()
  loading.value = true
  try {
    const res = await adminAuditLogs({
      page: page.value,
      size: size.value,
      action: filters.action || undefined,
      actorId: filters.actorId,
    })
    if (!auditLoadGuard.isCurrent(seq)) return
    rows.value = res.list
    total.value = res.total
  } catch {
    /* 全局提示 */
  } finally {
    if (auditLoadGuard.isCurrent(seq)) loading.value = false
  }
}

function search(): void {
  page.value = 1
  void load()
}

/** 当前页出现的来源服务（契约 O4 未提供 service 服务端参数，当前页过滤） */
const serviceOptions = computed<string[]>(() =>
  Array.from(new Set(rows.value.map((r) => r.service))).sort(),
)
const displayRows = computed<AuditLogVO[]>(() =>
  filters.service === '' ? rows.value : rows.value.filter((r) => r.service === filters.service),
)

/* ---------------- 详情抽屉 ---------------- */

const drawer = reactive({ visible: false, log: null as AuditLogVO | null })

interface ParsedDetail {
  ok: boolean
  text: string
}

const detail = computed<ParsedDetail>(() => {
  const raw = drawer.log?.detail
  if (!raw) return { ok: false, text: '' }
  try {
    const parsed: unknown = JSON.parse(raw)
    if (parsed !== null && typeof parsed === 'object') {
      return { ok: true, text: JSON.stringify(parsed, null, 2) }
    }
    return { ok: false, text: String(parsed) }
  } catch {
    return { ok: false, text: raw }
  }
})

function openDetail(row: AuditLogVO): void {
  drawer.log = row
  drawer.visible = true
}

/* ---------------- 展示映射 ---------------- */

function timeFull(t: string): string {
  return t.replace('T', ' ')
}

function targetText(row: AuditLogVO): string {
  return row.targetId ? `${row.targetType} #${row.targetId}` : row.targetType
}

onMounted(() => {
  void load()
})

onBeforeUnmount(() => {
  if (userSearchTimer) clearTimeout(userSearchTimer)
  userSearchGuard.invalidate()
  auditLoadGuard.invalidate()
})
</script>

<template>
  <div>
    <PageHeader title="审计日志" subtitle="各服务管理写操作经 svc-admin Feign 异步归口 v2_ops.audit_log（O4）" />

    <div class="toolbar">
      <el-select v-model="filters.action" class="sel-wide" clearable filterable placeholder="全部动作类型" @change="search">
        <el-option v-for="a in ACTION_OPTIONS" :key="a" :value="a" :label="a" />
      </el-select>
      <el-select
        v-model="filters.actorId"
        class="kw actor-select"
        filterable
        remote
        clearable
        :remote-method="onActorSearch"
        :loading="userSearching"
        :remote-show-suffix="false"
        placeholder="按操作人筛选：搜索用户名 / 昵称"
        @visible-change="onActorPickerVisible"
        @change="onActorChange"
      >
        <el-option v-for="o in actorOptions" :key="`${o.id}-${o.synthetic ? 'x' : 'u'}`" :value="o.id" :label="o.label">
          <span class="actor-label">{{ o.label }}</span>
          <span class="actor-sub mono">{{ o.sub }}</span>
        </el-option>
        <el-option v-if="userTotal > USER_SEARCH_SIZE" disabled :value="-1" label="">
          <span class="tiny muted">共匹配 {{ userTotal }} 个用户，仅显示前 {{ USER_SEARCH_SIZE }} 个，请输入更精确的关键词</span>
        </el-option>
        <template #empty>
          <p class="actor-empty">无匹配用户。可尝试昵称 / 用户名关键词，或直接输入数字使用精确 ID。</p>
        </template>
      </el-select>
      <el-select v-model="filters.service" class="sel" clearable placeholder="来源服务（当前页）" @change="() => void 0">
        <el-option v-for="s in serviceOptions" :key="s" :value="s" :label="s" />
      </el-select>
      <el-button type="primary" plain :icon="Search" @click="search">查询</el-button>
      <span class="flex1" />
      <span class="muted small">共 {{ total }} 条</span>
    </div>

    <div class="v2-card">
      <el-table :data="displayRows" v-loading="loading" size="small">
        <el-table-column label="时间" width="160">
          <template #default="{ row }">
            <span class="mono small muted">{{ timeFull(row.createdAt as string) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="操作人" prop="actorName" width="140" show-overflow-tooltip />
        <el-table-column label="来源服务" width="130">
          <template #default="{ row }">
            <span class="v2-tag v2-tag-brand mono">{{ row.service }}</span>
          </template>
        </el-table-column>
        <el-table-column label="动作" width="180">
          <template #default="{ row }">
            <span class="mono small">{{ row.action }}</span>
          </template>
        </el-table-column>
        <el-table-column label="目标" min-width="180">
          <template #default="{ row }">
            <span class="small">{{ targetText(row as AuditLogVO) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="IP" width="130">
          <template #default="{ row }">
            <span class="mono small muted">{{ (row as AuditLogVO).ip || '—' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="88" fixed="right">
          <template #default="{ row }">
            <el-button size="small" text type="primary" @click="openDetail(row as AuditLogVO)">详情</el-button>
          </template>
        </el-table-column>
        <template #empty>
          <EmptyState description="暂无审计日志" glyph="☰" />
        </template>
      </el-table>
    </div>

    <div class="table-footer">
      <span class="muted small">管理端全部写操作（导入 / 题目 / 质检 / 用户 / 配置）均落审计；本页为只读追溯视图。</span>
      <el-pagination
        v-model:current-page="page"
        v-model:page-size="size"
        class="audit-pager"
        :total="total"
        :page-sizes="[20, 50, 100]"
        layout="total, sizes, prev, pager, next, jumper"
        background
        @current-change="load"
        @size-change="search"
      />
    </div>

    <!-- 详情抽屉 -->
    <el-drawer v-model="drawer.visible" title="操作详情" size="min(520px, 100%)">
      <template v-if="drawer.log">
        <div class="detail-meta">
          <div class="dm-item"><span class="dm-l">操作人</span><span>{{ drawer.log.actorName }}</span></div>
          <div class="dm-item"><span class="dm-l">来源服务</span><span class="mono">{{ drawer.log.service }}</span></div>
          <div class="dm-item"><span class="dm-l">动作</span><span class="mono">{{ drawer.log.action }}</span></div>
          <div class="dm-item"><span class="dm-l">目标</span><span class="mono">{{ targetText(drawer.log) }}</span></div>
          <div class="dm-item"><span class="dm-l">IP</span><span class="mono">{{ drawer.log.ip || '—' }}</span></div>
          <div class="dm-item"><span class="dm-l">时间</span><span class="mono">{{ timeFull(drawer.log.createdAt) }}</span></div>
        </div>
        <h4 class="detail-sub">detail</h4>
        <pre v-if="detail.ok" class="detail-json mono">{{ detail.text }}</pre>
        <p v-else-if="detail.text" class="detail-raw">{{ detail.text }}</p>
        <p v-else class="small muted">该操作未携带 detail。</p>
      </template>
    </el-drawer>
  </div>
</template>

<style scoped>
.toolbar {
  display: flex;
  align-items: center;
  gap: var(--v2-space-2);
  flex-wrap: wrap;
  margin-bottom: var(--v2-space-4);
}
.audit-pager {
  max-width: 100%;
  flex-wrap: wrap;
  row-gap: var(--v2-space-2);
}
@media (max-width: 767px) {
  .audit-pager :deep(.el-pagination__sizes),
  .audit-pager :deep(.el-pagination__jump) {
    display: none;
  }
}
.sel-wide {
  width: 220px;
}
.sel {
  width: 180px;
}
.kw {
  width: 250px;
}
/* M01 操作人选择器 */
.actor-label {
  margin-right: 8px;
}
.actor-sub {
  color: var(--v2-text-4);
  font-size: var(--v2-fs-2);
}
.actor-empty {
  margin: 0;
  padding: 10px 12px;
  text-align: center;
  color: var(--v2-text-2);
  font-size: var(--v2-fs-2);
  line-height: 1.5;
}
.table-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--v2-space-3);
  flex-wrap: wrap;
  margin-top: var(--v2-space-4);
}

.detail-meta {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: var(--v2-space-3) var(--v2-space-5);
  margin-bottom: var(--v2-space-5);
}
.dm-item {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.dm-l {
  font-size: var(--v2-fs-1);
  color: var(--v2-text-3);
}
.detail-sub {
  font-size: var(--v2-fs-3);
  color: var(--v2-text-2);
  margin: 0 0 var(--v2-space-2);
}
.detail-json {
  margin: 0;
  padding: var(--v2-space-4);
  background: var(--v2-bg-sunken);
  border: 1px solid var(--v2-border-2);
  border-radius: var(--v2-radius-md);
  font-size: var(--v2-fs-2);
  line-height: 1.55;
  overflow: auto;
  max-height: 50vh;
  white-space: pre-wrap;
  word-break: break-all;
  color: var(--v2-text-1);
}
.detail-raw {
  padding: var(--v2-space-3) var(--v2-space-4);
  background: var(--v2-bg-sunken);
  border: 1px solid var(--v2-border-2);
  border-radius: var(--v2-radius-md);
  font-size: var(--v2-fs-2);
  color: var(--v2-text-2);
  word-break: break-all;
}
</style>
