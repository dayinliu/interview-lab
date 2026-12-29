<script setup lang="ts">
/**
 * A7 路线与题单管理（B8~B11 / B27~B30）
 * - 学习路线：列表 + 新建/编辑 + 上下线 + 详情抽屉（阶段列表：建/改/删阶段、阶段题目绑定与移除）
 * - 专题题单：列表 + 新建/编辑 + 上下线 + 详情抽屉（题目追加与移除）
 * 注：QuestionBrief 契约未含阶段项 id，后端返回 itemId 时才展示「移除」按钮。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus } from '@element-plus/icons-vue'
import PageHeader from '@/components/PageHeader.vue'
import EmptyState from '@/components/EmptyState.vue'
import {
  adminAddCollectionItems,
  adminAddStageItems,
  adminCreateCollection,
  adminCreateRoute,
  adminCreateRouteStage,
  adminDeleteRouteStage,
  adminRemoveCollectionItem,
  adminRemoveStageItem,
  adminSetCollectionStatus,
  adminSetRouteStatus,
  adminUpdateCollection,
  adminUpdateRoute,
  adminUpdateRouteStage,
  collectionDetail,
  listCollections,
  listQuestions,
  listRoutes,
  routeDetail,
  searchQuestions,
} from '@/api/bank'
import type { CollectionSaveReq, CollectionVO, Difficulty, QuestionBrief, RouteDetailVO, RouteSaveReq, RouteVO } from '@/api/types'
import { usePositionStore } from '@/stores/position'

const positionStore = usePositionStore()
const pickerTableRef = ref()

const tab = ref<'routes' | 'collections'>('routes')
const position = ref('')
const loading = ref(false)

const routes = ref<RouteVO[]>([])
const collections = ref<CollectionVO[]>([])

async function loadList(): Promise<void> {
  if (!position.value) {
    routes.value = []
    collections.value = []
    return
  }
  loading.value = true
  try {
    if (tab.value === 'routes') routes.value = await listRoutes(position.value)
    else collections.value = await listCollections(position.value)
  } catch {
    /* 全局提示 */
  } finally {
    loading.value = false
  }
}

function switchTab(t: 'routes' | 'collections'): void {
  tab.value = t
  void loadList()
}

const LEVEL_TEXT: Record<number, string> = { 1: '入门', 2: '进阶', 3: '冲刺' }

/** 契约扩展读取：RouteVO/CollectionVO 未含 status 字段，后端返回时取用（缺省视为上线） */
function routeStatus(r: RouteVO): 0 | 1 {
  return (r as RouteVO & { status?: 0 | 1 }).status ?? 1
}
function colStatus(c: CollectionVO): 0 | 1 {
  return (c as CollectionVO & { status?: 0 | 1 }).status ?? 1
}

/* ================= 路线：新建 / 编辑 / 上下线 ================= */

interface RouteForm {
  id: number | null
  name: string
  slug: string
  description: string
  level: number
  estDays: number
}
const routeDialog = reactive({ visible: false, saving: false, form: { id: null, name: '', slug: '', description: '', level: 1, estDays: 14 } as RouteForm })

function openRouteEdit(r?: RouteVO): void {
  routeDialog.form = r
    ? { id: r.id, name: r.name, slug: r.slug, description: r.description ?? '', level: r.level, estDays: r.estDays }
    : { id: null, name: '', slug: '', description: '', level: 1, estDays: 14 }
  routeDialog.visible = true
}

async function saveRoute(): Promise<void> {
  const f = routeDialog.form
  if (!f.name.trim() || !f.slug.trim()) {
    ElMessage.warning('路线名称与 slug 必填')
    return
  }
  const pid = positionStore.positions.find((p) => p.code === position.value)?.id
  if (!pid) {
    ElMessage.warning('请先选择岗位')
    return
  }
  routeDialog.saving = true
  try {
    const payload: RouteSaveReq = {
      positionId: pid,
      name: f.name.trim(),
      slug: f.slug.trim(),
      description: f.description.trim() || undefined,
      level: f.level,
      estDays: f.estDays,
    }
    if (f.id) {
      await adminUpdateRoute(f.id, payload)
      ElMessage.success('路线已更新')
    } else {
      await adminCreateRoute(payload)
      ElMessage.success('路线已创建，可在详情抽屉中配置阶段')
    }
    routeDialog.visible = false
    await loadList()
  } catch {
    /* 全局提示 */
  } finally {
    routeDialog.saving = false
  }
}

async function toggleRouteStatus(r: RouteVO): Promise<void> {
  const cur = routeStatus(r)
  const next: 0 | 1 = cur === 1 ? 0 : 1
  try {
    await adminSetRouteStatus(r.id, next)
    ElMessage.success(next === 1 ? '路线已上线' : '路线已下线')
    await loadList()
  } catch {
    /* 全局提示 */
  }
}

/* ================= 详情抽屉（阶段 + 题目绑定） ================= */

const drawer = reactive({ visible: false, loading: false, slug: '', detail: null as RouteDetailVO | null })

/** 契约扩展：阶段 / 题单项 id 仅在后端返回时存在 */
type ItemRow = QuestionBrief & { itemId?: number }

async function openDrawer(slug: string): Promise<void> {
  drawer.visible = true
  drawer.slug = slug
  drawer.loading = true
  try {
    drawer.detail = await routeDetail(slug)
  } catch {
    /* 全局提示 */
  } finally {
    drawer.loading = false
  }
}

async function reloadDrawer(): Promise<void> {
  if (drawer.slug) await openDrawer(drawer.slug)
}

/* --- 阶段：新建 / 编辑 / 删除 --- */

interface StageForm {
  id: number | null
  routeId: number
  name: string
  goal: string
  sortOrder: number
}
const stageDialog = reactive({ visible: false, saving: false, form: { id: null, routeId: 0, name: '', goal: '', sortOrder: 1 } as StageForm })

function openStageCreate(routeId: number): void {
  const count = drawer.detail?.stages.length ?? 0
  stageDialog.form = { id: null, routeId, name: '', goal: '', sortOrder: count + 1 }
  stageDialog.visible = true
}

function openStageEdit(stage: { id: number; name: string; goal?: string }): void {
  if (!drawer.detail) return
  const idx = drawer.detail.stages.findIndex((s) => s.id === stage.id)
  stageDialog.form = { id: stage.id, routeId: drawer.detail.route.id, name: stage.name, goal: stage.goal ?? '', sortOrder: idx + 1 }
  stageDialog.visible = true
}

async function saveStage(): Promise<void> {
  const f = stageDialog.form
  if (!f.name.trim()) {
    ElMessage.warning('阶段名称必填')
    return
  }
  stageDialog.saving = true
  try {
    if (f.id) {
      await adminUpdateRouteStage(f.id, { name: f.name.trim(), goal: f.goal.trim() || undefined, sortOrder: f.sortOrder })
      ElMessage.success('阶段已更新')
    } else {
      await adminCreateRouteStage(f.routeId, { name: f.name.trim(), goal: f.goal.trim() || undefined, sortOrder: f.sortOrder })
      ElMessage.success('阶段已创建')
    }
    stageDialog.visible = false
    await reloadDrawer()
    await loadList()
  } catch {
    /* 全局提示 */
  } finally {
    stageDialog.saving = false
  }
}

async function removeStage(stage: { id: number; name: string }): Promise<void> {
  try {
    await ElMessageBox.confirm(`确认删除阶段「${stage.name}」？阶段下题目绑定将一并解除。`, '删除确认', {
      confirmButtonText: '确认删除',
      cancelButtonText: '取消',
      type: 'error',
    })
  } catch {
    return
  }
  try {
    await adminDeleteRouteStage(stage.id)
    ElMessage.success('阶段已删除')
    await Promise.all([reloadDrawer(), loadList()])
  } catch {
    /* 全局提示 */
  }
}

async function removeStageItem(item: ItemRow): Promise<void> {
  if (typeof item.itemId !== 'number') return
  try {
    await adminRemoveStageItem(item.itemId)
    ElMessage.success('已移出阶段')
    await Promise.all([reloadDrawer(), loadList()])
  } catch {
    /* 全局提示 */
  }
}

/* ================= 题单：新建 / 编辑 / 上下线 / 抽屉 ================= */

interface CollectionForm {
  id: number | null
  name: string
  slug: string
  description: string
}
const colDialog = reactive({ visible: false, saving: false, form: { id: null, name: '', slug: '', description: '' } as CollectionForm })

function openColEdit(c?: CollectionVO): void {
  colDialog.form = c
    ? { id: c.id, name: c.name, slug: c.slug, description: c.description ?? '' }
    : { id: null, name: '', slug: '', description: '' }
  colDialog.visible = true
}

async function saveCol(): Promise<void> {
  const f = colDialog.form
  if (!f.name.trim() || !f.slug.trim()) {
    ElMessage.warning('题单名称与 slug 必填')
    return
  }
  const pid = positionStore.positions.find((p) => p.code === position.value)?.id
  if (!pid) {
    ElMessage.warning('请先选择岗位')
    return
  }
  colDialog.saving = true
  try {
    const payload: CollectionSaveReq = {
      positionId: pid,
      name: f.name.trim(),
      slug: f.slug.trim(),
      description: f.description.trim() || undefined,
    }
    if (f.id) {
      await adminUpdateCollection(f.id, payload)
      ElMessage.success('题单已更新')
    } else {
      await adminCreateCollection(payload)
      ElMessage.success('题单已创建')
    }
    colDialog.visible = false
    await loadList()
  } catch {
    /* 全局提示 */
  } finally {
    colDialog.saving = false
  }
}

async function toggleColStatus(c: CollectionVO): Promise<void> {
  const cur = colStatus(c)
  const next: 0 | 1 = cur === 1 ? 0 : 1
  try {
    await adminSetCollectionStatus(c.id, next)
    ElMessage.success(next === 1 ? '题单已上线' : '题单已下线')
    await loadList()
  } catch {
    /* 全局提示 */
  }
}

const colDetail = reactive({ visible: false, loading: false, slug: '', collectionId: 0, items: [] as ItemRow[] })

async function openColDrawer(slug: string): Promise<void> {
  colDetail.visible = true
  colDetail.slug = slug
  colDetail.loading = true
  try {
    const d = await collectionDetail(slug)
    colDetail.collectionId = d.collection.id
    colDetail.items = d.items as ItemRow[]
  } catch {
    /* 全局提示 */
  } finally {
    colDetail.loading = false
  }
}

async function reloadColDrawer(): Promise<void> {
  if (colDetail.slug) await openColDrawer(colDetail.slug)
}

async function removeColItem(item: ItemRow): Promise<void> {
  if (typeof item.itemId !== 'number') return
  try {
    await adminRemoveCollectionItem(item.itemId)
    ElMessage.success('已移出题单')
    await Promise.all([reloadColDrawer(), loadList()])
  } catch {
    /* 全局提示 */
  }
}

/* ================= 题目选择器（阶段 / 题单共用） ================= */

const picker = reactive({
  visible: false,
  /** 'stage' 绑定阶段题目；'collection' 追加题单题目 */
  context: 'stage' as 'stage' | 'collection',
  targetId: 0,
  targetName: '',
  keyword: '',
  page: 1,
  size: 10,
  total: 0,
  rows: [] as QuestionBrief[],
  picked: [] as QuestionBrief[],
  loading: false,
  saving: false,
})

const DIFF_TEXT: Record<Difficulty, string> = { 1: '简单', 2: '中等', 3: '困难' }

function openPicker(context: 'stage' | 'collection', targetId: number, targetName: string): void {
  picker.context = context
  picker.targetId = targetId
  picker.targetName = targetName
  picker.keyword = ''
  picker.page = 1
  picker.picked = []
  picker.visible = true
  void loadPicker()
}

async function loadPicker(): Promise<void> {
  picker.loading = true
  try {
    // 关键词走 B7 全文检索，否则走 B4 列表（QuestionListQuery 契约无 keyword）
    const kw = picker.keyword.trim()
    const res = kw
      ? await searchQuestions({ q: kw, position: position.value || undefined, page: picker.page, size: picker.size })
      : await listQuestions({ page: picker.page, size: picker.size, position: position.value || undefined })
    picker.rows = res.list
    picker.total = res.total
  } catch {
    /* 全局提示 */
  } finally {
    picker.loading = false
  }
}

function searchPicker(): void {
  picker.page = 1
  void loadPicker()
}

async function confirmPicker(): Promise<void> {
  const ids = picker.picked.map((q) => q.id)
  if (ids.length === 0) {
    ElMessage.warning('请先勾选题目')
    return
  }
  picker.saving = true
  try {
    const res =
      picker.context === 'stage'
        ? await adminAddStageItems(picker.targetId, ids)
        : await adminAddCollectionItems(picker.targetId, ids)
    ElMessage.success(`已加入 ${res.added} 题${res.added < ids.length ? `（${ids.length - res.added} 题已存在被跳过）` : ''}`)
    picker.visible = false
    if (picker.context === 'stage') await Promise.all([reloadDrawer(), loadList()])
    else await Promise.all([reloadColDrawer(), loadList()])
  } catch {
    /* 全局提示 */
  } finally {
    picker.saving = false
  }
}

const isRouteTab = computed(() => tab.value === 'routes')

/* ================= 初始化 ================= */

onMounted(async () => {
  try {
    await positionStore.fetchPositions()
  } catch {
    /* 全局提示 */
  }
  const first = positionStore.positions.find((p) => p.status === 1) ?? positionStore.positions[0]
  if (first) {
    position.value = first.code
    await loadList()
  }
})
</script>

<template>
  <div>
    <PageHeader title="路线与题单" subtitle="学习路线（阶段 + 题目序列）与专题题单管理（B27~B30）">
      <template #actions>
        <el-button v-if="isRouteTab" type="primary" :icon="Plus" :disabled="!position" @click="openRouteEdit()">新建路线</el-button>
        <el-button v-else type="primary" :icon="Plus" :disabled="!position" @click="openColEdit()">新建题单</el-button>
      </template>
    </PageHeader>

    <el-alert
      type="info"
      :closable="false"
      show-icon
      class="limit-alert"
      title="公开读模型限制说明：当前管理端列表/详情复用公开接口 B8~B11（仅返回已上线项、不含绑定关系 itemId）。因此已下线路线/题单下线后不再出现在列表中（重新上线需后端管理读接口补齐）；详情中「移除」按钮仅在条目返回 itemId 时显示。"
    />

    <el-tabs v-model="tab" class="rm-tabs" @tab-change="switchTab($event as 'routes' | 'collections')">
      <!-- ===== 学习路线 ===== -->
      <el-tab-pane label="学习路线" name="routes">
        <div class="toolbar">
          <el-select v-model="position" placeholder="选择岗位" class="sel" @change="loadList">
            <el-option v-for="p in positionStore.positions" :key="p.code" :value="p.code" :label="p.name" />
          </el-select>
          <span class="muted small">{{ routes.length }} 条路线</span>
        </div>
        <div class="v2-card">
          <el-table :data="routes" v-loading="loading" size="small">
            <el-table-column label="路线" min-width="200">
              <template #default="{ row }">
                <el-link type="primary" :underline="false" @click="openDrawer(row.slug as string)">{{ row.name }}</el-link>
                <span class="tiny muted mono">{{ row.slug }}</span>
              </template>
            </el-table-column>
            <el-table-column label="层级" width="88" align="center">
              <template #default="{ row }">
                <el-tag size="small" effect="plain">{{ LEVEL_TEXT[row.level as number] ?? `L${row.level}` }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="预计天数" prop="estDays" width="90" align="center" />
            <el-table-column label="阶段" prop="stageCount" width="72" align="center" />
            <el-table-column label="题目数" prop="questionCount" width="84" align="center" />
            <el-table-column label="操作" width="230" fixed="right">
              <template #default="{ row }">
                <el-button size="small" text type="primary" @click="openDrawer(row.slug as string)">阶段配置</el-button>
                <el-button size="small" text type="primary" @click="openRouteEdit(row as RouteVO)">编辑</el-button>
                <el-button size="small" text :type="routeStatus(row) === 0 ? 'success' : 'warning'" @click="toggleRouteStatus(row as RouteVO)">上下线</el-button>
              </template>
            </el-table-column>
            <template #empty>
              <EmptyState description="该岗位暂无学习路线">
                <template #action>
                  <el-button size="small" type="primary" @click="openRouteEdit()">新建路线</el-button>
                </template>
              </EmptyState>
            </template>
          </el-table>
        </div>
        <p class="small muted foot-note">bank 管内容、learning 记进度：阶段配置决定用户端路线进度统计口径（R1）。</p>
      </el-tab-pane>

      <!-- ===== 专题题单 ===== -->
      <el-tab-pane label="专题题单" name="collections">
        <div class="toolbar">
          <el-select v-model="position" placeholder="选择岗位" class="sel" @change="loadList">
            <el-option v-for="p in positionStore.positions" :key="p.code" :value="p.code" :label="p.name" />
          </el-select>
          <span class="muted small">{{ collections.length }} 个题单</span>
        </div>
        <div class="v2-card">
          <el-table :data="collections" v-loading="loading" size="small">
            <el-table-column label="题单" min-width="200">
              <template #default="{ row }">
                <el-link type="primary" :underline="false" @click="openColDrawer(row.slug as string)">{{ row.name }}</el-link>
                <span class="tiny muted mono">{{ row.slug }}</span>
              </template>
            </el-table-column>
            <el-table-column label="说明" min-width="240" show-overflow-tooltip prop="description" />
            <el-table-column label="题目数" prop="questionCount" width="84" align="center" />
            <el-table-column label="操作" width="230" fixed="right">
              <template #default="{ row }">
                <el-button size="small" text type="primary" @click="openColDrawer(row.slug as string)">题目配置</el-button>
                <el-button size="small" text type="primary" @click="openColEdit(row as CollectionVO)">编辑</el-button>
                <el-button size="small" text :type="colStatus(row) === 0 ? 'success' : 'warning'" @click="toggleColStatus(row as CollectionVO)">上下线</el-button>
              </template>
            </el-table-column>
            <template #empty>
              <EmptyState description="该岗位暂无专题题单">
                <template #action>
                  <el-button size="small" type="primary" @click="openColEdit()">新建题单</el-button>
                </template>
              </EmptyState>
            </template>
          </el-table>
        </div>
      </el-tab-pane>
    </el-tabs>

    <!-- 路线详情抽屉：阶段与题目绑定 -->
    <el-drawer v-model="drawer.visible" :title="`路线配置 · ${drawer.detail?.route.name ?? drawer.slug}`" size="640px">
      <div v-loading="drawer.loading" class="drawer-body">
        <template v-if="drawer.detail">
          <div class="row-between">
            <span class="small muted">{{ drawer.detail.stages.length }} 个阶段 · {{ drawer.detail.route.questionCount }} 题 · 预计 {{ drawer.detail.route.estDays }} 天</span>
            <el-button size="small" type="primary" :icon="Plus" @click="openStageCreate(drawer.detail!.route.id)">新建阶段</el-button>
          </div>
          <div v-for="(stage, i) in drawer.detail.stages" :key="stage.id" class="stage-card">
            <div class="row-between">
              <div class="stage-title">
                <span class="v2-tag v2-tag-brand">阶段 {{ i + 1 }}</span>
                <b>{{ stage.name }}</b>
                <span v-if="stage.goal" class="small muted">{{ stage.goal }}</span>
              </div>
              <div class="row stage-ops">
                <el-button size="small" text type="primary" @click="openPicker('stage', stage.id, stage.name)">加题</el-button>
                <el-button size="small" text @click="openStageEdit(stage)">编辑</el-button>
                <el-button size="small" text type="danger" @click="removeStage(stage)">删除</el-button>
              </div>
            </div>
            <div v-if="stage.items.length" class="stage-items">
              <div v-for="item in stage.items as ItemRow[]" :key="item.id" class="stage-item">
                <span class="flex1 truncate small">#{{ item.id }} {{ item.title }}</span>
                <el-tag size="small" :type="item.difficulty === 3 ? 'danger' : item.difficulty === 2 ? 'warning' : 'success'" effect="light">
                  {{ DIFF_TEXT[item.difficulty] }}
                </el-tag>
                <el-button v-if="typeof item.itemId === 'number'" size="small" text type="danger" @click="removeStageItem(item)">移除</el-button>
              </div>
            </div>
            <p v-else class="small muted stage-empty">阶段暂无题目，点击「加题」绑定题目序列</p>
          </div>
          <EmptyState v-if="drawer.detail.stages.length === 0" description="尚无阶段，先新建阶段再绑定题目" />
        </template>
      </div>
    </el-drawer>

    <!-- 题单详情抽屉 -->
    <el-drawer v-model="colDetail.visible" title="题单题目配置" size="560px">
      <div v-loading="colDetail.loading" class="drawer-body">
        <div class="row-between">
          <span class="small muted">{{ colDetail.items.length }} 题</span>
          <el-button size="small" type="primary" :icon="Plus" :disabled="!colDetail.collectionId" @click="openPicker('collection', colDetail.collectionId, colDetail.slug)">加题</el-button>
        </div>
        <div v-if="colDetail.items.length" class="stage-items">
          <div v-for="item in colDetail.items" :key="item.id" class="stage-item">
            <span class="flex1 truncate small">#{{ item.id }} {{ item.title }}</span>
            <el-tag size="small" :type="item.difficulty === 3 ? 'danger' : item.difficulty === 2 ? 'warning' : 'success'" effect="light">
              {{ DIFF_TEXT[item.difficulty] }}
            </el-tag>
            <el-button v-if="typeof item.itemId === 'number'" size="small" text type="danger" @click="removeColItem(item)">移除</el-button>
          </div>
        </div>
        <EmptyState v-else description="题单暂无题目" />
      </div>
    </el-drawer>

    <!-- 题目选择器 -->
    <el-dialog v-model="picker.visible" :title="`选择题目 → ${picker.targetName}`" width="720px" top="6vh" destroy-on-close>
      <div class="toolbar">
        <el-input v-model="picker.keyword" placeholder="搜索题目标题" clearable class="kw" @keyup.enter="searchPicker" @clear="searchPicker" />
        <el-button type="primary" plain @click="searchPicker">搜索</el-button>
        <span class="flex1" />
        <span class="muted small">已选 {{ picker.picked.length }} 题</span>
      </div>
      <el-table
        ref="pickerTableRef"
        :data="picker.rows"
        row-key="id"
        v-loading="picker.loading"
        size="small"
        max-height="380"
        @selection-change="(rows: QuestionBrief[]) => (picker.picked = rows)"
      >
        <el-table-column type="selection" width="44" reserve-selection />
        <el-table-column label="ID" prop="id" width="72" />
        <el-table-column label="标题" min-width="280" show-overflow-tooltip prop="title" />
        <el-table-column label="分类" width="140">
          <template #default="{ row }">
            <span class="mono small">{{ row.categorySlug }}</span>
          </template>
        </el-table-column>
        <el-table-column label="难度" width="76" align="center">
          <template #default="{ row }">
            <el-tag size="small" :type="row.difficulty === 3 ? 'danger' : row.difficulty === 2 ? 'warning' : 'success'" effect="light">
              {{ DIFF_TEXT[row.difficulty as Difficulty] }}
            </el-tag>
          </template>
        </el-table-column>
      </el-table>
      <el-pagination
        v-model:current-page="picker.page"
        v-model:page-size="picker.size"
        class="picker-pager"
        :total="picker.total"
        layout="total, prev, pager, next"
        background
        small
        @current-change="loadPicker"
      />
      <template #footer>
        <el-button @click="picker.visible = false">取消</el-button>
        <el-button type="primary" :loading="picker.saving" :disabled="picker.picked.length === 0" @click="confirmPicker">
          加入所选（{{ picker.picked.length }} 题）
        </el-button>
      </template>
    </el-dialog>

    <!-- 路线编辑弹窗 -->
    <el-dialog v-model="routeDialog.visible" :title="routeDialog.form.id ? '编辑路线' : `新建路线（${position}）`" width="480px">
      <el-form label-width="88px" label-position="left">
        <el-form-item label="名称">
          <el-input v-model="routeDialog.form.name" placeholder="例：Java 后端 60 天冲刺" maxlength="64" />
        </el-form-item>
        <el-form-item label="slug">
          <el-input v-model="routeDialog.form.slug" :disabled="!!routeDialog.form.id" placeholder="例：java-60d" maxlength="64" />
        </el-form-item>
        <el-form-item label="说明">
          <el-input v-model="routeDialog.form.description" type="textarea" :rows="2" maxlength="200" />
        </el-form-item>
        <el-form-item label="层级">
          <el-select v-model="routeDialog.form.level" class="w100">
            <el-option :value="1" label="1 · 入门" />
            <el-option :value="2" label="2 · 进阶" />
            <el-option :value="3" label="3 · 冲刺" />
          </el-select>
        </el-form-item>
        <el-form-item label="预计天数">
          <el-input-number v-model="routeDialog.form.estDays" :min="1" :max="365" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="routeDialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="routeDialog.saving" @click="saveRoute">保存</el-button>
      </template>
    </el-dialog>

    <!-- 阶段编辑弹窗 -->
    <el-dialog v-model="stageDialog.visible" :title="stageDialog.form.id ? '编辑阶段' : '新建阶段'" width="440px">
      <el-form label-width="88px" label-position="left">
        <el-form-item label="阶段名称">
          <el-input v-model="stageDialog.form.name" placeholder="例：第 1 周 · 并发基础" maxlength="64" />
        </el-form-item>
        <el-form-item label="阶段目标">
          <el-input v-model="stageDialog.form.goal" type="textarea" :rows="2" maxlength="200" />
        </el-form-item>
        <el-form-item label="顺序">
          <el-input-number v-model="stageDialog.form.sortOrder" :min="1" :max="99" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="stageDialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="stageDialog.saving" @click="saveStage">保存</el-button>
      </template>
    </el-dialog>

    <!-- 题单编辑弹窗 -->
    <el-dialog v-model="colDialog.visible" :title="colDialog.form.id ? '编辑题单' : `新建题单（${position}）`" width="480px">
      <el-form label-width="88px" label-position="left">
        <el-form-item label="名称">
          <el-input v-model="colDialog.form.name" placeholder="例：场景设计：秒杀 / 短链" maxlength="64" />
        </el-form-item>
        <el-form-item label="slug">
          <el-input v-model="colDialog.form.slug" :disabled="!!colDialog.form.id" placeholder="例：system-design" maxlength="64" />
        </el-form-item>
        <el-form-item label="说明">
          <el-input v-model="colDialog.form.description" type="textarea" :rows="2" maxlength="200" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="colDialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="colDialog.saving" @click="saveCol">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.limit-alert {
  margin-bottom: var(--v2-space-4);
}
.rm-tabs :deep(.el-tabs__header) {
  margin-bottom: var(--v2-space-4);
}
.toolbar {
  display: flex;
  align-items: center;
  gap: var(--v2-space-3);
  margin-bottom: var(--v2-space-4);
  flex-wrap: wrap;
}
.sel {
  width: 220px;
}
.kw {
  width: 240px;
}

/* ---------- M02 窄屏适配：弹窗/抽屉不超视口，主要操作固定可见，正文内部滚动 ---------- */
@media (max-width: 767px) {
  .sel {
    width: min(220px, 100%);
  }
  .kw {
    width: min(240px, 100%);
  }
  /* 抽屉（路线配置 640px / 题单配置 560px）：手机全宽，正文滚动 */
  :deep(.el-drawer) {
    width: 100% !important;
  }
  :deep(.el-drawer__body) {
    overflow-y: auto;
  }
  /* 弹窗（选 题 720px / 路线 480px / 阶段 440px / 题单 480px）：限宽视口内、
     头/脚固定可见，表单正文内部滚动，确认按钮无需滚动即可触达 */
  :deep(.el-dialog) {
    display: flex;
    flex-direction: column;
    width: calc(100vw - 16px) !important;
    max-width: calc(100vw - 16px);
    max-height: calc(100vh - 16px);
    max-height: calc(100dvh - 16px);
    margin: 8px auto !important;
  }
  :deep(.el-dialog__header),
  :deep(.el-dialog__footer) {
    flex-shrink: 0;
  }
  :deep(.el-dialog__body) {
    flex: 1;
    min-height: 0;
    overflow-y: auto;
  }
}
.foot-note {
  margin-top: var(--v2-space-3);
}
.w100 {
  width: 100%;
}

.drawer-body {
  min-height: 200px;
}
.stage-card {
  border: 1px solid var(--v2-border-2);
  border-radius: var(--v2-radius-md);
  padding: var(--v2-space-3) var(--v2-space-4);
  margin-top: var(--v2-space-3);
  background: var(--v2-bg-sunken);
}
.stage-title {
  display: flex;
  align-items: center;
  gap: var(--v2-space-2);
  flex-wrap: wrap;
  min-width: 0;
}
.stage-ops {
  gap: var(--v2-space-1);
}
.stage-items {
  margin-top: var(--v2-space-2);
  background: var(--v2-bg-card);
  border: 1px solid var(--v2-border-2);
  border-radius: var(--v2-radius-sm);
  overflow: hidden;
}
.stage-item {
  display: flex;
  align-items: center;
  gap: var(--v2-space-2);
  padding: 6px var(--v2-space-3);
  border-bottom: 1px solid var(--v2-border-2);
}
.stage-item:last-child {
  border-bottom: none;
}
.stage-empty {
  margin: var(--v2-space-2) 0 0;
}
.picker-pager {
  margin-top: var(--v2-space-3);
  justify-content: flex-end;
}
</style>
