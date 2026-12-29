<script setup lang="ts">
/**
 * U8 随机抽题刷题（B6 抽题 → B5 逐题详情懒加载）
 * 沉浸式流程：配置 → 题干（答案默认折叠）→ 展开 9 维题解 → 标记已掌握 / 加入错题本 → 下一题
 * 进度条实时推进，整轮结束出小结。
 */
import { computed, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { questionDetail, randomQuestions } from '@/api/bank'
import { addWrong, updateLearnStatus } from '@/api/learning'
import type { CategoryVO, Difficulty, QuestionBrief, QuestionDetail } from '@/api/types'
import MarkdownView from '@/components/MarkdownView.vue'
import PageHeader from '@/components/PageHeader.vue'
import { usePositionStore } from '@/stores/position'

const router = useRouter()
const pos = usePositionStore()

type Phase = 'config' | 'running' | 'done'

const phase = ref<Phase>('config')
const configLoading = ref(false)

/* 配置项 */
const catFilter = ref('')
const diffFilter = ref<Difficulty | 0>(0)
const count = ref<5 | 10 | 20>(10)
const categories = ref<CategoryVO[]>([])

/* 会话状态 */
const queue = ref<QuestionBrief[]>([])
const idx = ref(0)
const detailMap = ref<Record<number, QuestionDetail>>({})
const detailLoading = ref(false)
const detailError = ref('')
const revealed = ref(false)
const masteredIds = ref<Set<number>>(new Set())
const wrongIds = ref<Set<number>>(new Set())

const current = computed<QuestionBrief | null>(() => queue.value[idx.value] ?? null)
const currentDetail = computed<QuestionDetail | null>(() => (current.value ? detailMap.value[current.value.id] ?? null : null))
const progressPct = computed(() => (queue.value.length ? Math.round(((idx.value + 1) / queue.value.length) * 100) : 0))

/* ---------- 配置 ---------- */

async function start(): Promise<void> {
  configLoading.value = true
  try {
    const list = await randomQuestions({
      count: count.value,
      position: pos.currentCode,
      category: catFilter.value || undefined,
      difficulty: diffFilter.value || undefined,
    })
    if (!list.length) {
      ElMessage.warning('当前筛选条件下没有可刷的题目，放宽一点条件试试')
      return
    }
    queue.value = list
    idx.value = 0
    detailMap.value = {}
    masteredIds.value = new Set()
    wrongIds.value = new Set()
    revealed.value = false
    detailError.value = ''
    phase.value = 'running'
    void loadDetail()
  } catch {
    /* 错误提示由 http 全局处理 */
  } finally {
    configLoading.value = false
  }
}

/* ---------- 详情懒加载（B6 只含题干级字段，答案需 B5） ---------- */

async function loadDetail(): Promise<void> {
  const q = current.value
  if (!q || detailMap.value[q.id]) return
  detailLoading.value = true
  detailError.value = ''
  try {
    const d = await questionDetail(q.id)
    detailMap.value = { ...detailMap.value, [q.id]: d }
  } catch {
    detailError.value = '题目详情加载失败'
  } finally {
    detailLoading.value = false
  }
}

watch(idx, () => {
  revealed.value = false
  void loadDetail()
})

/* ---------- 答题动作 ---------- */

async function markMastered(): Promise<void> {
  const q = current.value
  if (!q || masteredIds.value.has(q.id)) return
  try {
    await updateLearnStatus(q.id, 1)
    masteredIds.value = new Set(masteredIds.value).add(q.id)
    ElMessage.success('已标记为已掌握')
  } catch {
    /* 错误提示由 http 全局处理 */
  }
}

async function addToWrong(): Promise<void> {
  const q = current.value
  if (!q) return
  if (wrongIds.value.has(q.id)) {
    ElMessage.info('本题已在错题本中')
    return
  }
  try {
    await addWrong(q.id)
    wrongIds.value = new Set(wrongIds.value).add(q.id)
    ElMessage.success('已加入错题本，学习状态同步为待复习')
  } catch {
    /* 错误提示由 http 全局处理 */
  }
}

function prev(): void {
  if (idx.value > 0) idx.value -= 1
}

async function next(): Promise<void> {
  if (idx.value < queue.value.length - 1) {
    idx.value += 1
    return
  }
  // 最后一题 → 整轮小结
  if (wrongIds.value.size > 0) {
    try {
      await ElMessageBox.confirm(
        `本轮有 ${wrongIds.value.size} 道题已加入错题本，48 小时内记得复习。`,
        '本轮刷题完成',
        { confirmButtonText: '看小结', cancelButtonText: '知道了' },
      )
    } catch {
      /* 直接看小结 */
    }
  }
  phase.value = 'done'
}

function restart(): void {
  phase.value = 'config'
}

function goDetail(): void {
  const q = current.value
  if (q) void router.push({ name: 'question-detail', params: { id: q.id } })
}

const diffLabel = (d: number): string => (d === 1 ? '简单' : d === 2 ? '中等' : '困难')

onMounted(() => {
  void pos.fetchPositions()
  void pos.fetchCategories().then((list) => {
    categories.value = list
  })
})
</script>

<template>
  <div class="drill-page">
    <PageHeader
      v-if="phase === 'config'"
      title="随机刷题"
      subtitle="随机抽题沉浸式练习：先想再翻答案，标注掌握与错题"
    />

    <!-- ========== 配置 ========== -->
    <div v-if="phase === 'config'" class="v2-card v2-card-pad config-card">
      <div class="cfg-grid">
        <div>
          <p class="cfg-lb">岗位</p>
          <el-select :model-value="pos.currentCode" disabled style="width: 100%">
            <el-option :value="pos.currentCode" :label="pos.current?.name ?? pos.currentCode" />
          </el-select>
        </div>
        <div>
          <p class="cfg-lb">分类（可选）</p>
          <el-select v-model="catFilter" clearable placeholder="全部分类" style="width: 100%">
            <el-option v-for="c in categories" :key="c.id" :value="c.slug" :label="`${c.name}（${c.questionCount} 题）`" />
          </el-select>
        </div>
        <div>
          <p class="cfg-lb">难度（可选）</p>
          <el-select v-model="diffFilter" style="width: 100%">
            <el-option :value="0" label="不限难度" />
            <el-option :value="1" label="简单" />
            <el-option :value="2" label="中等" />
            <el-option :value="3" label="困难" />
          </el-select>
        </div>
        <div>
          <p class="cfg-lb">本轮题数</p>
          <el-radio-group v-model="count">
            <el-radio-button :value="5">5 题</el-radio-button>
            <el-radio-button :value="10">10 题</el-radio-button>
            <el-radio-button :value="20">20 题</el-radio-button>
          </el-radio-group>
        </div>
      </div>
      <div class="row" style="margin-top: var(--v2-space-5); gap: var(--v2-space-3); flex-wrap: wrap">
        <el-button type="primary" size="large" :loading="configLoading" @click="start">开始刷题</el-button>
        <span class="tiny muted">题目来自随机抽取，先自行作答再展开 9 维题解对照</span>
      </div>
    </div>

    <!-- ========== 刷题进行中 ========== -->
    <div v-else-if="phase === 'running'" class="drill-wrap">
      <div class="row-between wrap" style="margin-bottom: var(--v2-space-3); gap: var(--v2-space-2)">
        <div class="row wrap" style="gap: var(--v2-space-2)">
          <span class="v2-tag v2-tag-brand">第 {{ idx + 1 }} / {{ queue.length }} 题</span>
          <span v-if="masteredIds.has(current?.id ?? -1)" class="v2-tag v2-tag-success">已掌握</span>
          <span v-if="wrongIds.has(current?.id ?? -1)" class="v2-tag v2-tag-danger">已入错题本</span>
        </div>
        <el-button text size="small" @click="restart">结束本轮</el-button>
      </div>

      <div class="v2-progress drill-progress">
        <i :style="{ width: `${progressPct}%` }" />
      </div>

      <!-- 题面 -->
      <article class="v2-card drill-card">
        <template v-if="detailLoading && !currentDetail">
          <div class="v2-skeleton sk-stem" />
          <div class="v2-skeleton sk-line" />
          <div class="v2-skeleton sk-line short" />
        </template>

        <template v-else-if="detailError && !currentDetail">
          <div class="v2-card-pad error-box">
            <p class="muted">{{ detailError }}</p>
            <el-button size="small" type="primary" plain @click="loadDetail">重试</el-button>
          </div>
        </template>

        <template v-else-if="current && currentDetail">
          <div class="row wrap qmeta" style="margin-bottom: var(--v2-space-3)">
            <span class="v2-tag" :class="`diff-${current.difficulty}`">{{ diffLabel(current.difficulty) }}</span>
            <span class="v2-tag" :class="`freq-${current.frequency}`">{{ current.frequency === 3 ? '高频' : current.frequency === 2 ? '常考' : '拓展' }}</span>
            <span v-for="t in current.tags.slice(0, 3)" :key="t" class="v2-tag">{{ t }}</span>
          </div>

          <h2 class="drill-stem" role="button" tabindex="0" @click="goDetail" @keyup.enter="goDetail">{{ currentDetail.stem }}</h2>

          <!-- 答案折叠 -->
          <div v-if="!revealed" class="reveal-hint">
            <el-button type="primary" @click="revealed = true">展开 9 维题解对照</el-button>
            <p class="tiny muted" style="margin-top: var(--v2-space-2)">先口述或默写你的答案，再展开对照效果最好</p>
          </div>

          <div v-else class="answer-block">
            <section class="dim-sec">
              <p class="dim-tag">② 面试速答</p>
              <MarkdownView :content="currentDetail.quickAnswer" />
            </section>
            <section class="dim-sec">
              <p class="dim-tag">③ 深度解析</p>
              <MarkdownView :content="currentDetail.deepAnalysis" />
            </section>
            <section v-if="currentDetail.caseStudy" class="dim-sec">
              <p class="dim-tag">④ 实战案例</p>
              <MarkdownView :content="currentDetail.caseStudy" />
            </section>
            <section v-if="currentDetail.codeExample" class="dim-sec">
              <p class="dim-tag">⑤ 代码示例</p>
              <MarkdownView :content="currentDetail.codeExample" />
            </section>
            <section v-if="currentDetail.pitfalls" class="dim-sec">
              <p class="dim-tag">⑥ 常见误区</p>
              <MarkdownView :content="currentDetail.pitfalls" />
            </section>
            <section v-if="currentDetail.followUps.length" class="dim-sec">
              <p class="dim-tag">⑦ 面试官追问</p>
              <ol class="follow-list">
                <li v-for="(fu, i) in currentDetail.followUps" :key="i" class="follow-item">
                  <p class="follow-q">{{ i + 1 }}. {{ fu.question }}</p>
                  <p class="tiny muted">提示：{{ fu.hint }}</p>
                </li>
              </ol>
            </section>
            <section v-if="currentDetail.versionDiff" class="dim-sec">
              <p class="dim-tag">⑧ 版本差异</p>
              <MarkdownView :content="currentDetail.versionDiff" />
            </section>
            <section v-if="currentDetail.related.length" class="dim-sec">
              <p class="dim-tag">⑨ 关联知识</p>
              <div class="row wrap" style="gap: var(--v2-space-2)">
                <span v-for="rel in currentDetail.related" :key="rel.id" class="v2-tag v2-tag-brand">{{ rel.name }}</span>
              </div>
            </section>
          </div>

          <!-- 本题动作 -->
          <div class="row wrap drill-acts" style="gap: var(--v2-space-3)">
            <el-button :type="masteredIds.has(current.id) ? 'success' : 'default'" plain @click="markMastered">✓ 标记已掌握</el-button>
            <el-button type="warning" plain @click="addToWrong">✗ 加入错题本</el-button>
            <el-button text @click="goDetail">看完整 9 维详情 →</el-button>
          </div>
        </template>
      </article>

      <div class="row-between" style="margin-top: var(--v2-space-4)">
        <el-button :disabled="idx === 0" @click="prev">← 上一题</el-button>
        <el-button type="primary" @click="next">{{ idx === queue.length - 1 ? '完成本轮 →' : '下一题 →' }}</el-button>
      </div>
    </div>

    <!-- ========== 整轮小结 ========== -->
    <div v-else class="v2-card v2-card-pad done-card">
      <h2 class="done-title">本轮刷题完成 🎉</h2>
      <div class="done-stats">
        <div class="done-stat">
          <b>{{ queue.length }}</b>
          <span class="tiny muted">刷过</span>
        </div>
        <div class="done-stat">
          <b class="c-success">{{ masteredIds.size }}</b>
          <span class="tiny muted">标记掌握</span>
        </div>
        <div class="done-stat">
          <b class="c-warning">{{ wrongIds.size }}</b>
          <span class="tiny muted">加入错题本</span>
        </div>
      </div>
      <p class="muted small" style="margin: var(--v2-space-3) 0 var(--v2-space-5)">
        掌握的题已同步学习状态；错题可稍后到错题本集中攻克（复习后移出并标为已掌握）。
      </p>
      <div class="row wrap" style="gap: var(--v2-space-3)">
        <el-button type="primary" @click="restart">再来一轮</el-button>
        <el-button v-if="wrongIds.size" @click="router.push('/wrong')">去错题本</el-button>
        <el-button text @click="router.push('/review')">看看今日复习 →</el-button>
      </div>
    </div>
  </div>
</template>

<style scoped>
.config-card {
  max-width: 860px;
}
.cfg-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: var(--v2-space-4);
}
@media (max-width: 1023px) {
  .cfg-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
@media (max-width: 599px) {
  .cfg-grid {
    grid-template-columns: minmax(0, 1fr);
  }
}
.cfg-lb {
  font-size: var(--v2-fs-2);
  color: var(--v2-text-3);
  margin-bottom: var(--v2-space-2);
}

.drill-wrap {
  max-width: 900px;
  margin: 0 auto;
}
.drill-progress {
  height: 8px;
  margin-bottom: var(--v2-space-4);
}

.drill-card {
  padding: var(--v2-space-6);
  min-height: 280px;
}
.drill-stem {
  font-size: var(--v2-fs-5);
  font-weight: 700;
  color: var(--v2-text-1);
  line-height: var(--v2-lh-base);
  white-space: pre-wrap;
  cursor: pointer;
}
.drill-stem:hover {
  color: var(--v2-brand);
}

.reveal-hint {
  margin-top: var(--v2-space-6);
  display: flex;
  flex-direction: column;
  align-items: center;
  text-align: center;
}

.answer-block {
  margin-top: var(--v2-space-5);
  border-top: 1px solid var(--v2-border-2);
}
.dim-sec {
  padding: var(--v2-space-4) 0;
  border-bottom: 1px dashed var(--v2-border-2);
}
.dim-sec:last-child {
  border-bottom: 0;
}
.dim-tag {
  display: inline-block;
  font-size: var(--v2-fs-1);
  color: var(--v2-brand);
  background: var(--v2-brand-weak);
  border-radius: var(--v2-radius-full);
  padding: 2px 10px;
  margin-bottom: var(--v2-space-3);
}

.follow-list {
  list-style: none;
  display: flex;
  flex-direction: column;
  gap: var(--v2-space-3);
}
.follow-item {
  padding: var(--v2-space-3) var(--v2-space-4);
  background: var(--v2-bg-sunken);
  border: 1px solid var(--v2-border-2);
  border-radius: var(--v2-radius-sm);
}
.follow-q {
  color: var(--v2-text-1);
  font-weight: 600;
  font-size: var(--v2-fs-3);
}

.drill-acts {
  margin-top: var(--v2-space-5);
  border-top: 1px solid var(--v2-border-2);
  padding-top: var(--v2-space-4);
}

.sk-stem {
  height: 26px;
  width: 80%;
  margin-bottom: var(--v2-space-4);
}
.sk-line {
  height: 12px;
  width: 100%;
}
.sk-line.short {
  width: 45%;
}
.drill-card .v2-skeleton + .v2-skeleton {
  margin-top: var(--v2-space-3);
}
.error-box {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--v2-space-4);
}

.done-card {
  max-width: 640px;
  margin: var(--v2-space-6) auto;
  text-align: center;
}
.done-title {
  font-size: var(--v2-fs-6);
  font-weight: 700;
  color: var(--v2-text-1);
}
.done-stats {
  display: flex;
  justify-content: center;
  gap: var(--v2-space-7);
  margin: var(--v2-space-5) 0;
}
.done-stat {
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.done-stat b {
  font-size: var(--v2-fs-7);
  font-weight: 700;
  font-variant-numeric: tabular-nums;
  color: var(--v2-text-1);
}
.c-success {
  color: var(--v2-success);
}
.c-warning {
  color: var(--v2-warning);
}

.qmeta {
  font-size: var(--v2-fs-2);
  color: var(--v2-text-3);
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
</style>
