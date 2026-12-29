<script setup lang="ts">
/**
 * U5/U6/U20 题库中心（B4 多维筛选 / B7 全文搜索 / L1 按学习状态过滤）
 * - 左侧筛选面板：岗位（跟随 usePositionStore）/ 分类 / 难度 / 频度 / 企业标签 / 学习状态 / 关键词
 * - 查询路由：关键词 → B7（仅岗位）；选了学习状态 → L1（仅岗位+分类）；其余 → B4 全量筛选
 * - B01 可见即生效：不支持的条件随模式切换自动清理并禁用（控件旁解释原因），
 *   列表按请求序号落地，快速切换时不显示旧结果
 * - 高密度题目卡片 + 快速收藏（L3/L4）+ 行内标记学习状态（L6）+ 分页
 */
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Search } from '@element-plus/icons-vue'
import * as bankApi from '@/api/bank'
import { addFavorite, listFavorites, listLearnQuestions, questionLearnState, removeFavorite, updateLearnStatus } from '@/api/learning'
import type { CategoryVO, Difficulty, Frequency, LearnStatus, PageResult, PositionVO, QuestionBrief, QuestionLearnItem } from '@/api/types'
import EmptyState from '@/components/EmptyState.vue'
import PageHeader from '@/components/PageHeader.vue'
import { useAuthStore } from '@/stores/auth'
import { usePositionStore } from '@/stores/position'
import {
  BANK_MODE_HINT,
  clearUnsupportedFilters,
  createSeqGuard,
  resolveBankQueryMode,
  type BankQueryMode,
} from '@/utils/queryState'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const pos = usePositionStore()

/* ---------- 筛选状态 ---------- */
const category = ref('')
const difficulty = ref<Difficulty | 0>(0)
const frequency = ref<Frequency | 0>(0)
const entTag = ref('')
const knowledge = ref('')
const tag = ref('')
const learnStatus = ref<'' | 'unlearned' | 'learned' | 'reviewing'>('')
const sort = ref<'-createdAt' | 'createdAt' | ''>('')
const kwDraft = ref('')
const keyword = ref('')

const categories = ref<CategoryVO[]>([])
/** 企业标签候选项：从已加载题目中动态收集（用户端无公开标签清单接口） */
const entTagOptions = ref<string[]>([])

/* ---------- 列表状态 ---------- */
const loading = ref(false)
const error = ref('')
const items = ref<QuestionBrief[]>([])
const total = ref(0)
const page = ref(1)
const size = ref(20)

/* 收藏 / 学习状态的本地覆盖（列表接口不回传个人态） */
const favMap = ref<Record<number, boolean>>({})
const statusMap = ref<Record<number, LearnStatus>>({})

const mobileFilterOpen = ref(false)

/* ---------- 查询模式（B01：可见即生效） ---------- */
/** 关键词 → 仅岗位；学习状态 → 岗位+分类；其余 → 全量。切换模式时由 load() 清理不支持的条件 */
const queryMode = computed<BankQueryMode>(() => resolveBankQueryMode(keyword.value, learnStatus.value))
/** 禁用控件旁的就近解释文案（normal 模式为空） */
const modeHint = computed(() => BANK_MODE_HINT[queryMode.value])
const modeNormal = computed(() => queryMode.value === 'normal')
/** 分类与学习状态在关键词模式下不可用 */
const modeLocked = computed(() => queryMode.value === 'keyword')
/** 难度 / 频度 / 企业标签 / 排序仅在普通筛选模式可用 */
const advLocked = computed(() => queryMode.value !== 'normal')

/** 按当前查询模式清理不支持的条件（B01：不显示未生效筛选） */
function normalizeFiltersToMode(): void {
  const snapshot = {
    category: category.value,
    difficulty: difficulty.value,
    frequency: frequency.value,
    entTag: entTag.value,
    knowledge: knowledge.value,
    tag: tag.value,
    learnStatus: learnStatus.value,
    sort: sort.value,
  }
  clearUnsupportedFilters(queryMode.value, snapshot)
  category.value = snapshot.category
  difficulty.value = snapshot.difficulty
  frequency.value = snapshot.frequency
  entTag.value = snapshot.entTag
  knowledge.value = snapshot.knowledge
  tag.value = snapshot.tag
  learnStatus.value = snapshot.learnStatus
  sort.value = snapshot.sort
}

/** 05 §5.2 排序白名单：仅 createdAt / -createdAt（其余值后端返回 G0101） */
const SORT_OPTS: { value: '-createdAt' | 'createdAt'; label: string }[] = [
  { value: '-createdAt', label: '最新优先' },
  { value: 'createdAt', label: '最早优先' },
]
const LEARN_STATUS_OPTS: { value: 'unlearned' | 'learned' | 'reviewing'; label: string }[] = [
  { value: 'unlearned', label: '未学' },
  { value: 'learned', label: '已掌握' },
  { value: 'reviewing', label: '待复习' },
]
const DIFF_OPTS: { value: Difficulty; label: string }[] = [
  { value: 1, label: '简单' },
  { value: 2, label: '中等' },
  { value: 3, label: '困难' },
]
const FREQ_OPTS: { value: Frequency; label: string }[] = [
  { value: 3, label: '高频' },
  { value: 2, label: '常考' },
  { value: 1, label: '拓展' },
]

const diffLabel = (d: number): string => (d === 1 ? '简单' : d === 2 ? '中等' : '困难')
const freqLabel = (f: number): string => (f === 3 ? '高频' : f === 2 ? '常考' : '拓展')

/** 生效筛选计数（面板入口徽标）：只统计当前查询模式下真正参与请求的条件 */
const activeFilterCount = computed(() => {
  if (queryMode.value === 'keyword') return 1
  let n = 0
  if (category.value) n += 1
  if (learnStatus.value) n += 1
  if (modeNormal.value) {
    if (difficulty.value) n += 1
    if (frequency.value) n += 1
    if (entTag.value) n += 1
    if (knowledge.value) n += 1
    if (tag.value) n += 1
    if (sort.value) n += 1
  }
  return n
})

/* ---------- 数据加载 ---------- */

function collectEntTags(list: QuestionBrief[]): void {
  const seen = new Set(entTagOptions.value)
  for (const q of list) for (const t of q.enterpriseTags) seen.add(t)
  entTagOptions.value = [...seen]
}

let prefetchGen = 0
/** 列表查询序号守卫（B01）：快速切换筛选时按请求序号舍弃旧结果 */
const listGuard = createSeqGuard()
const touchedFavIds = new Set<number>()

/** 预取当前页题目个人学习态与收藏态（questionLearnState） */
async function loadPersonalStates(qids: number[], gen: number): Promise<void> {
  if (!auth.isLoggedIn || qids.length === 0) return
  const results = await Promise.all(
    qids.map((id) => questionLearnState(id).then((st) => ({ id, st })).catch(() => null)),
  )
  if (gen !== prefetchGen || !auth.isLoggedIn) return
  const nextStatus = { ...statusMap.value }
  const nextFav = { ...favMap.value }
  for (const r of results) {
    if (!r) continue
    nextStatus[r.id] = r.st.status
    if (!touchedFavIds.has(r.id)) nextFav[r.id] = r.st.favorited
  }
  statusMap.value = nextStatus
  favMap.value = nextFav
}

/** 登录后预取用户收藏清单（分页拉全，保证 ★ 展示与取消收藏正确） */
async function loadFavoritesMap(): Promise<void> {
  if (!auth.isLoggedIn) return
  try {
    const ids = new Set<number>()
    let p = 1
    let totalCount = 0
    for (;;) {
      const res = await listFavorites({ page: p, size: 100 })
      totalCount = res.total
      for (const f of res.list) ids.add(f.questionId)
      if (res.list.length === 0 || ids.size >= totalCount || p >= 20) break
      p += 1
    }
    const nextMap: Record<number, boolean> = {}
    for (const id of ids) nextMap[id] = true
    for (const id of touchedFavIds) {
      if (id in favMap.value) nextMap[id] = favMap.value[id]
    }
    favMap.value = nextMap
  } catch {
    /* 收藏预取失败不阻断题目列表 */
  }
}

async function load(): Promise<void> {
  // B01：先清理当前模式不支持的条件，保证请求参数与界面所见一致
  normalizeFiltersToMode()
  const seq = listGuard.next()
  loading.value = true
  error.value = ''
  try {
    let res: PageResult<QuestionLearnItem>
    const q = keyword.value.trim()
    if (q) {
      // B7 全文搜索（匿名；仅岗位维度）
      res = await bankApi.searchQuestions({ q, position: pos.currentCode, page: page.value, size: size.value })
    } else if (learnStatus.value) {
      // L1 按学习状态过滤（登录；岗位+分类维度）
      res = await listLearnQuestions({
        learnStatus: learnStatus.value,
        position: pos.currentCode,
        category: category.value || undefined,
        page: page.value,
        size: size.value,
      })
    } else {
      // B4 多维筛选
      res = await bankApi.listQuestions({
        position: pos.currentCode,
        category: category.value || undefined,
        difficulty: difficulty.value || undefined,
        frequency: frequency.value || undefined,
        enterpriseTag: entTag.value || undefined,
        knowledge: knowledge.value || undefined,
        tag: tag.value || undefined,
        sort: sort.value || undefined,
        page: page.value,
        size: size.value,
      })
    }
    if (!listGuard.isCurrent(seq)) return // 已有更新的查询，按请求序号舍弃旧结果
    items.value = res.list
    total.value = res.total
    const learnPatch: Record<number, LearnStatus> = {}
    for (const q of res.list) if (typeof q.learnStatus === 'number') learnPatch[q.id] = q.learnStatus
    statusMap.value = { ...statusMap.value, ...learnPatch }
    collectEntTags(res.list)
    const gen = ++prefetchGen
    if (auth.isLoggedIn) void loadPersonalStates(res.list.map((q) => q.id), gen)
  } catch {
    if (!listGuard.isCurrent(seq)) return
    error.value = '题目加载失败，请稍后重试'
  } finally {
    if (listGuard.isCurrent(seq)) loading.value = false
  }
}

function resetPageAndLoad(): void {
  page.value = 1
  void load()
}

function applyKeyword(): void {
  keyword.value = kwDraft.value.trim()
  resetPageAndLoad()
}

function clearKeyword(): void {
  kwDraft.value = ''
  keyword.value = ''
  resetPageAndLoad()
}

function resetFilters(): void {
  category.value = ''
  difficulty.value = 0
  frequency.value = 0
  entTag.value = ''
  knowledge.value = ''
  tag.value = ''
  learnStatus.value = ''
  sort.value = ''
  keyword.value = ''
  kwDraft.value = ''
  resetPageAndLoad()
}

function onSizeChange(): void {
  page.value = 1
  void load()
}

function closeMobileFilter(): void {
  mobileFilterOpen.value = false
}

/* ---------- 个人态快捷操作 ---------- */

function requireLogin(): boolean {
  if (auth.isLoggedIn) return true
  ElMessage.warning('登录后可收藏与标记学习状态')
  void router.push({ path: '/login', query: { redirect: route.fullPath } })
  return false
}

function isFav(id: number): boolean {
  return favMap.value[id] === true
}

async function toggleFav(q: QuestionBrief): Promise<void> {
  if (!requireLogin()) return
  const next = !isFav(q.id)
  touchedFavIds.add(q.id)
  favMap.value = { ...favMap.value, [q.id]: next }
  try {
    if (next) {
      await addFavorite(q.id)
      ElMessage.success('已加入收藏')
    } else {
      await removeFavorite(q.id)
      ElMessage.success('已取消收藏')
    }
  } catch {
    favMap.value = { ...favMap.value, [q.id]: !next }
  }
}

function statusOf(id: number): LearnStatus {
  return statusMap.value[id] ?? 0
}

async function setStatus(q: QuestionBrief, next: LearnStatus): Promise<void> {
  if (!requireLogin()) return
  if (statusOf(q.id) === next) return
  const prev = statusOf(q.id)
  statusMap.value = { ...statusMap.value, [q.id]: next }
  try {
    await updateLearnStatus(q.id, next)
    ElMessage.success(`已标记为「${next === 1 ? '已掌握' : next === 2 ? '待复习' : '未学'}」`)
  } catch {
    statusMap.value = { ...statusMap.value, [q.id]: prev }
  }
}

function goQuestion(id: number): void {
  void router.push({ name: 'question-detail', params: { id } })
}

/* ---------- 岗位 ---------- */

function pickPosition(p: PositionVO): void {
  if (p.status !== 1) {
    ElMessage.info(`${p.name} 建设中，敬请期待`)
    return
  }
  pos.switchTo(p.code)
}

onMounted(() => {
  // 支持全局搜索 / 分类 / 知识点 / 标签入口深链：/bank?q=xxx&category=slug&knowledge=...&tag=...
  const qc = typeof route.query.q === 'string' ? route.query.q : ''
  const cat = typeof route.query.category === 'string' ? route.query.category : ''
  kwDraft.value = qc
  keyword.value = qc
  category.value = cat
  knowledge.value = typeof route.query.knowledge === 'string' ? route.query.knowledge : ''
  tag.value = typeof route.query.tag === 'string' ? route.query.tag : ''
  void pos.fetchPositions()
  void pos.fetchCategories().then((list) => {
    categories.value = list
  })
  void load()
  if (auth.isLoggedIn) void loadFavoritesMap()
})

// 页内顶栏全局搜索 / 路由 query 变化时立即刷新列表
watch(
  () => [route.query.q, route.query.category, route.query.knowledge, route.query.tag],
  ([qVal, catVal, knowVal, tagVal]) => {
    const nextQ = typeof qVal === 'string' ? qVal : ''
    const nextCat = typeof catVal === 'string' ? catVal : ''
    const nextKnow = typeof knowVal === 'string' ? knowVal : ''
    const nextTag = typeof tagVal === 'string' ? tagVal : ''
    if (nextQ === keyword.value && nextCat === category.value && nextKnow === knowledge.value && nextTag === tag.value) return
    keyword.value = nextQ
    kwDraft.value = nextQ
    category.value = nextCat
    knowledge.value = nextKnow
    tag.value = nextTag
    resetPageAndLoad()
  },
)

watch(
  () => auth.isLoggedIn,
  (loggedIn) => {
    if (loggedIn) {
      void loadFavoritesMap()
      void loadPersonalStates(items.value.map((q) => q.id), ++prefetchGen)
    } else {
      favMap.value = {}
      statusMap.value = {}
    }
  },
)

watch(() => pos.currentCode, () => {
  category.value = ''
  entTag.value = ''
  categories.value = []
  void pos.fetchCategories().then((list) => {
    categories.value = list
  })
  resetPageAndLoad()
})
</script>

<template>
  <div class="bank-page">
    <PageHeader title="题库中心" subtitle="多维筛选高密度刷题 · 收藏与学习状态随手标记">
      <template #actions>
        <div class="kw-box">
          <el-input
            v-model="kwDraft"
            placeholder="搜索标题 / 标签 / 知识点"
            clearable
            :prefix-icon="Search"
            @keyup.enter="applyKeyword"
            @clear="clearKeyword"
          />
          <el-button type="primary" @click="applyKeyword">搜索</el-button>
        </div>
        <el-badge :value="activeFilterCount" :hidden="!activeFilterCount" type="primary">
          <el-button class="filter-toggle" @click="mobileFilterOpen = true">筛选</el-button>
        </el-badge>
      </template>
    </PageHeader>

    <!-- 移动端筛选遮罩 -->
    <div v-if="mobileFilterOpen" class="filter-mask" @click="closeMobileFilter" />

    <div class="bank-layout">
      <!-- 筛选面板（≥1024px 常驻侧栏；小屏抽屉化） -->
      <aside class="v2-card filter-panel" :class="{ open: mobileFilterOpen }">
        <div class="row-between panel-top">
          <span class="small muted">筛选条件</span>
          <el-button text size="small" type="primary" @click="closeMobileFilter">收起 ✕</el-button>
        </div>

        <!-- 岗位 -->
        <div class="fgrp">
          <p class="ft">岗位</p>
          <div class="pos-tabs">
            <button
              v-for="p in pos.positions"
              :key="p.code"
              type="button"
              class="pos-tab"
              :class="{ active: pos.currentCode === p.code, locked: p.status !== 1 }"
              @click="pickPosition(p)"
            >
              {{ p.name }}{{ p.status !== 1 ? ' 🔒' : '' }}
            </button>
          </div>
        </div>

        <!-- 分类（关键词模式下不可用，控件旁解释原因） -->
        <div class="fgrp">
          <p class="ft">分类</p>
          <p v-if="modeLocked" class="mode-hint">{{ modeHint }}</p>
          <button
            type="button"
            class="fitem"
            :class="{ active: category === '' }"
            :disabled="modeLocked"
            @click="category = ''; resetPageAndLoad()"
          >
            <span>全部分类</span>
          </button>
          <button
            v-for="c in categories"
            :key="c.id"
            type="button"
            class="fitem"
            :class="{ active: category === c.slug }"
            :disabled="modeLocked"
            @click="category = c.slug; resetPageAndLoad()"
          >
            <span class="truncate">{{ c.name }}</span>
            <span class="n">{{ c.questionCount }}</span>
          </button>
        </div>

        <!-- 难度（仅普通筛选模式可用） -->
        <div class="fgrp">
          <p class="ft">难度</p>
          <p v-if="advLocked" class="mode-hint">{{ modeHint }}</p>
          <button
            type="button"
            class="fitem"
            :class="{ active: difficulty === 0 }"
            :disabled="advLocked"
            @click="difficulty = 0; resetPageAndLoad()"
          >
            <span>全部难度</span>
          </button>
          <button
            v-for="o in DIFF_OPTS"
            :key="o.value"
            type="button"
            class="fitem"
            :class="{ active: difficulty === o.value }"
            :disabled="advLocked"
            @click="difficulty = o.value; resetPageAndLoad()"
          >
            <span>{{ o.label }}</span>
          </button>
        </div>

        <!-- 频度（仅普通筛选模式可用） -->
        <div class="fgrp">
          <p class="ft">考察频度</p>
          <p v-if="advLocked" class="mode-hint">{{ modeHint }}</p>
          <button
            type="button"
            class="fitem"
            :class="{ active: frequency === 0 }"
            :disabled="advLocked"
            @click="frequency = 0; resetPageAndLoad()"
          >
            <span>全部频度</span>
          </button>
          <button
            v-for="o in FREQ_OPTS"
            :key="o.value"
            type="button"
            class="fitem"
            :class="{ active: frequency === o.value }"
            :disabled="advLocked"
            @click="frequency = o.value; resetPageAndLoad()"
          >
            <span>{{ o.label }}</span>
          </button>
        </div>

        <!-- 学习状态（L1；关键词模式下不可用） -->
        <div class="fgrp">
          <p class="ft">学习状态</p>
          <p v-if="modeLocked" class="mode-hint">{{ modeHint }}</p>
          <button
            type="button"
            class="fitem"
            :class="{ active: learnStatus === '' }"
            :disabled="modeLocked"
            @click="learnStatus = ''; resetPageAndLoad()"
          >
            <span>全部状态</span>
          </button>
          <button
            v-for="o in LEARN_STATUS_OPTS"
            :key="o.value"
            type="button"
            class="fitem"
            :class="{ active: learnStatus === o.value }"
            :disabled="modeLocked"
            @click="learnStatus = o.value; resetPageAndLoad()"
          >
            <span>只看{{ o.label }}</span>
          </button>
        </div>

        <!-- 企业标签（动态候选；仅普通筛选模式可用） -->
        <div class="fgrp">
          <p class="ft">企业标签</p>
          <p v-if="advLocked" class="mode-hint">{{ modeHint }}</p>
          <template v-if="entTagOptions.length">
            <button
              v-for="t in entTagOptions"
              :key="t"
              type="button"
              class="fitem"
              :class="{ active: entTag === t }"
              :disabled="advLocked"
              @click="entTag = entTag === t ? '' : t; resetPageAndLoad()"
            >
              <span class="truncate">{{ t }}</span>
            </button>
          </template>
          <p v-else class="tiny muted">刷到的题目会自动汇总企业标签</p>
        </div>

        <div class="fgrp">
          <el-button size="small" style="width: 100%" @click="resetFilters">重置全部筛选</el-button>
        </div>
      </aside>

      <!-- 列表主区 -->
      <div class="flex1 bank-main">
        <div class="row-between list-toolbar">
          <span class="muted small">
            <template v-if="keyword">「{{ keyword }}」的搜索结果</template>
            <template v-else-if="learnStatus">只看{{ LEARN_STATUS_OPTS.find((o) => o.value === learnStatus)?.label }}题</template>
            <template v-else>共 <b class="result-num">{{ total }}</b> 道题</template>
          </span>
          <div class="row" style="gap: var(--v2-space-2)">
            <span class="tiny muted hide-xs">排序</span>
            <el-tooltip :content="modeHint" :disabled="modeNormal" placement="top">
              <el-select
                :model-value="sort"
                size="small"
                clearable
                style="width: 108px"
                placeholder="默认排序"
                aria-label="排序方式"
                :disabled="!modeNormal"
                @change="(v: string) => { sort = (v || '') as '-createdAt' | 'createdAt' | ''; resetPageAndLoad() }"
              >
                <el-option v-for="o in SORT_OPTS" :key="o.value" :value="o.value" :label="o.label" />
              </el-select>
            </el-tooltip>
          </div>
        </div>

        <div v-if="knowledge || tag" class="row wrap active-chips">
          <el-tag v-if="knowledge" closable size="small" @close="knowledge = ''; resetPageAndLoad()">知识点：{{ knowledge }}</el-tag>
          <el-tag v-if="tag" closable size="small" type="warning" @close="tag = ''; resetPageAndLoad()">标签：{{ tag }}</el-tag>
        </div>

        <div v-if="error" class="v2-card v2-card-pad error-box">
          <p class="muted">{{ error }}</p>
          <el-button size="small" type="primary" plain @click="load">重试</el-button>
        </div>

        <!-- 骨架 -->
        <div v-else-if="loading" class="qcard-list">
          <div v-for="i in 5" :key="i" class="v2-card qcard">
            <div class="v2-skeleton sk-title" />
            <div class="v2-skeleton sk-line" />
          </div>
        </div>

        <EmptyState
          v-else-if="!items.length"
          :description="keyword ? '没有匹配的题目，换个关键词试试' : '当前筛选条件下暂无题目'"
          glyph="🔍"
        >
          <template #action>
            <el-button type="primary" plain @click="resetFilters">重置筛选</el-button>
          </template>
        </EmptyState>

        <!-- 高密度题目卡片 -->
        <div v-else class="qcard-list">
          <article
            v-for="q in items"
            :key="q.id"
            class="v2-card qcard"
            role="button"
            tabindex="0"
            @click="goQuestion(q.id)"
            @keyup.enter="goQuestion(q.id)"
          >
            <div class="qcard-head">
              <h3 class="qtitle">{{ q.title }}</h3>
              <div class="qcard-quick">
                <el-tooltip :content="isFav(q.id) ? '取消收藏' : '收藏'" placement="top">
                  <button type="button" class="star-btn" :class="{ on: isFav(q.id) }" @click.stop="toggleFav(q)">
                    {{ isFav(q.id) ? '★' : '☆' }}
                  </button>
                </el-tooltip>
                <el-select
                  size="small"
                  class="status-select"
                  :model-value="statusOf(q.id)"
                  aria-label="标记学习状态"
                  @click.stop
                  @change="(v: LearnStatus) => setStatus(q, v)"
                >
                  <el-option :value="0" label="未学" />
                  <el-option :value="1" label="已掌握" />
                  <el-option :value="2" label="待复习" />
                </el-select>
              </div>
            </div>
            <div class="qmeta">
              <span class="v2-tag" :class="`diff-${q.difficulty}`">{{ diffLabel(q.difficulty) }}</span>
              <span class="v2-tag" :class="`freq-${q.frequency}`">{{ freqLabel(q.frequency) }}</span>
              <span v-for="t in q.tags.slice(0, 3)" :key="t" class="v2-tag">{{ t }}</span>
              <span v-for="e in q.enterpriseTags.slice(0, 2)" :key="e" class="v2-tag v2-tag-brand">{{ e }}</span>
              <span class="tiny muted q-views">👁 {{ q.viewCount }}</span>
            </div>
          </article>
        </div>

        <div v-if="total > size && !loading" class="pager">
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
  </div>
</template>

<style scoped>
.kw-box {
  display: flex;
  gap: var(--v2-space-2);
  width: 300px;
}
@media (max-width: 767px) {
  .kw-box {
    width: 100%;
  }
}
.filter-toggle {
  display: none;
}

.bank-layout {
  display: grid;
  grid-template-columns: 264px minmax(0, 1fr);
  gap: var(--v2-space-5);
  align-items: start;
}
@media (min-width: 1440px) {
  .bank-layout {
    grid-template-columns: 300px minmax(0, 1fr);
  }
}

/* ---------- 筛选面板 ---------- */
.filter-panel {
  position: sticky;
  top: calc(var(--v2-topbar-h) + var(--v2-space-4));
  max-height: calc(100vh - var(--v2-topbar-h) - var(--v2-space-6));
  overflow-y: auto;
}
.panel-top {
  padding: var(--v2-space-3) var(--v2-space-4) 0;
}
.panel-top .el-button {
  visibility: hidden;
}
.filter-mask {
  display: none;
}

.fgrp {
  padding: var(--v2-space-4);
  border-bottom: 1px solid var(--v2-border-2);
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.fgrp:last-child {
  border-bottom: 0;
}
.ft {
  font-size: var(--v2-fs-2);
  color: var(--v2-text-3);
  margin-bottom: var(--v2-space-2);
}
.fitem {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: var(--v2-space-2);
  padding: 5px 8px;
  border-radius: var(--v2-radius-sm);
  cursor: pointer;
  font-size: var(--v2-fs-3);
  color: var(--v2-text-2);
  background: transparent;
  border: 0;
  text-align: left;
  font-family: inherit;
  min-width: 0;
}
.fitem:hover {
  background: var(--v2-bg-subtle);
  color: var(--v2-text-1);
}
.fitem.active {
  background: var(--v2-brand-weak);
  color: var(--v2-brand);
  font-weight: 600;
}
.fitem .n {
  color: var(--v2-text-4);
  font-size: var(--v2-fs-2);
  font-variant-numeric: tabular-nums;
  flex-shrink: 0;
}
.fitem.active .n {
  color: var(--v2-brand);
}
/* B01：当前查询模式不支持的条件禁用 + 就近解释 */
.fitem:disabled {
  cursor: not-allowed;
  opacity: 0.45;
}
.fitem:disabled:hover {
  background: transparent;
  color: var(--v2-text-2);
}
.fitem.active:disabled {
  background: var(--v2-bg-subtle);
  color: var(--v2-text-2);
  font-weight: 400;
}
.mode-hint {
  margin: 0 0 var(--v2-space-2);
  padding: 5px 8px;
  border-radius: var(--v2-radius-sm);
  background: var(--v2-bg-subtle);
  color: var(--v2-text-2);
  font-size: var(--v2-fs-2);
  line-height: var(--v2-lh-base);
}

.pos-tabs {
  display: flex;
  gap: var(--v2-space-2);
}
.pos-tab {
  flex: 1;
  text-align: center;
  padding: 8px 4px;
  border-radius: var(--v2-radius-sm);
  font-size: var(--v2-fs-2);
  cursor: pointer;
  border: 1px solid var(--v2-border-2);
  color: var(--v2-text-2);
  background: var(--v2-bg-card);
  white-space: nowrap;
  font-family: inherit;
}
.pos-tab.active {
  border-color: var(--v2-brand);
  color: var(--v2-brand);
  background: var(--v2-brand-weak);
  font-weight: 600;
}
.pos-tab.locked {
  color: var(--v2-text-4);
  cursor: not-allowed;
}

/* ---------- 列表 ---------- */
.list-toolbar {
  margin-bottom: var(--v2-space-3);
}
.result-num {
  color: var(--v2-brand);
  font-variant-numeric: tabular-nums;
}
.active-chips {
  gap: var(--v2-space-2);
  margin-bottom: var(--v2-space-3);
}
.error-box {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--v2-space-4);
}

.qcard-list {
  display: flex;
  flex-direction: column;
  gap: var(--v2-space-3);
}
.qcard {
  padding: var(--v2-space-4) var(--v2-space-5);
  cursor: pointer;
  transition: border-color 0.15s ease, box-shadow 0.15s ease;
}
.qcard:hover {
  border-color: var(--v2-brand);
  box-shadow: var(--v2-shadow-md);
}
.qcard-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--v2-space-4);
}
.qtitle {
  font-size: var(--v2-fs-4);
  font-weight: 600;
  color: var(--v2-text-1);
  line-height: var(--v2-lh-tight);
  min-width: 0;
}
.qcard:hover .qtitle {
  color: var(--v2-brand);
}
.qcard-quick {
  display: flex;
  align-items: center;
  gap: var(--v2-space-2);
  flex-shrink: 0;
}
.star-btn {
  width: 30px;
  height: 30px;
  border-radius: var(--v2-radius-sm);
  border: 1px solid var(--v2-border-2);
  background: var(--v2-bg-card);
  color: var(--v2-text-3);
  cursor: pointer;
  font-size: var(--v2-fs-4);
  line-height: 1;
  display: grid;
  place-items: center;
}
.star-btn:hover {
  border-color: var(--v2-warning);
  color: var(--v2-warning);
}
.star-btn.on {
  color: var(--v2-warning);
  border-color: transparent;
  background: var(--v2-warning-weak);
}
.status-select {
  width: 92px;
}
.qmeta {
  display: flex;
  align-items: center;
  gap: var(--v2-space-2);
  flex-wrap: wrap;
  font-size: var(--v2-fs-2);
  color: var(--v2-text-3);
  margin-top: var(--v2-space-2);
}
.q-views {
  margin-left: auto;
}

.diff-1 {
  background: var(--v2-success-weak);
  color: var(--v2-success);
  border-color: transparent;
  font-weight: 600;
}
.diff-2 {
  background: var(--v2-warning-weak);
  color: var(--v2-warning);
  border-color: transparent;
  font-weight: 600;
}
.diff-3 {
  background: var(--v2-danger-weak);
  color: var(--v2-danger);
  border-color: transparent;
  font-weight: 600;
}
.freq-3 {
  color: var(--v2-frequency-high);
  font-weight: 600;
}
.freq-2 {
  color: var(--v2-frequency-mid);
}
.freq-1 {
  color: var(--v2-frequency-low);
}

.qcard .v2-skeleton + .v2-skeleton {
  margin-top: var(--v2-space-3);
}
.sk-title {
  height: 18px;
  width: 70%;
}
.sk-line {
  height: 12px;
  width: 45%;
}

.pager {
  display: flex;
  justify-content: center;
  padding: var(--v2-space-5) 0 var(--v2-space-2);
}

/* ---------- 小屏抽屉化 ---------- */
@media (max-width: 1023px) {
  .bank-layout {
    grid-template-columns: minmax(0, 1fr);
  }
  .filter-toggle {
    display: inline-flex;
  }
  .filter-panel {
    position: fixed;
    z-index: var(--v2-z-drawer);
    top: calc(var(--v2-topbar-h) + var(--v2-space-2));
    left: var(--v2-space-3);
    right: var(--v2-space-3);
    max-height: 72vh;
    transform: translateY(-140%);
    transition: transform 0.2s ease;
    box-shadow: var(--v2-shadow-lg);
  }
  .filter-panel.open {
    transform: translateY(0);
  }
  .panel-top .el-button {
    visibility: visible;
  }
  .filter-mask {
    display: block;
    position: fixed;
    inset: var(--v2-topbar-h) 0 0 0;
    z-index: calc(var(--v2-z-drawer) - 1);
    background: var(--v2-bg-mask);
  }
}
@media (max-width: 767px) {
  .q-views {
    display: none;
  }
}
</style>
