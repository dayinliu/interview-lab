<script setup lang="ts">
/**
 * A3 题目编辑器（B13/B14/B15/B16）：双栏 9 维结构化 Markdown 编辑
 * 左栏：基本信息（岗位/分类/知识点/难度/频度/标签）+ 9 维 Tab 编辑
 * （① 题干 ② 速答 ③ 深度解析 ④ 实战案例 ⑤ 代码示例 ⑥ 常见误区 ⑦ 面试官追问 ⑧ 版本差异 ⑨ 关联知识）
 * 右栏：用户端视角实时 MarkdownView 全文预览 + 与 svc-bank 同构的机检预检提示。
 * 路由 /admin/questions/editor/:id?（id 缺省为新建）。
 */
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { onBeforeRouteLeave, useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Delete, Plus, Rank } from '@element-plus/icons-vue'
import PageHeader from '@/components/PageHeader.vue'
import MarkdownView from '@/components/MarkdownView.vue'
import { adminCreateQuestion, adminListTags, adminQuestionDetail, adminSetQuestionStatus, adminUpdateQuestion, knowledgeTree, listCategories } from '@/api/bank'
import { ApiError } from '@/utils/http'
import type { CategoryVO, Difficulty, FollowUp, Frequency, KnowledgeNodeVO, QuestionEditVO, QuestionSaveReq, TagVO } from '@/api/types'
import { usePositionStore } from '@/stores/position'

const route = useRoute()
const router = useRouter()
const positionStore = usePositionStore()

const editId = computed<number | null>(() => {
  const raw = route.params.id
  const n = Number(Array.isArray(raw) ? raw[0] : raw)
  return Number.isFinite(n) && n > 0 ? n : null
})

const pageLoading = ref(false)
const saving = ref(false)
const dirty = ref(false)
let hydrating = false

/* ---------------- 表单状态 ---------------- */

interface FollowUpRow {
  question: string
  hint: string
}
/** 关联知识行：id 在回填时保留、新行以 0 占位（服务端按 slug 解析） */
interface RelatedRow {
  id: number
  slug: string
  name: string
}

const form = reactive({
  title: '',
  positionCode: '',
  categorySlug: '',
  knowledgeSlug: '',
  difficulty: 2 as Difficulty,
  frequency: 2 as Frequency,
  stem: '',
  quickAnswer: '',
  deepAnalysis: '',
  caseStudy: '',
  codeExample: '',
  pitfalls: '',
  versionDiff: '',
  followUps: [{ question: '', hint: '' }] as FollowUpRow[],
  related: [] as RelatedRow[],
  techTagIds: [] as number[],
  entTagIds: [] as number[],
})

/** 编辑回填时的只读运营数据 */
const qcInfo = reactive({ qcStatus: -1, qualityScore: 0 })

const activeTab = ref('stem')

interface DimTab {
  key: string
  /** 对应 form 上的字段名（Markdown 文本维度） */
  field?: 'stem' | 'quickAnswer' | 'deepAnalysis' | 'caseStudy' | 'codeExample' | 'pitfalls' | 'versionDiff'
  label: string
  hint: string
}
const DIM_TABS: DimTab[] = [
  { key: 'stem', field: 'stem', label: '① 题干', hint: '题目正文，支持 Markdown（必填）' },
  { key: 'quick', field: 'quickAnswer', label: '② 速答', hint: '面试速答 30~200 字（R04 必填）' },
  { key: 'deep', field: 'deepAnalysis', label: '③ 深度解析', hint: '深度解析 ≥300 字（R04 必填）' },
  { key: 'case', field: 'caseStudy', label: '④ 案例', hint: '实战案例（选填）' },
  { key: 'code', field: 'codeExample', label: '⑤ 代码', hint: '代码示例，必须 ```语言 围栏（R08）' },
  { key: 'pitfall', field: 'pitfalls', label: '⑥ 误区', hint: '常见误区（高频题建议填写）' },
  { key: 'followups', label: '⑦ 追问', hint: '面试官追问 1~5 条（R03 必填）' },
  { key: 'version', field: 'versionDiff', label: '⑧ 版本', hint: '版本差异（涉版本演进必填 · R07）' },
  { key: 'related', label: '⑨ 关联', hint: '关联知识 slug ≤5（R10）' },
]

/** 用户主动切换岗位时联动刷新分类 / 知识点（回填路径不走此回调） */
async function onPositionChange(): Promise<void> {
  form.categorySlug = ''
  form.knowledgeSlug = ''
  knowTree.value = []
  await loadCategoriesForPosition(form.positionCode)
}

/** 用户主动切换分类时，按所选分类独立加载知识树（B3 category 必填） */
async function onCategoryChange(): Promise<void> {
  form.knowledgeSlug = ''
  await loadKnowledgeTreeForCategory(form.positionCode, form.categorySlug)
}

/* ---------------- 选项数据 ---------------- */

const categories = ref<CategoryVO[]>([])
const knowTree = ref<KnowledgeNodeVO[]>([])
const techTags = ref<TagVO[]>([])
const entTags = ref<TagVO[]>([])

/** 知识树扁平化（供下拉选择） */
const knowOptions = computed<{ id: number; slug: string; name: string; path: string }[]>(() => {
  const out: { id: number; slug: string; name: string; path: string }[] = []
  const walk = (nodes: KnowledgeNodeVO[], prefix: string): void => {
    for (const n of nodes) {
      const path = prefix ? `${prefix} / ${n.name}` : n.name
      out.push({ id: n.id, slug: n.slug, name: n.name, path })
      if (n.children?.length) walk(n.children, path)
    }
  }
  walk(knowTree.value, '')
  return out
})

const catIdBySlug = computed<Record<string, number>>(() => {
  const map: Record<string, number> = {}
  for (const c of categories.value) map[c.slug] = c.id
  return map
})
const knowIdBySlug = computed<Record<string, number>>(() => {
  const map: Record<string, number> = {}
  for (const k of knowOptions.value) map[k.slug] = k.id
  return map
})

/** 分类列表独立加载：B3 知识树失败不影响分类下拉 */
async function loadCategoriesForPosition(position: string): Promise<void> {
  if (!position) {
    categories.value = []
    return
  }
  try {
    categories.value = await listCategories(position)
    if (form.categorySlug && !catIdBySlug.value[form.categorySlug]) form.categorySlug = ''
  } catch {
    categories.value = []
  }
}

async function loadKnowledgeTreeForCategory(position: string, categorySlug: string): Promise<void> {
  if (!position || !categorySlug) {
    knowTree.value = []
    return
  }
  try {
    knowTree.value = await knowledgeTree(position, categorySlug)
  } catch {
    knowTree.value = []
  }
}

async function loadOptions(position: string, categorySlug = form.categorySlug): Promise<void> {
  if (!position) {
    categories.value = []
    knowTree.value = []
    return
  }
  await loadCategoriesForPosition(position)
  await loadKnowledgeTreeForCategory(position, categorySlug)
}

async function loadTags(): Promise<void> {
  try {
    const all = await adminListTags({})
    techTags.value = all.filter((t) => t.type === 'topic')
    entTags.value = all.filter((t) => t.type === 'enterprise')
  } catch {
    /* 全局提示 */
  }
}

/* ---------------- 编辑回填 / 载荷组装 ---------------- */

function fillForm(vo: QuestionEditVO): void {
  hydrating = true
  form.title = vo.title
  form.positionCode = vo.positionCode
  form.categorySlug = vo.categorySlug
  form.knowledgeSlug = vo.knowledgeSlug ?? ''
  form.difficulty = vo.difficulty
  form.frequency = vo.frequency
  form.stem = vo.stem ?? ''
  form.quickAnswer = vo.quickAnswer ?? ''
  form.deepAnalysis = vo.deepAnalysis ?? ''
  form.caseStudy = vo.caseStudy ?? ''
  form.codeExample = vo.codeExample ?? ''
  form.pitfalls = vo.pitfalls ?? ''
  form.versionDiff = vo.versionDiff ?? ''
  form.followUps = vo.followUps?.length ? vo.followUps.map((f) => ({ question: f.question, hint: f.hint })) : [{ question: '', hint: '' }]
  form.related = vo.relatedKnowledge?.map((slug) => ({ id: knowIdBySlug.value[slug] ?? 0, slug, name: knowOptions.value.find((k) => k.slug === slug)?.name ?? slug })) ?? []
  // 依名称回填标签 id（tag 表存在性由 R11 服务端校验）
  form.techTagIds = techTags.value.filter((t) => (vo.tags ?? []).includes(t.name)).map((t) => t.id)
  form.entTagIds = entTags.value.filter((t) => (vo.enterpriseTags ?? []).includes(t.name)).map((t) => t.id)
  qcInfo.qcStatus = vo.qcStatus
  qcInfo.qualityScore = vo.qualityScore
  hydrating = false
  dirty.value = false
}

async function loadQuestion(): Promise<void> {
  if (!editId.value) return
  pageLoading.value = true
  try {
    const vo = await adminQuestionDetail(editId.value)
    // 先按题目岗位加载分类 / 知识点，再回填（保证下拉选项可用）
    if (vo.positionCode) await loadOptions(vo.positionCode, vo.categorySlug)
    fillForm(vo)
  } catch {
    /* 全局提示 */
  } finally {
    pageLoading.value = false
  }
}

/** 路由参数变化（组件复用：新建→保存后带 id、切换编辑对象）时重新加载 */
watch(editId, () => {
  void loadQuestion()
})

function buildPayload(): QuestionSaveReq {
  const followUps: FollowUp[] = form.followUps
    .filter((f) => f.question.trim())
    .map((f) => ({ question: f.question.trim(), hint: f.hint.trim() }))
  const relatedKnowledge = form.related
    .map((r) => r.slug.trim())
    .filter(Boolean)
  return {
    position: form.positionCode,
    categorySlug: form.categorySlug,
    knowledgeSlug: form.knowledgeSlug || undefined,
    title: form.title.trim(),
    stem: form.stem || undefined,
    quickAnswer: form.quickAnswer,
    deepAnalysis: form.deepAnalysis,
    difficulty: form.difficulty,
    frequency: form.frequency,
    tags: form.techTagIds.map((id) => techTags.value.find((t) => t.id === id)?.name ?? '').filter(Boolean),
    enterpriseTags: form.entTagIds.map((id) => entTags.value.find((t) => t.id === id)?.name ?? '').filter(Boolean),
    caseStudy: form.caseStudy || undefined,
    codeExample: form.codeExample || undefined,
    pitfalls: form.pitfalls || undefined,
    versionDiff: form.versionDiff || undefined,
    followUps,
    relatedKnowledge,
  }
}

function validate(): boolean {
  if (!form.title.trim()) {
    ElMessage.warning('请填写标题')
    activeTab.value = 'basic'
    return false
  }
  if (!form.positionCode) {
    ElMessage.warning('请选择岗位')
    activeTab.value = 'basic'
    return false
  }
  if (!form.categorySlug) {
    ElMessage.warning('请选择分类')
    activeTab.value = 'basic'
    return false
  }
  if (!form.stem.trim()) {
    ElMessage.warning('请填写 ① 题干')
    activeTab.value = 'stem'
    return false
  }
  if (!form.quickAnswer.trim()) {
    ElMessage.warning('请填写 ② 面试速答')
    activeTab.value = 'quick'
    return false
  }
  if (!form.deepAnalysis.trim()) {
    ElMessage.warning('请填写 ③ 深度解析')
    activeTab.value = 'deep'
    return false
  }
  return true
}

async function save(publish: boolean): Promise<void> {
  if (!validate()) return
  saving.value = true
  try {
    const payload = buildPayload()
    let id = editId.value
    if (id) {
      await adminUpdateQuestion(id, payload)
    } else {
      const res = await adminCreateQuestion(payload)
      id = res.id
      dirty.value = false
      void router.replace(`/admin/questions/editor/${res.id}`)
    }
    dirty.value = false
    ElMessage.success(publish ? '已保存，正在提交上架…' : '草稿已保存')
    if (publish && id) {
      try {
        await adminSetQuestionStatus(id, 1)
        ElMessage.success(`题目 #${id} 已上架`)
      } catch (e) {
        if (e instanceof ApiError && String(e.code) === 'B1103') {
          ElMessage({
            type: 'warning',
            duration: 6000,
            message: `保存成功，但上架被质检门禁拦截（B1103）：${e.message}。`,
          })
        }
      }
    }
  } catch {
    /* 全局提示 */
  } finally {
    saving.value = false
  }
}

/* ---------------- 行级编辑（追问 / 关联） ---------------- */

function addFollowUp(): void {
  if (form.followUps.length >= 5) {
    ElMessage.warning('面试官追问最多 5 条（R03）')
    return
  }
  form.followUps.push({ question: '', hint: '' })
}
function removeFollowUp(i: number): void {
  form.followUps.splice(i, 1)
  if (form.followUps.length === 0) form.followUps.push({ question: '', hint: '' })
}
function addRelated(): void {
  if (form.related.length >= 5) {
    ElMessage.warning('关联知识最多 5 条（R10）')
    return
  }
  form.related.push({ id: 0, slug: '', name: '' })
}
function removeRelated(i: number): void {
  form.related.splice(i, 1)
}

/* ---------------- 机检预检（与导入器同构规则的客户端提示） ---------------- */

interface CheckChip {
  ok: boolean
  required: boolean
  label: string
}
const checks = computed<CheckChip[]>(() => {
  const qLen = form.quickAnswer.trim().length
  const dLen = form.deepAnalysis.trim().length
  const fuCount = form.followUps.filter((f) => f.question.trim()).length
  return [
    { ok: Boolean(form.title.trim()), required: true, label: '标题已填' },
    { ok: Boolean(form.stem.trim()), required: true, label: '① 题干已填' },
    { ok: qLen >= 30 && qLen <= 200, required: true, label: `② 速答 ${qLen} 字（30~200）` },
    { ok: dLen >= 300, required: true, label: `③ 深度 ${dLen} 字（≥300）` },
    { ok: !form.codeExample.trim() || form.codeExample.includes('```'), required: true, label: '⑤ 代码 ``` 围栏（R08）' },
    { ok: fuCount >= 1 && fuCount <= 5, required: true, label: `⑦ 追问 ${fuCount} 条（1~5 · R03）` },
    { ok: form.related.length <= 5, required: false, label: `⑨ 关联 ${form.related.length} 条（≤5 · R10）` },
    { ok: form.entTagIds.length > 0 || form.techTagIds.length > 0, required: false, label: '标签（R11 企业标签需在 tag 表）' },
  ]
})

/* ---------------- 右栏全文预览（用户端视角） ---------------- */

const previewMd = computed<string>(() => {
  const sec = (title: string, body: string): string => (body.trim() ? `## ${title}\n\n${body.trim()}\n\n` : '')
  let md = `# ${form.title.trim() || '（未命名题目）'}\n\n`
  md += sec('题目', form.stem)
  md += sec('面试速答', form.quickAnswer)
  md += sec('深度解析', form.deepAnalysis)
  md += sec('实战案例', form.caseStudy)
  md += sec('代码示例', form.codeExample)
  md += sec('常见误区', form.pitfalls)
  const fus = form.followUps.filter((f) => f.question.trim())
  if (fus.length) {
    md += '## 面试官追问\n\n'
    for (const [i, f] of fus.entries()) md += `**追问 ${i + 1}**：${f.question}\n\n> 应对要点：${f.hint || '（待补充）'}\n\n`
  }
  md += sec('版本差异', form.versionDiff)
  const rels = form.related.filter((r) => r.slug.trim())
  if (rels.length) md += `## 关联知识\n\n${rels.map((r) => `- ${r.name || r.slug}（\`${r.slug}\`）`).join('\n')}\n\n`
  return md
})

/* ---------------- 脏标记与离开守卫 ---------------- */

watch(form, () => {
  if (!hydrating) dirty.value = true
}, { deep: true })

const unguard = onBeforeRouteLeave(async () => {
  if (!dirty.value) return true
  try {
    await ElMessageBox.confirm('当前编辑内容尚未保存，确认离开？', '离开确认', {
      confirmButtonText: '直接离开',
      cancelButtonText: '留在页面',
      type: 'warning',
    })
    return true
  } catch {
    return false
  }
})
onBeforeUnmount(unguard)

/* ---------------- 初始化 ---------------- */

onMounted(async () => {
  pageLoading.value = true
  try {
    await positionStore.fetchPositions()
    await loadTags()
    if (editId.value) {
      await loadQuestion()
    } else if (!form.positionCode) {
      form.positionCode = positionStore.currentCode || 'java'
      await loadOptions(form.positionCode)
    }
  } finally {
    pageLoading.value = false
  }
})

const QC_TEXT: Record<number, string> = { 0: '未检', 1: '质检通过', 2: '质检有问题' }
</script>

<template>
  <div v-loading="pageLoading">
    <PageHeader :title="editId ? `编辑题目 #${editId}` : '新建题目'" subtitle="双栏 9 维结构化编辑：左侧编辑、右侧用户端视角实时预览（B13~B16）">
      <template #extra>
        <div class="row wrap meta-chips">
          <span v-if="editId" class="v2-tag" :class="qcInfo.qcStatus === 1 ? 'v2-tag-success' : qcInfo.qcStatus === 2 ? 'v2-tag-danger' : ''">
            {{ QC_TEXT[qcInfo.qcStatus] ?? '质检未知' }} · {{ qcInfo.qualityScore }} 分
          </span>
          <span v-if="dirty" class="v2-tag v2-tag-warning">未保存</span>
        </div>
      </template>
      <template #actions>
        <el-button @click="router.push('/admin/questions')">返回列表</el-button>
        <el-button :loading="saving" @click="save(false)">存草稿</el-button>
        <el-button type="primary" :loading="saving" @click="save(true)">保存并上架</el-button>
      </template>
    </PageHeader>

    <div class="editor-grid">
      <!-- 左栏：基本信息 + 9 维 Tab -->
      <section class="v2-card editor-left">
        <el-tabs v-model="activeTab" class="editor-tabs">
          <el-tab-pane label="基本信息" name="basic">
            <div class="form-grid">
              <div class="span2">
                <label>标题 <i class="req">*</i><span class="muted small">（唯一业务键：岗位 + 分类 + 归一化标题）</span></label>
                <el-input v-model="form.title" placeholder="例：线程池核心参数与拒绝策略" maxlength="120" show-word-limit />
              </div>
              <div>
                <label>岗位 <i class="req">*</i></label>
                <el-select v-model="form.positionCode" class="w100" placeholder="选择岗位" @change="onPositionChange">
                  <el-option v-for="p in positionStore.positions" :key="p.code" :value="p.code" :label="p.name" />
                </el-select>
              </div>
              <div>
                <label>分类 <i class="req">*</i></label>
                <el-select v-model="form.categorySlug" class="w100" placeholder="先选岗位再选分类" :disabled="!form.positionCode" @change="onCategoryChange">
                  <el-option v-for="c in categories" :key="c.slug" :value="c.slug" :label="c.name" />
                </el-select>
              </div>
              <div>
                <label>知识点</label>
                <el-select v-model="form.knowledgeSlug" class="w100" :placeholder="form.categorySlug ? '选择知识点' : '请先选择分类'" clearable filterable :disabled="!form.positionCode || !form.categorySlug">
                  <el-option v-for="k in knowOptions" :key="k.slug" :value="k.slug" :label="k.path" />
                </el-select>
              </div>
              <div class="pair">
                <div>
                  <label>难度 <i class="req">*</i></label>
                  <el-select v-model="form.difficulty" class="w100">
                    <el-option :value="1" label="1 · 简单" />
                    <el-option :value="2" label="2 · 中等" />
                    <el-option :value="3" label="3 · 困难" />
                  </el-select>
                </div>
                <div>
                  <label>频度</label>
                  <el-select v-model="form.frequency" class="w100">
                    <el-option :value="1" label="1 · 拓展" />
                    <el-option :value="2" label="2 · 常考" />
                    <el-option :value="3" label="3 · 高频" />
                  </el-select>
                </div>
              </div>
              <div>
                <label>技术标签</label>
                <el-select v-model="form.techTagIds" class="w100" multiple filterable placeholder="选择技术标签（新建请到体系管理）">
                  <el-option v-for="t in techTags" :key="t.id" :value="t.id" :label="t.name" />
                </el-select>
              </div>
              <div>
                <label>企业标签 <span class="muted small">（R11 需在 tag 表）</span></label>
                <el-select v-model="form.entTagIds" class="w100" multiple filterable placeholder="选择企业标签">
                  <el-option v-for="t in entTags" :key="t.id" :value="t.id" :label="t.name" />
                </el-select>
              </div>
            </div>
          </el-tab-pane>

          <el-tab-pane v-for="dim in DIM_TABS" :key="dim.key" :label="dim.label" :name="dim.key">
            <!-- ⑦ 追问：行级编辑 -->
            <template v-if="dim.key === 'followups'">
              <p class="dim-hint muted small">{{ dim.hint }}</p>
              <div v-for="(fu, i) in form.followUps" :key="i" class="fu-row">
                <div class="fu-head">
                  <span class="v2-tag v2-tag-brand">追问 {{ i + 1 }}</span>
                  <el-button size="small" text type="danger" :icon="Delete" @click="removeFollowUp(i)" />
                </div>
                <el-input v-model="fu.question" placeholder="追问问题，例：为什么 corePoolSize 逐渐预热而不是直接拉满？" />
                <el-input v-model="fu.hint" type="textarea" :rows="2" placeholder="应对要点（提示面试者如何作答）" />
              </div>
              <el-button :icon="Plus" plain class="add-btn" @click="addFollowUp">添加追问（{{ form.followUps.length }}/5）</el-button>
            </template>

            <!-- ⑨ 关联知识：行级编辑 -->
            <template v-else-if="dim.key === 'related'">
              <p class="dim-hint muted small">{{ dim.hint }}</p>
              <div v-for="(rel, i) in form.related" :key="i" class="rel-row">
                <el-input v-model="rel.slug" class="rel-slug mono" placeholder="知识 slug（必填）" />
                <el-input v-model="rel.name" placeholder="显示名（选填，默认同 slug）" />
                <el-button size="small" text type="danger" :icon="Delete" @click="removeRelated(i)" />
              </div>
              <el-button :icon="Plus" plain class="add-btn" @click="addRelated">添加关联（{{ form.related.length }}/5）</el-button>
            </template>

            <!-- 其余维度：Markdown 文本域 -->
            <template v-else>
              <p class="dim-hint muted small">{{ dim.hint }}</p>
              <el-input
                v-if="dim.key === 'code'"
                v-model="form.codeExample"
                type="textarea"
                :rows="16"
                class="mono-area"
                spellcheck="false"
                placeholder="```java&#10;// 必须使用 ```语言 围栏（R08）&#10;```"
              />
              <el-input
                v-else-if="dim.key === 'deep'"
                v-model="form.deepAnalysis"
                type="textarea"
                :rows="16"
                placeholder="深度解析，≥300 字（R04）…"
              />
              <el-input v-else-if="dim.field" v-model="form[dim.field]" type="textarea" :rows="10" />
              <p v-if="dim.field" class="dim-count tiny muted">{{ form[dim.field].length }} 字</p>
            </template>
          </el-tab-pane>
        </el-tabs>
      </section>

      <!-- 右栏：实时预览 + 机检预检 -->
      <div class="editor-right">
        <section class="v2-card preview-card">
          <header class="v2-card-hd">
            <h3>实时预览</h3>
            <span class="sub">用户端视角 · 随左栏输入即时渲染</span>
          </header>
          <div class="preview-body">
            <MarkdownView :content="previewMd" empty-text="左侧输入内容后此处实时渲染" />
          </div>
        </section>

        <section class="v2-card">
          <header class="v2-card-hd">
            <h3>机检预检</h3>
            <span class="sub"><el-icon class="mid"><Rank /></el-icon> 与 svc-bank 导入器同构规则 · 客户端提示</span>
          </header>
          <div class="check-list">
            <span
              v-for="c in checks"
              :key="c.label"
              class="v2-tag"
              :class="c.ok ? 'v2-tag-success' : c.required ? 'v2-tag-danger' : 'v2-tag-warning'"
            >
              {{ c.ok ? '✓' : c.required ? '✕' : '!' }} {{ c.label }}
            </span>
          </div>
          <p class="small muted check-foot">机检规则 R01~R14 以服务端质检结果为准；上架门禁 qc=1 且 score≥80（B1103）。</p>
        </section>
      </div>
    </div>
  </div>
</template>

<style scoped>
.meta-chips {
  gap: var(--v2-space-2);
}

.editor-grid {
  display: grid;
  gap: var(--v2-space-5);
  grid-template-columns: minmax(0, 1fr) minmax(0, 1fr);
  align-items: start;
}
@media (max-width: 1365px) {
  .editor-grid {
    grid-template-columns: minmax(0, 1fr);
  }
}

.editor-tabs {
  padding: 0 var(--v2-space-5) var(--v2-space-5);
}
.form-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: var(--v2-space-4);
}
.form-grid .span2 {
  grid-column: span 2;
}
.form-grid label,
.dim-hint {
  display: block;
  margin-bottom: var(--v2-space-1);
  font-size: var(--v2-fs-2);
  color: var(--v2-text-2);
}
.req {
  color: var(--v2-danger);
  font-style: normal;
}
.pair {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: var(--v2-space-3);
}
.w100 {
  width: 100%;
}

.fu-row {
  display: flex;
  flex-direction: column;
  gap: var(--v2-space-2);
  padding: var(--v2-space-3);
  margin-bottom: var(--v2-space-3);
  border: 1px solid var(--v2-border-2);
  border-radius: var(--v2-radius-md);
  background: var(--v2-bg-sunken);
}
.fu-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.rel-row {
  display: flex;
  align-items: center;
  gap: var(--v2-space-2);
  margin-bottom: var(--v2-space-2);
}
.rel-slug {
  max-width: 220px;
}
.add-btn {
  width: 100%;
}

.mono-area :deep(textarea) {
  font-family: var(--v2-font-mono);
  font-size: var(--v2-fs-2);
}
.dim-count {
  text-align: right;
  margin-top: var(--v2-space-1);
}

.preview-body {
  padding: var(--v2-space-4) var(--v2-space-5);
  max-height: 560px;
  overflow-y: auto;
}
.check-list {
  display: flex;
  flex-wrap: wrap;
  gap: var(--v2-space-2);
  padding: var(--v2-space-4) var(--v2-space-5) 0;
}
.check-foot {
  padding: var(--v2-space-3) var(--v2-space-5) var(--v2-space-4);
  margin: 0;
}
.mid {
  vertical-align: -2px;
}

@media (max-width: 767px) {
  .form-grid {
    grid-template-columns: minmax(0, 1fr);
  }
  .form-grid .span2 {
    grid-column: span 1;
  }
}
</style>
