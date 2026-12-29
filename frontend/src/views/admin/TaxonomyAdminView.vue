<script setup lang="ts">
/**
 * A6 体系管理（B1~B3 / B23~B26）：多 Tab 管理岗位 / 分类 / 知识点 / 标签
 * - 岗位：列表 + 上下线（灰态即 status=0，test/ops 预留）+ 编辑（name/icon/desc/配额）
 * - 分类：按岗位管理 CRUD + 删除保护（B4103 分类下有题）
 * - 知识点：树形展示 + 新建根/子节点 + 重命名 + 删除
 * - 标签：企业高频（enterprise）/ 主题（topic）两类 CRUD
 */
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus } from '@element-plus/icons-vue'
import PageHeader from '@/components/PageHeader.vue'
import EmptyState from '@/components/EmptyState.vue'
import {
  adminCreateCategory,
  adminCreateKnowledge,
  adminCreatePosition,
  adminCreateTag,
  adminDeleteCategory,
  adminDeleteKnowledge,
  adminListTags,
  adminSetCategoryStatus,
  adminSetPositionStatus,
  adminUpdateCategory,
  adminUpdateKnowledge,
  adminUpdatePosition,
  adminUpdateTag,
  knowledgeTree,
  listCategories,
  listPositions,
} from '@/api/bank'
import { ApiError } from '@/utils/http'
import type { CategorySaveReq, CategoryVO, KnowledgeNodeVO, KnowledgeSaveReq, PositionSaveReq, PositionVO, TagSaveReq, TagType, TagVO } from '@/api/types'
import { usePositionStore } from '@/stores/position'

const positionStore = usePositionStore()

const tab = ref<'positions' | 'categories' | 'knowledge' | 'tags'>('positions')
const pageLoading = ref(false)

/** 分类 / 知识点 Tab 的岗位选择（含预留岗位，管理端可见全部） */
const catPosition = ref('')
const knPosition = ref('')

async function withLoading(fn: () => Promise<unknown>): Promise<void> {
  pageLoading.value = true
  try {
    await fn()
  } catch {
    /* 全局提示 */
  } finally {
    pageLoading.value = false
  }
}

function positionIdOf(code: string): number | null {
  return positionStore.positions.find((p) => p.code === code)?.id ?? null
}

/* ================= Tab1 岗位 ================= */

const positions = ref<PositionVO[]>([])

async function loadPositions(): Promise<void> {
  try {
    positions.value = await listPositions()
  } catch {
    /* 全局提示 */
  }
}

interface PosForm {
  id: number | null
  code: string
  name: string
  icon: string
  description: string
  questionTarget: number
}
const posDialog = reactive({ visible: false, saving: false, form: { id: null, code: '', name: '', icon: '', description: '', questionTarget: 0 } as PosForm })

function openPosEdit(p?: PositionVO): void {
  posDialog.form = p
    ? { id: p.id, code: p.code, name: p.name, icon: p.icon ?? '', description: p.description ?? '', questionTarget: p.questionTarget }
    : { id: null, code: '', name: '', icon: '', description: '', questionTarget: 100 }
  posDialog.visible = true
}

async function savePos(): Promise<void> {
  const f = posDialog.form
  if (!f.code.trim() || !f.name.trim()) {
    ElMessage.warning('岗位 code 与名称必填')
    return
  }
  posDialog.saving = true
  try {
    const payload: PositionSaveReq = { code: f.code.trim(), name: f.name.trim(), icon: f.icon.trim() || undefined, description: f.description.trim() || undefined, questionTarget: f.questionTarget }
    if (f.id) {
      await adminUpdatePosition(f.id, payload)
      ElMessage.success('岗位已更新')
    } else {
      await adminCreatePosition(payload)
      ElMessage.success('岗位已创建（默认预留态，上线后用户端可见）')
    }
    posDialog.visible = false
    positionStore.invalidateCategories(f.code.trim())
    await Promise.all([loadPositions(), positionStore.fetchPositions(true)])
  } catch {
    /* 全局提示 */
  } finally {
    posDialog.saving = false
  }
}

async function togglePosStatus(p: PositionVO): Promise<void> {
  const next: 0 | 1 = p.status === 1 ? 0 : 1
  const label = next === 1 ? '上线' : '下线'
  try {
    await ElMessageBox.confirm(`确认${label}岗位「${p.name}」？${next === 0 ? '下线后用户端切换器置灰。' : '上线后用户端可选。'}`, `${label}确认`, {
      confirmButtonText: `确认${label}`,
      cancelButtonText: '取消',
      type: 'warning',
    })
  } catch {
    return
  }
  await withLoading(async () => {
    await adminSetPositionStatus(p.id, next)
    ElMessage.success(`岗位已${label}`)
    await Promise.all([loadPositions(), positionStore.fetchPositions(true)])
  })
}

function posTargetRate(p: PositionVO): number {
  if (!p.questionTarget) return 0
  return Math.min(100, Math.round((p.questionCount / p.questionTarget) * 100))
}

/* ================= Tab2 分类 ================= */

const categories = ref<CategoryVO[]>([])

async function loadCategories(): Promise<void> {
  if (!catPosition.value) {
    categories.value = []
    return
  }
  await withLoading(async () => {
    categories.value = await listCategories(catPosition.value)
  })
}

interface CatForm {
  id: number | null
  slug: string
  name: string
  icon: string
  description: string
  questionTarget: number
}
const catDialog = reactive({ visible: false, saving: false, form: { id: null, slug: '', name: '', icon: '', description: '', questionTarget: 50 } as CatForm })

function openCatEdit(c?: CategoryVO): void {
  catDialog.form = c
    ? { id: c.id, slug: c.slug, name: c.name, icon: c.icon ?? '', description: c.description ?? '', questionTarget: c.questionTarget }
    : { id: null, slug: '', name: '', icon: '', description: '', questionTarget: 50 }
  catDialog.visible = true
}

async function saveCat(): Promise<void> {
  const f = catDialog.form
  if (!f.name.trim()) {
    ElMessage.warning('分类名称必填')
    return
  }
  if (!f.slug.trim()) {
    ElMessage.warning('分类 slug（英文标识）必填')
    return
  }
  const pid = positionIdOf(catPosition.value)
  if (!pid) {
    ElMessage.warning('请先选择岗位')
    return
  }
  catDialog.saving = true
  try {
    const payload: CategorySaveReq = { positionId: pid, name: f.name.trim(), slug: f.slug.trim(), icon: f.icon.trim() || undefined, description: f.description.trim() || undefined, questionTarget: f.questionTarget }
    if (f.id) {
      await adminUpdateCategory(f.id, payload)
      ElMessage.success('分类已更新')
    } else {
      await adminCreateCategory(payload)
      ElMessage.success('分类已创建')
    }
    catDialog.visible = false
    positionStore.invalidateCategories(catPosition.value)
    await loadCategories()
  } catch {
    /* 全局提示 */
  } finally {
    catDialog.saving = false
  }
}

async function removeCat(c: CategoryVO): Promise<void> {
  try {
    await ElMessageBox.confirm(`确认删除分类「${c.name}」？分类下有题目时将被拒绝（B4103）。`, '删除确认', {
      confirmButtonText: '确认删除',
      cancelButtonText: '取消',
      type: 'error',
    })
  } catch {
    return
  }
  await withLoading(async () => {
    try {
      await adminDeleteCategory(c.id)
      positionStore.invalidateCategories(catPosition.value)
      ElMessage.success('分类已删除')
      await loadCategories()
    } catch (e) {
      if (e instanceof ApiError && String(e.code) === 'B4103') {
        ElMessage.warning(`删除被拒绝（B4103）：${e.message}。请先迁移分类下的题目。`)
      }
      /* 其余错误已全局提示 */
    }
  })
}

async function toggleCatStatus(c: CategoryVO): Promise<void> {
  // CategoryVO 契约未含 status 字段：后端支持时展示切换（缺省视为上线）
  const cur = (c as CategoryVO & { status?: 0 | 1 }).status ?? 1
  const next: 0 | 1 = cur === 1 ? 0 : 1
  await withLoading(async () => {
    await adminSetCategoryStatus(c.id, next)
    positionStore.invalidateCategories(catPosition.value)
    ElMessage.success(next === 1 ? '分类已上线' : '分类已下线')
    await loadCategories()
  })
}

/* ================= Tab3 知识点 ================= */

const knowTree = ref<KnowledgeNodeVO[]>([])
const knCategories = ref<CategoryVO[]>([])
const knCategorySlug = ref('')

function currentKnCategoryId(): number | null {
  return knCategories.value.find((c) => c.slug === knCategorySlug.value)?.id ?? null
}

async function loadKnowledge(): Promise<void> {
  if (!knPosition.value || !knCategorySlug.value) {
    knowTree.value = []
    return
  }
  await withLoading(async () => {
    knowTree.value = await knowledgeTree(knPosition.value, knCategorySlug.value)
  })
}

/** 岗位切换：先独立加载分类，选定分类后再拉取该分类知识树 */
async function loadKnCategories(): Promise<void> {
  knCategorySlug.value = ''
  knowTree.value = []
  knCategories.value = []
  if (!knPosition.value) return
  try {
    knCategories.value = await listCategories(knPosition.value)
  } catch {
    knCategories.value = []
  }
  knCategorySlug.value = knCategories.value[0]?.slug ?? ''
  if (knCategorySlug.value) await loadKnowledge()
}

interface KnForm {
  parentId: number
  parentName: string
  id: number | null
  categoryId: number | null
  slug: string
  name: string
}
const knDialog = reactive({ visible: false, saving: false, form: { parentId: 0, parentName: '', id: null, categoryId: null, slug: '', name: '' } as KnForm })

function openKnCreate(parent?: KnowledgeNodeVO): void {
  knDialog.form = {
    parentId: parent?.id ?? 0,
    parentName: parent?.name ?? '（根节点）',
    id: null,
    categoryId: currentKnCategoryId(),
    slug: '',
    name: '',
  }
  knDialog.visible = true
}

/** 在知识树中查找节点的父节点与所属分类 */
function findNodeContext(nodes: KnowledgeNodeVO[], id: number, parentId: number, parentName: string, categoryId: number | null): { parentId: number; parentName: string; categoryId: number | null } | null {
  for (const n of nodes) {
    if (n.id === id) return { parentId, parentName, categoryId }
    const hit = findNodeContext(n.children ?? [], id, n.id, n.name, categoryId)
    if (hit) return hit
  }
  return null
}

async function saveKn(): Promise<void> {
  const f = knDialog.form
  if (!f.slug.trim() || !f.name.trim()) {
    ElMessage.warning('知识点 slug 与名称必填')
    return
  }
  const pid = positionIdOf(knPosition.value)
  if (!pid) {
    ElMessage.warning('请先选择岗位')
    return
  }
  if (!f.categoryId) {
    ElMessage.warning('请选择知识点所属分类')
    return
  }
  knDialog.saving = true
  try {
    const payload: KnowledgeSaveReq = {
      positionId: pid,
      categoryId: f.categoryId,
      parentId: f.parentId ?? 0,
      slug: f.slug.trim(),
      name: f.name.trim(),
    }
    if (f.id) {
      await adminUpdateKnowledge(f.id, payload)
      ElMessage.success('知识点已更新')
    } else {
      await adminCreateKnowledge(payload)
      ElMessage.success('知识点已创建')
    }
    knDialog.visible = false
    positionStore.invalidateTree(knPosition.value)
    const targetSlug = knCategories.value.find((c) => c.id === f.categoryId)?.slug ?? knCategorySlug.value
    knCategorySlug.value = targetSlug
    await loadKnowledge()
  } catch {
    /* 全局提示 */
  } finally {
    knDialog.saving = false
  }
}

function openKnRename(node: KnowledgeNodeVO): void {
  const ctx = findNodeContext(knowTree.value, node.id, 0, '', currentKnCategoryId())
  knDialog.form = {
    parentId: ctx?.parentId ?? 0,
    parentName: ctx?.parentName || '（根节点）',
    id: node.id,
    categoryId: ctx?.categoryId ?? currentKnCategoryId(),
    slug: node.slug,
    name: node.name,
  }
  knDialog.visible = true
}

async function removeKn(node: KnowledgeNodeVO): Promise<void> {
  try {
    await ElMessageBox.confirm(`确认删除知识点「${node.name}」（含子节点引用校验）？`, '删除确认', {
      confirmButtonText: '确认删除',
      cancelButtonText: '取消',
      type: 'error',
    })
  } catch {
    return
  }
  await withLoading(async () => {
    await adminDeleteKnowledge(node.id)
    positionStore.invalidateTree(knPosition.value)
    ElMessage.success('知识点已删除')
    await loadKnowledge()
  })
}

/* ================= Tab4 标签 ================= */

const tags = ref<TagVO[]>([])
const tagFilters = reactive({ type: '' as '' | TagType, position: '' })

async function loadTags(): Promise<void> {
  await withLoading(async () => {
    tags.value = await adminListTags({
      type: tagFilters.type || undefined,
      position: tagFilters.position || undefined,
    })
  })
}

interface TagForm {
  id: number | null
  name: string
  type: TagType
  positionId: number | null
}
const tagDialog = reactive({ visible: false, saving: false, form: { id: null, name: '', type: 'enterprise', positionId: null } as TagForm })

function defaultTagPositionId(): number | null {
  return positionIdOf(tagFilters.position) ?? positionIdOf(positionStore.currentCode) ?? positionStore.positions[0]?.id ?? null
}

function openTagEdit(t?: TagVO): void {
  tagDialog.form = t
    ? { id: t.id, name: t.name, type: t.type === 'enterprise' ? 'enterprise' : 'topic', positionId: defaultTagPositionId() }
    : { id: null, name: '', type: tagFilters.type || 'enterprise', positionId: defaultTagPositionId() }
  tagDialog.visible = true
}

async function saveTag(): Promise<void> {
  const f = tagDialog.form
  if (!f.name.trim()) {
    ElMessage.warning('标签名称必填')
    return
  }
  if (f.type !== 'topic' && f.type !== 'enterprise') {
    ElMessage.warning('标签类型仅支持 topic / enterprise')
    return
  }
  if (!f.positionId) {
    ElMessage.warning('请选择标签所属岗位（positionId）')
    return
  }
  tagDialog.saving = true
  try {
    const payload: TagSaveReq = { positionId: f.positionId, name: f.name.trim(), type: f.type }
    if (f.id) {
      await adminUpdateTag(f.id, payload)
      ElMessage.success('标签已更新')
    } else {
      await adminCreateTag(payload)
      ElMessage.success('标签已创建')
    }
    tagDialog.visible = false
    await loadTags()
  } catch {
    /* 全局提示 */
  } finally {
    tagDialog.saving = false
  }
}

/* ================= 初始化 ================= */

onMounted(async () => {
  try {
    await positionStore.fetchPositions()
  } catch {
    /* 全局提示 */
  }
  await loadPositions()
  // 默认选中首个可用岗位便于分类 / 知识点 Tab 直接可用
  const first = positionStore.positions.find((p) => p.status === 1) ?? positionStore.positions[0]
  if (first) {
    catPosition.value = first.code
    knPosition.value = first.code
    void loadCategories()
    void loadKnCategories()
  }
  void loadTags()
})

const totalTarget = computed<number>(() => positions.value.reduce((s, p) => s + p.questionTarget, 0))
const totalQuestions = computed<number>(() => positions.value.reduce((s, p) => s + p.questionCount, 0))
</script>

<template>
  <div>
    <PageHeader title="体系管理" subtitle="岗位 / 分类 / 知识点 / 标签四层题库目录（B23~B26），配额加总 07 §4">
      <template #actions>
        <el-button v-if="tab === 'positions'" type="primary" :icon="Plus" @click="openPosEdit()">新建岗位</el-button>
        <el-button v-else-if="tab === 'categories'" type="primary" :icon="Plus" :disabled="!catPosition" @click="openCatEdit()">新建分类</el-button>
        <el-button v-else-if="tab === 'knowledge'" type="primary" :icon="Plus" :disabled="!knPosition || !knCategorySlug" @click="openKnCreate()">新建根节点</el-button>
        <el-button v-else type="primary" :icon="Plus" @click="openTagEdit()">新建标签</el-button>
      </template>
    </PageHeader>

    <el-tabs v-model="tab" class="tx-tabs">
      <!-- ===== 岗位 ===== -->
      <el-tab-pane label="岗位" name="positions">
        <div class="v2-card">
          <el-table :data="positions" v-loading="pageLoading" size="small">
            <el-table-column label="岗位" min-width="140">
              <template #default="{ row }">
                <b>{{ row.name }}</b>
                <span class="tiny muted mono">{{ row.code }}</span>
              </template>
            </el-table-column>
            <el-table-column label="说明" min-width="200" show-overflow-tooltip prop="description" />
            <el-table-column label="题量 / 配额" width="200">
              <template #default="{ row }">
                <div class="quota-cell">
                  <div class="v2-progress" :class="posTargetRate(row as PositionVO) >= 100 ? 'success' : ''">
                    <i :style="{ width: `${posTargetRate(row as PositionVO)}%` }" />
                  </div>
                  <span class="tiny mono">{{ row.questionCount }}/{{ row.questionTarget }}</span>
                </div>
              </template>
            </el-table-column>
            <el-table-column label="状态" width="96" align="center">
              <template #default="{ row }">
                <el-tag size="small" :type="row.status === 1 ? 'success' : 'info'" effect="light">
                  {{ row.status === 1 ? '已上线' : '预留' }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="170" fixed="right">
              <template #default="{ row }">
                <el-button size="small" text type="primary" @click="openPosEdit(row as PositionVO)">编辑</el-button>
                <el-button size="small" text :type="row.status === 1 ? 'warning' : 'success'" @click="togglePosStatus(row as PositionVO)">
                  {{ row.status === 1 ? '下线' : '上线' }}
                </el-button>
              </template>
            </el-table-column>
            <template #empty>
              <EmptyState description="暂无岗位" />
            </template>
          </el-table>
        </div>
        <p class="small muted foot-note">
          配额加总核验：全部岗位目标 {{ totalTarget }} 题 · 当前 {{ totalQuestions }} 题（07 §4 question_target 配额；预留岗位配额 0 禁止导入 R10）。
        </p>
      </el-tab-pane>

      <!-- ===== 分类 ===== -->
      <el-tab-pane label="分类" name="categories">
        <div class="toolbar">
          <el-select v-model="catPosition" placeholder="选择岗位" class="sel" @change="loadCategories">
            <el-option v-for="p in positionStore.positions" :key="p.code" :value="p.code" :label="p.name" />
          </el-select>
          <span class="muted small">{{ categories.length }} 个分类</span>
        </div>
        <div class="v2-card">
          <el-table :data="categories" v-loading="pageLoading" size="small">
            <el-table-column label="分类" min-width="140">
              <template #default="{ row }">
                <b>{{ row.name }}</b>
                <span class="tiny muted mono">{{ row.slug }}</span>
              </template>
            </el-table-column>
            <el-table-column label="说明" min-width="200" show-overflow-tooltip prop="description" />
            <el-table-column label="题量 / 配额" width="200">
              <template #default="{ row }">
                <div class="quota-cell">
                  <div class="v2-progress" :class="(row.questionTarget as number) > 0 && (row.questionCount as number) >= (row.questionTarget as number) ? 'success' : ''">
                    <i :style="{ width: `${row.questionTarget ? Math.min(100, Math.round(((row.questionCount as number) / (row.questionTarget as number)) * 100)) : 0}%` }" />
                  </div>
                  <span class="tiny mono">{{ row.questionCount }}/{{ row.questionTarget }}</span>
                </div>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="200" fixed="right">
              <template #default="{ row }">
                <el-button size="small" text type="primary" @click="openCatEdit(row as CategoryVO)">编辑</el-button>
                <el-button size="small" text @click="toggleCatStatus(row as CategoryVO)">上下线</el-button>
                <el-button size="small" text type="danger" @click="removeCat(row as CategoryVO)">删除</el-button>
              </template>
            </el-table-column>
            <template #empty>
              <EmptyState description="该岗位暂无分类" />
            </template>
          </el-table>
        </div>
        <p class="small muted foot-note">删除保护：分类下存在题目时服务端返回 409 B4103，需先迁移题目。提示：公开 B2 分类读模型未返回 status 字段，下线后此处默认按上线态展示，待后端管理读契约补齐。</p>
      </el-tab-pane>

      <!-- ===== 知识点 ===== -->
      <el-tab-pane label="知识点" name="knowledge">
        <div class="toolbar">
          <el-select v-model="knPosition" placeholder="选择岗位" class="sel" @change="loadKnCategories">
            <el-option v-for="p in positionStore.positions" :key="p.code" :value="p.code" :label="p.name" />
          </el-select>
          <el-select v-model="knCategorySlug" placeholder="选择分类（B3 必填）" class="sel" @change="loadKnowledge">
            <el-option v-for="c in knCategories" :key="c.id" :value="c.slug" :label="c.name" />
          </el-select>
          <span class="muted small">按分类加载知识树 · 题量/目标实时统计</span>
        </div>
        <div class="v2-card kn-card" v-loading="pageLoading">
          <el-tree
            v-if="knowTree.length"
            :data="knowTree"
            node-key="id"
            default-expand-all
            :expand-on-click-node="false"
            :props="{ label: 'name', children: 'children' }"
          >
            <template #default="{ data }">
              <div class="kn-node">
                <span class="kn-name">{{ data.name }}</span>
                <span class="v2-tag mono">{{ data.slug }}</span>
                <span class="tiny muted mono">{{ data.questionCount }}/{{ data.targetCount }}</span>
                <span class="kn-ops">
                  <el-button size="small" text type="primary" @click="openKnCreate(data as KnowledgeNodeVO)">加子级</el-button>
                  <el-button size="small" text @click="openKnRename(data as KnowledgeNodeVO)">重命名</el-button>
                  <el-button size="small" text type="danger" @click="removeKn(data as KnowledgeNodeVO)">删除</el-button>
                </span>
              </div>
            </template>
          </el-tree>
          <EmptyState v-else :description="knCategorySlug ? '该分类暂无知识点树' : '请先选择岗位与分类'" />
        </div>
        <p class="small muted foot-note">parentId=0 建根节点；分类（categoryId）与岗位为后端 KnowledgeSaveReq 必填项；删除前服务端校验子节点与题目引用。</p>
      </el-tab-pane>

      <!-- ===== 标签 ===== -->
      <el-tab-pane label="标签" name="tags">
        <div class="toolbar">
          <el-select v-model="tagFilters.type" placeholder="全部类型" clearable class="sel" @change="loadTags">
            <el-option value="enterprise" label="企业高频（enterprise）" />
            <el-option value="topic" label="主题标签（topic）" />
          </el-select>
          <el-select v-model="tagFilters.position" placeholder="全部岗位" clearable class="sel" @change="loadTags">
            <el-option v-for="p in positionStore.positions" :key="p.code" :value="p.code" :label="p.name" />
          </el-select>
          <span class="muted small">{{ tags.length }} 个标签</span>
        </div>
        <div class="v2-card">
          <el-table :data="tags" v-loading="pageLoading" size="small">
            <el-table-column label="ID" prop="id" width="72" />
            <el-table-column label="名称" min-width="160">
              <template #default="{ row }">
                <el-tag size="small" :type="row.type === 'enterprise' ? 'danger' : 'primary'" effect="plain">{{ row.name }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="类型" width="140" align="center">
              <template #default="{ row }">
                <span class="v2-tag" :class="row.type === 'enterprise' ? 'v2-tag-danger' : 'v2-tag-brand'">
                  {{ row.type === 'enterprise' ? '企业高频' : '主题标签' }}
                </span>
              </template>
            </el-table-column>
            <el-table-column label="限定岗位" width="120">
              <template #default="{ row }">
                <span class="mono small muted">{{ row.positionCode || '—' }}</span>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="100" fixed="right">
              <template #default="{ row }">
                <el-button size="small" text type="primary" @click="openTagEdit(row as TagVO)">编辑</el-button>
              </template>
            </el-table-column>
            <template #empty>
              <EmptyState description="暂无标签">
                <template #action>
                  <el-button size="small" type="primary" @click="openTagEdit()">新建标签</el-button>
                </template>
              </EmptyState>
            </template>
          </el-table>
        </div>
        <p class="small muted foot-note">企业高频标签是 R11 校验域：题目 enterpriseTags 必须已在 tag 表登记；标签无删除接口，如需停用请改名归档。注：TagVO 未返回岗位编码，编辑时请核对所属岗位（positionId）。</p>
      </el-tab-pane>
    </el-tabs>

    <!-- 岗位编辑弹窗 -->
    <el-dialog v-model="posDialog.visible" :title="posDialog.form.id ? '编辑岗位' : '新建岗位'" width="480px">
      <el-form label-width="88px" label-position="left">
        <el-form-item label="code">
          <el-input v-model="posDialog.form.code" :disabled="!!posDialog.form.id" placeholder="例：java" maxlength="32" />
        </el-form-item>
        <el-form-item label="名称">
          <el-input v-model="posDialog.form.name" placeholder="例：Java 后端" maxlength="32" />
        </el-form-item>
        <el-form-item label="图标">
          <el-input v-model="posDialog.form.icon" placeholder="emoji 或 icon 名（选填）" maxlength="32" />
        </el-form-item>
        <el-form-item label="说明">
          <el-input v-model="posDialog.form.description" type="textarea" :rows="2" maxlength="200" />
        </el-form-item>
        <el-form-item label="题目配额">
          <el-input-number v-model="posDialog.form.questionTarget" :min="0" :max="100000" :step="50" />
          <span class="tiny muted">07 §4 配额（预留岗位为 0）</span>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="posDialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="posDialog.saving" @click="savePos">保存</el-button>
      </template>
    </el-dialog>

    <!-- 分类编辑弹窗 -->
    <el-dialog v-model="catDialog.visible" :title="catDialog.form.id ? '编辑分类' : `新建分类（${catPosition}）`" width="480px">
      <el-form label-width="88px" label-position="left">
        <el-form-item label="slug">
          <el-input v-model="catDialog.form.slug" :disabled="!!catDialog.form.id" placeholder="例：concurrency" maxlength="64" />
        </el-form-item>
        <el-form-item label="名称">
          <el-input v-model="catDialog.form.name" placeholder="例：并发编程" maxlength="32" />
        </el-form-item>
        <el-form-item label="图标">
          <el-input v-model="catDialog.form.icon" placeholder="emoji 或 icon 名（选填）" maxlength="32" />
        </el-form-item>
        <el-form-item label="说明">
          <el-input v-model="catDialog.form.description" type="textarea" :rows="2" maxlength="200" />
        </el-form-item>
        <el-form-item label="题目配额">
          <el-input-number v-model="catDialog.form.questionTarget" :min="0" :max="10000" :step="5" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="catDialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="catDialog.saving" @click="saveCat">保存</el-button>
      </template>
    </el-dialog>

    <!-- 知识点编辑弹窗 -->
    <el-dialog v-model="knDialog.visible" :title="knDialog.form.id ? '编辑知识点' : `新建知识点（父级：${knDialog.form.parentName}）`" width="480px">
      <el-form label-width="88px" label-position="left">
        <el-form-item label="所属分类">
          <el-select v-model="knDialog.form.categoryId" class="w100" placeholder="选择所属分类（必填）">
            <el-option v-for="c in knCategories" :key="c.id" :value="c.id" :label="c.name" />
          </el-select>
        </el-form-item>
        <el-form-item label="slug">
          <el-input v-model="knDialog.form.slug" placeholder="例：thread-pool" maxlength="64" />
        </el-form-item>
        <el-form-item label="名称">
          <el-input v-model="knDialog.form.name" placeholder="例：线程池" maxlength="64" />
        </el-form-item>
        <p class="tiny muted">父级：{{ knDialog.form.parentName }}（parentId={{ knDialog.form.parentId || 0 }}）</p>
      </el-form>
      <template #footer>
        <el-button @click="knDialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="knDialog.saving" @click="saveKn">保存</el-button>
      </template>
    </el-dialog>

    <!-- 标签编辑弹窗 -->
    <el-dialog v-model="tagDialog.visible" :title="tagDialog.form.id ? '编辑标签' : '新建标签'" width="440px">
      <el-form label-width="88px" label-position="left">
        <el-form-item label="名称">
          <el-input v-model="tagDialog.form.name" placeholder="例：阿里巴巴" maxlength="32" />
        </el-form-item>
        <el-form-item label="类型">
          <el-select v-model="tagDialog.form.type" class="w100">
            <el-option value="enterprise" label="企业高频（enterprise）" />
            <el-option value="topic" label="主题标签（topic）" />
          </el-select>
        </el-form-item>
        <el-form-item label="所属岗位">
          <el-select v-model="tagDialog.form.positionId" class="w100" placeholder="选择所属岗位（必填）">
            <el-option v-for="p in positionStore.positions" :key="p.id" :value="p.id" :label="p.name" />
          </el-select>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="tagDialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="tagDialog.saving" @click="saveTag">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.toolbar {
  display: flex;
  align-items: center;
  gap: var(--v2-space-3);
  margin-bottom: var(--v2-space-4);
}
.sel {
  width: 220px;
}
.quota-cell {
  display: flex;
  align-items: center;
  gap: var(--v2-space-2);
}
.quota-cell .v2-progress {
  flex: 1;
  min-width: 60px;
}
.foot-note {
  margin-top: var(--v2-space-3);
}
.kn-card {
  padding: var(--v2-space-3) var(--v2-space-4);
  min-height: 160px;
}
.kn-node {
  display: flex;
  align-items: center;
  gap: var(--v2-space-2);
  flex: 1;
  min-width: 0;
  padding: 2px 0;
}
.kn-name {
  font-weight: 600;
  color: var(--v2-text-1);
}
.kn-ops {
  margin-left: auto;
  display: none;
  flex-shrink: 0;
}
.kn-node:hover .kn-ops {
  display: inline-flex;
}
.w100 {
  width: 100%;
}

@media (max-width: 767px) {
  .kn-ops {
    display: inline-flex;
  }
}
</style>
