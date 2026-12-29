<script setup lang="ts">
/**
 * A8 试卷管理（E10~E12）
 * - 试卷管理表：岗位筛选 + 分页；发布/下架、重新抽题（快照隔离）、删除保护（E4103）
 * - 组卷弹窗：mode 对齐后端 PaperAssembler 仅支持 RANDOM / CUSTOM；
 *   两种模式当前均按 config.items[{categoryId?,difficulty?,count}] 抽样组卷（后端暂不支持固定题号出题）
 * - 创建即实时校验题源充足（不足 400 E1101 由服务端指明缺口）
 * - 状态列使用 E12 PaperAdminVO.status（1 上架 / 0 下架）
 */
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus, Refresh } from '@element-plus/icons-vue'
import PageHeader from '@/components/PageHeader.vue'
import EmptyState from '@/components/EmptyState.vue'
import { adminCreatePaper, adminDeletePaper, adminListPapers, adminRegeneratePaper, adminSetPaperStatus, adminUpdatePaper, type PaperCreatePayload } from '@/api/exam'
import type { CategoryVO, Difficulty, PaperAdminVO, PaperConfig, PaperMode } from '@/api/types'
import { usePositionStore } from '@/stores/position'

const positionStore = usePositionStore()

const loading = ref(false)
const rows = ref<PaperAdminVO[]>([])
const total = ref(0)
const page = ref(1)
const size = ref(20)
const filterPosition = ref('')

async function load(): Promise<void> {
  loading.value = true
  try {
    const res = await adminListPapers({ page: page.value, size: size.value, position: filterPosition.value || undefined })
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

const MODE_TEXT: Record<string, { label: string; tag: 'primary' | 'warning' }> = {
  RANDOM: { label: 'RANDOM 随机', tag: 'primary' },
  CUSTOM: { label: 'CUSTOM 自定义', tag: 'warning' },
}

/* ================= 组卷弹窗 ================= */

interface ConfigItem {
  categoryId?: number
  difficulty?: Difficulty
  count: number
}

const dialog = reactive({
  visible: false,
  saving: false,
  editId: null as number | null,
  originTotal: 0,
  name: '',
  positionId: null as number | null,
  positionCode: '',
  mode: 'RANDOM' as PaperMode,
  durationMin: 60,
  items: [{ categoryId: undefined, difficulty: undefined, count: 10 }] as ConfigItem[],
})

/** 弹窗岗位对应的分类列表 */
const dialogCategories = ref<CategoryVO[]>([])

async function loadDialogCategories(code: string): Promise<void> {
  dialogCategories.value = []
  if (!code) return
  try {
    dialogCategories.value = await positionStore.fetchCategories(code, true)
  } catch {
    /* 全局提示 */
  }
}

/** 按原卷总题数生成合法的初始条目（单条 count ∈ [1,100]，杜绝 count:0） */
function makeInitialItems(totalCount: number): ConfigItem[] {
  let remaining = Math.max(1, Math.min(200, Math.trunc(totalCount) || 10))
  const items: ConfigItem[] = []
  while (remaining > 0 && items.length < 20) {
    const c = Math.min(100, remaining)
    items.push({ categoryId: undefined, difficulty: undefined, count: c })
    remaining -= c
  }
  return items
}

function openCreate(): void {
  dialog.editId = null
  dialog.originTotal = 0
  dialog.name = ''
  dialog.positionId = positionStore.positions.find((p) => p.code === (filterPosition.value || positionStore.currentCode))?.id ?? null
  dialog.positionCode = filterPosition.value || positionStore.currentCode
  dialog.mode = 'RANDOM'
  dialog.durationMin = 60
  dialog.items = [{ categoryId: undefined, difficulty: undefined, count: 10 }]
  dialog.visible = true
  void loadDialogCategories(dialog.positionCode)
}

function openEdit(row: PaperAdminVO): void {
  dialog.editId = row.id
  dialog.originTotal = row.totalCount
  dialog.name = row.name
  dialog.positionCode = row.positionCode
  dialog.positionId = positionStore.positions.find((p) => p.code === row.positionCode)?.id ?? null
  dialog.mode = row.mode === 'CUSTOM' ? 'CUSTOM' : 'RANDOM'
  dialog.durationMin = row.durationMin
  dialog.items = makeInitialItems(row.totalCount)
  dialog.visible = true
  void loadDialogCategories(dialog.positionCode)
}

function onDialogPositionChange(code: string): void {
  dialog.positionId = positionStore.positions.find((p) => p.code === code)?.id ?? null
  dialog.items.forEach((it) => (it.categoryId = undefined))
  void loadDialogCategories(code)
}

function addConfigItem(): void {
  dialog.items.push({ categoryId: undefined, difficulty: undefined, count: 10 })
}
function removeConfigItem(i: number): void {
  dialog.items.splice(i, 1)
  if (dialog.items.length === 0) dialog.items.push({ categoryId: undefined, difficulty: undefined, count: 10 })
}

const randomTotal = computed(() => dialog.items.reduce((s, it) => s + (Number(it.count) || 0), 0))

function validateForm(): string | null {
  if (!dialog.name.trim()) return '请填写试卷名称'
  if (!dialog.positionId) return '请选择岗位'
  if (dialog.durationMin < 5 || dialog.durationMin > 300) return '时长需在 5~300 分钟'
  if (dialog.items.length === 0) return '至少配置一条抽题条目'
  for (const [i, it] of dialog.items.entries()) {
    const c = Number(it.count) || 0
    if (c <= 0 || c > 100 || !Number.isInteger(c)) return `条目 ${i + 1} 题量需为 1~100 的整数`
  }
  if (randomTotal.value <= 0 || randomTotal.value > 200) return `抽题条目题量合计需在 1~200 之间（当前 ${randomTotal.value}）`
  return null
}

async function savePaper(): Promise<void> {
  const err = validateForm()
  if (err) {
    ElMessage.warning(err)
    return
  }
  dialog.saving = true
  try {
    const config: PaperConfig = {
      durationMin: dialog.durationMin,
      items: dialog.items.map((it) => ({
        categoryId: it.categoryId,
        difficulty: it.difficulty,
        count: Number(it.count),
      })),
    }
    const payload: PaperCreatePayload = {
      name: dialog.name.trim(),
      positionId: dialog.positionId as number,
      mode: dialog.mode,
      config,
    }
    if (dialog.editId) {
      await adminUpdatePaper(dialog.editId, payload)
      ElMessage.success('试卷已更新并按当前配置重新抽样')
    } else {
      const res = await adminCreatePaper(payload)
      ElMessage.success(`试卷已创建：共 ${res.totalCount} 题（题源实时校验通过）`)
    }
    dialog.visible = false
    await load()
  } catch {
    /* 全局提示：E1101 题源不足会指明缺口 */
  } finally {
    dialog.saving = false
  }
}

/* ================= 状态流转 / 重抽 / 删除 ================= */

async function toggleStatus(row: PaperAdminVO): Promise<void> {
  const cur = row.status
  const next: 0 | 1 = cur === 1 ? 0 : 1
  const label = next === 1 ? '发布' : '下架'
  try {
    await ElMessageBox.confirm(`确认${label}试卷「${row.name}」？`, `${label}确认`, {
      confirmButtonText: `确认${label}`,
      cancelButtonText: '取消',
      type: 'warning',
    })
  } catch {
    return
  }
  try {
    await adminSetPaperStatus(row.id, next)
    ElMessage.success(`试卷已${label}`)
    await load()
  } catch {
    /* 全局提示 */
  }
}

async function regenerate(row: PaperAdminVO): Promise<void> {
  try {
    await ElMessageBox.confirm(
      `确认对「${row.name}」重新抽题？进行中考试的快照不受影响（隔离），仅影响后续开考。`,
      '重新抽题确认',
      { confirmButtonText: '确认重抽', cancelButtonText: '取消', type: 'warning' },
    )
  } catch {
    return
  }
  try {
    const res = await adminRegeneratePaper(row.id)
    ElMessage.success(`重新抽题完成：当前 ${res.questionCount} 题`)
    await load()
  } catch {
    /* 全局提示 */
  }
}

async function removePaper(row: PaperAdminVO): Promise<void> {
  try {
    await ElMessageBox.confirm(`确认删除试卷「${row.name}」？被考试引用的试卷将拒绝删除（E4103），可改为下架。`, '删除确认', {
      confirmButtonText: '确认删除',
      cancelButtonText: '取消',
      type: 'error',
    })
  } catch {
    return
  }
  try {
    await adminDeletePaper(row.id)
    ElMessage.success('试卷已删除')
    await load()
  } catch {
    /* 全局提示 */
  }
}

/* ================= 初始化 ================= */

onMounted(async () => {
  try {
    await positionStore.fetchPositions()
  } catch {
    /* 全局提示 */
  }
  const first = positionStore.positions.find((p) => p.status === 1) ?? positionStore.positions[0]
  if (first) filterPosition.value = first.code
  await load()
})
</script>

<template>
  <div>
    <PageHeader title="试卷管理" subtitle="RANDOM 随机抽样 / CUSTOM 自定义配置抽样 · 发布下架 · 重新抽题（E10~E12）">
      <template #actions>
        <el-button type="primary" :icon="Plus" @click="openCreate">新建试卷</el-button>
      </template>
    </PageHeader>

    <el-alert
      type="info"
      :closable="false"
      show-icon
      class="mode-alert"
      title="当前组卷契约说明：后端 mode 仅支持 RANDOM 与 CUSTOM，且两者均按 config.items 中的「分类 + 难度 + 题量」规则抽样（CUSTOM 支持更精细的自定义组合）。当前后端尚不支持按固定题号出题。"
    />

    <div class="toolbar">
      <el-select v-model="filterPosition" placeholder="全部岗位" clearable class="sel" @change="search">
        <el-option v-for="p in positionStore.positions" :key="p.code" :value="p.code" :label="p.name" />
      </el-select>
      <span class="flex1" />
      <span class="muted small">共 {{ total }} 份试卷</span>
    </div>

    <div class="v2-card">
      <el-table :data="rows" v-loading="loading" size="small">
        <el-table-column label="ID" prop="id" width="72" />
        <el-table-column label="试卷" min-width="200" show-overflow-tooltip prop="name" />
        <el-table-column label="岗位" width="100">
          <template #default="{ row }">
            <span class="mono small">{{ row.positionCode }}</span>
          </template>
        </el-table-column>
        <el-table-column label="模式" width="128" align="center">
          <template #default="{ row }">
            <el-tag size="small" :type="MODE_TEXT[row.mode]?.tag ?? 'info'" effect="plain">
              {{ MODE_TEXT[row.mode]?.label ?? row.mode }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="题数" prop="totalCount" width="72" align="center" />
        <el-table-column label="时长" width="88" align="center">
          <template #default="{ row }">
            <span class="mono small">{{ row.durationMin }} min</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="88" align="center">
          <template #default="{ row }">
            <el-tag size="small" :type="row.status === 1 ? 'success' : 'info'" effect="light">
              {{ row.status === 1 ? '已发布' : '已下架' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="290" fixed="right">
          <template #default="{ row }">
            <el-button size="small" text type="primary" @click="openEdit(row as PaperAdminVO)">编辑</el-button>
            <el-button
              size="small"
              text
              type="warning"
              :icon="Refresh"
              @click="regenerate(row as PaperAdminVO)"
            >重抽</el-button>
            <el-button size="small" text :type="row.status === 0 ? 'success' : 'warning'" @click="toggleStatus(row as PaperAdminVO)">
              {{ row.status === 0 ? '发布' : '下架' }}
            </el-button>
            <el-button size="small" text type="danger" @click="removePaper(row as PaperAdminVO)">删除</el-button>
          </template>
        </el-table-column>
        <template #empty>
          <EmptyState description="暂无试卷">
            <template #action>
              <el-button size="small" type="primary" @click="openCreate">新建试卷</el-button>
            </template>
          </EmptyState>
        </template>
      </el-table>
    </div>

    <div class="table-footer">
      <span class="muted small">组卷经服务实时校验题源充足（E1101 指明缺口）；被引用试卷禁止删除、可下架（E4103）。</span>
      <el-pagination
        v-model:current-page="page"
        v-model:page-size="size"
        :total="total"
        :page-sizes="[20, 50]"
        layout="total, sizes, prev, pager, next"
        background
        @current-change="load"
        @size-change="search"
      />
    </div>

    <!-- 组卷弹窗 -->
    <el-dialog v-model="dialog.visible" :title="dialog.editId ? `编辑试卷 #${dialog.editId}` : '新建试卷（组卷配置）'" width="760px" top="6vh">
      <el-form label-width="88px" label-position="left">
        <div class="form-row">
          <el-form-item label="试卷名称">
            <el-input v-model="dialog.name" placeholder="例：Java 后端 60 题模拟卷" maxlength="64" />
          </el-form-item>
          <el-form-item label="岗位">
            <el-select v-model="dialog.positionCode" placeholder="选择岗位" class="w100" @change="onDialogPositionChange">
              <el-option v-for="p in positionStore.positions" :key="p.code" :value="p.code" :label="p.name" />
            </el-select>
          </el-form-item>
        </div>
        <div class="form-row">
          <el-form-item label="组卷模式">
            <el-radio-group v-model="dialog.mode">
              <el-radio-button value="RANDOM">RANDOM 随机抽样</el-radio-button>
              <el-radio-button value="CUSTOM">CUSTOM 自定义配置</el-radio-button>
            </el-radio-group>
          </el-form-item>
          <el-form-item label="考试时长">
            <el-input-number v-model="dialog.durationMin" :min="5" :max="300" :step="5" />
            <span class="tiny muted">分钟（5~300）</span>
          </el-form-item>
        </div>

        <div class="config-head">
          <span class="cfg-label">抽题条目（{{ dialog.mode === 'RANDOM' ? '随机抽样' : '自定义分类/难度配置抽样' }}）</span>
          <span class="tiny muted">按 分类 + 难度 + 题量 组合，合计 {{ randomTotal }} 题（总上限 200）；题源不足时保存将返回 E1101 指明缺口</span>
        </div>
        <div v-for="(it, i) in dialog.items" :key="i" class="cfg-row">
          <span class="cfg-idx v2-tag v2-tag-brand">{{ i + 1 }}</span>
          <el-select v-model="it.categoryId" placeholder="全部分类" clearable filterable class="cfg-cat">
            <el-option v-for="c in dialogCategories" :key="c.slug" :value="c.id" :label="c.name" />
          </el-select>
          <el-select v-model="it.difficulty" placeholder="全部难度" clearable class="cfg-diff">
            <el-option :value="1" label="简单" />
            <el-option :value="2" label="中等" />
            <el-option :value="3" label="困难" />
          </el-select>
          <span class="cfg-x">×</span>
          <el-input-number v-model="it.count" :min="1" :max="100" controls-position="right" class="cfg-count" />
          <el-button size="small" text type="danger" :disabled="dialog.items.length <= 1" @click="removeConfigItem(i)">删除</el-button>
        </div>
        <el-button :icon="Plus" plain class="cfg-add" @click="addConfigItem">添加条目</el-button>

        <p v-if="dialog.editId" class="small muted edit-note">
          提示：E12 列表返回的 PaperAdminVO 不含原 config.items 明细，已按原题数（{{ dialog.originTotal }} 题）预填条目。后端 E12 更新保存即按当前条目重新抽样，请核对题量与筛选条件后再保存。
        </p>
        <p v-else class="small muted edit-note">
          说明：RANDOM 与 CUSTOM 当前后端均按上方条目规则抽样；留空分类表示全部分类、留空难度表示全部难度。
        </p>
      </el-form>
      <template #footer>
        <el-button @click="dialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="dialog.saving" @click="savePaper">
          {{ dialog.editId ? '保存修改' : '创建试卷' }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.mode-alert {
  margin-bottom: var(--v2-space-4);
}
.toolbar {
  display: flex;
  align-items: center;
  gap: var(--v2-space-2);
  flex-wrap: wrap;
  margin-bottom: var(--v2-space-4);
}
.sel {
  width: 200px;
}
.table-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--v2-space-3);
  flex-wrap: wrap;
  margin-top: var(--v2-space-4);
}

.form-row {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 0 var(--v2-space-5);
}
@media (max-width: 767px) {
  .form-row {
    grid-template-columns: minmax(0, 1fr);
  }
}
.w100 {
  width: 100%;
}

.config-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--v2-space-3);
  flex-wrap: wrap;
  padding: var(--v2-space-2) 0;
}
.cfg-label {
  font-size: var(--v2-fs-3);
  font-weight: 600;
  color: var(--v2-text-1);
}
.cfg-row {
  display: flex;
  align-items: center;
  gap: var(--v2-space-2);
  padding: var(--v2-space-2) 0;
  flex-wrap: wrap;
}
.cfg-idx {
  justify-content: center;
  min-width: 24px;
}
.cfg-cat {
  width: 200px;
}
.cfg-diff {
  width: 120px;
}
.cfg-x {
  color: var(--v2-text-3);
}
.cfg-count {
  width: 110px;
}
.cfg-add {
  width: 100%;
  margin-top: var(--v2-space-2);
}
.edit-note {
  margin: var(--v2-space-3) 0 0;
  line-height: 1.6;
}
</style>
