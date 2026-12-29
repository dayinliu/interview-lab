<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Clock, Document, RefreshRight, VideoPlay } from '@element-plus/icons-vue'
import PageHeader from '@/components/PageHeader.vue'
import EmptyState from '@/components/EmptyState.vue'
import { listAttempts, listPapers, startAttempt, abandonAttempt } from '@/api/exam'
import { usePositionStore } from '@/stores/position'
import { ApiError } from '@/utils/http'
import type { AttemptBriefVO, AttemptStatus, PaperVO } from '@/api/types'

const router = useRouter()
const positionStore = usePositionStore()

const papersLoading = ref(true)
const papersError = ref('')
const papers = ref<PaperVO[]>([])
const paperPage = ref(1)
const paperSize = ref(12)
const paperTotal = ref(0)
const positionFilter = ref('')

const historyLoading = ref(false)
const historyError = ref('')
const history = ref<AttemptBriefVO[]>([])
const historyPage = ref(1)
const historySize = ref(10)
const historyTotal = ref(0)
const statusFilter = ref('')

const ongoing = ref<AttemptBriefVO[]>([])
const startingId = ref<number | null>(null)
const abandoningId = ref<number | null>(null)

const STATUS_META: Record<AttemptStatus, { label: string; cls: string }> = {
  ONGOING: { label: '进行中', cls: 'v2-tag-warning' },
  SUBMITTED: { label: '已交卷', cls: 'v2-tag-success' },
  ABANDONED: { label: '已弃考', cls: '' },
}

function statusMeta(s: AttemptStatus): { label: string; cls: string } {
  return STATUS_META[s] ?? { label: s, cls: '' }
}

function formatTime(t?: string): string {
  return t ? t.replace('T', ' ').slice(0, 16) : '—'
}

function usedMinutes(row: AttemptBriefVO): string {
  if (!row.submitAt || !row.startAt) return '—'
  const start = new Date(row.startAt.replace(' ', 'T')).getTime()
  const end = new Date(row.submitAt.replace(' ', 'T')).getTime()
  if (!Number.isFinite(start) || !Number.isFinite(end) || end < start) return '—'
  const mins = Math.max(1, Math.round((end - start) / 60000))
  return `${mins} 分钟`
}

async function loadPapers(): Promise<void> {
  papersLoading.value = true
  papersError.value = ''
  try {
    const res = await listPapers({
      page: paperPage.value,
      size: paperSize.value,
      position: positionFilter.value || undefined,
    })
    papers.value = res.list
    paperTotal.value = res.total
  } catch (err) {
    papersError.value = err instanceof ApiError ? `${err.message}（${String(err.code)}）` : '试卷列表加载失败'
  } finally {
    papersLoading.value = false
  }
}

async function loadHistory(): Promise<void> {
  historyLoading.value = true
  historyError.value = ''
  try {
    const res = await listAttempts({
      page: historyPage.value,
      size: historySize.value,
      status: statusFilter.value || undefined,
    })
    history.value = res.list
    historyTotal.value = res.total
  } catch (err) {
    historyError.value = err instanceof ApiError ? `${err.message}（${String(err.code)}）` : '历史记录加载失败'
  } finally {
    historyLoading.value = false
  }
}

async function loadOngoing(): Promise<void> {
  try {
    const res = await listAttempts({ page: 1, size: 10, status: 'ONGOING' })
    ongoing.value = res.list
  } catch {
    ongoing.value = []
  }
}

async function refreshAll(): Promise<void> {
  await Promise.all([loadPapers(), loadHistory(), loadOngoing()])
}

function onPositionChange(): void {
  paperPage.value = 1
  void loadPapers()
}

function onStatusChange(): void {
  historyPage.value = 1
  void loadHistory()
}

async function resumeOngoing(item: AttemptBriefVO): Promise<void> {
  await router.push({ name: 'exam-run', params: { attemptId: item.id } })
}

async function startPaper(paper: PaperVO): Promise<void> {
  if (startingId.value !== null) return
  startingId.value = paper.id
  try {
    const res = await startAttempt(paper.id)
    await router.push({ name: 'exam-run', params: { attemptId: res.attemptId } })
  } catch (err) {
    if (err instanceof ApiError && (String(err.code) === 'E4102' || err.status === 409)) {
      await loadOngoing()
      const existing = ongoing.value[0]
      if (existing) {
        try {
          await ElMessageBox.confirm(
            `你已有一场进行中的考试《${existing.paperName}》（未交卷不能重复开考）。是否继续上次考试？`,
            '已有进行中的考试（E4102）',
            { confirmButtonText: '继续上次考试', cancelButtonText: '先不开新卷', type: 'warning' },
          )
          await router.push({ name: 'exam-run', params: { attemptId: existing.id } })
        } catch {
          /* 用户取消 */
        }
      } else {
        ElMessage.warning('当前已有进行中的考试，请稍后在「进行中」列表中进入')
      }
    } else {
      ElMessage.error(err instanceof ApiError ? `开考失败：${err.message}（${String(err.code)}）` : '开考失败，请稍后重试')
    }
  } finally {
    startingId.value = null
  }
}

async function abandonRow(row: AttemptBriefVO): Promise<void> {
  if (abandoningId.value !== null) return
  try {
    await ElMessageBox.confirm(`确定放弃《${row.paperName}》的本次考试吗？弃考后不可恢复作答与补评。`, '确认弃考', {
      confirmButtonText: '确认弃考',
      cancelButtonText: '继续考试',
      type: 'warning',
    })
  } catch {
    return
  }
  abandoningId.value = row.id
  try {
    await abandonAttempt(row.id)
    ElMessage.success('已弃考')
    await refreshAll()
  } catch (err) {
    if (err instanceof ApiError && String(err.code) === 'E4101') {
      ElMessage.info('该场考试已交卷，状态已同步')
      await refreshAll()
    }
  } finally {
    abandoningId.value = null
  }
}

function openRow(row: AttemptBriefVO): void {
  if (row.status === 'ONGOING') void router.push({ name: 'exam-run', params: { attemptId: row.id } })
  else void router.push({ name: 'exam-report', params: { attemptId: row.id } })
}

onMounted(() => {
  void positionStore.fetchPositions()
  void refreshAll()
})
</script>

<template>
  <div class="exam-list-page">
    <PageHeader
      title="模拟考试"
      subtitle="快照组卷 · 作答自动暂存 · 问答题自评制：不会 0 分 / 模糊 60% / 掌握 100%"
    >
      <template #actions>
        <el-button :icon="RefreshRight" @click="refreshAll">刷新</el-button>
      </template>
    </PageHeader>

    <!-- 进行中的考试提醒 -->
    <section v-if="ongoing.length" class="v2-card ongoing-banner">
      <div class="ongoing-list">
        <div v-for="item in ongoing" :key="item.id" class="ongoing-item">
          <div class="row wrap">
            <span class="v2-tag v2-tag-warning">进行中</span>
            <strong>{{ item.paperName }}</strong>
            <span class="small muted">开考于 {{ formatTime(item.startAt) }} · {{ item.questionCount }} 题</span>
          </div>
          <div class="row">
            <el-button size="small" type="primary" :icon="VideoPlay" @click="resumeOngoing(item)">继续作答</el-button>
            <el-button size="small" type="danger" plain :loading="abandoningId === item.id" @click="abandonRow(item)">弃考</el-button>
          </div>
        </div>
      </div>
    </section>

    <!-- 试卷列表 -->
    <section class="papers-section">
      <div class="section-bar">
        <div class="row">
          <h2>试卷中心</h2>
          <span class="v2-tag v2-tag-brand">共 {{ paperTotal }} 套</span>
        </div>
        <div class="filter-row">
          <span class="small muted">岗位筛选</span>
          <el-select v-model="positionFilter" clearable placeholder="全部岗位" style="width: 180px" @change="onPositionChange">
            <el-option v-for="p in positionStore.positions" :key="p.code" :value="p.code" :label="p.name" />
          </el-select>
        </div>
      </div>

      <div v-if="papersLoading" class="paper-grid">
        <div v-for="n in 6" :key="n" class="v2-card v2-card-pad"><div class="v2-skeleton sk-paper" /></div>
      </div>
      <div v-else-if="papersError" class="v2-card">
        <EmptyState glyph="!" :description="papersError">
          <template #action>
            <el-button type="primary" @click="loadPapers">重新加载</el-button>
          </template>
        </EmptyState>
      </div>
      <div v-else-if="!papers.length" class="v2-card">
        <EmptyState description="当前筛选条件下暂无已发布试卷，换个岗位看看">
          <template #action>
            <el-button v-if="positionFilter" @click="positionFilter = ''; onPositionChange()">查看全部试卷</el-button>
          </template>
        </EmptyState>
      </div>
      <div v-else class="paper-grid">
        <article v-for="p in papers" :key="p.id" class="v2-card paper-card">
          <div class="paper-top">
            <span class="paper-icon"><el-icon :size="20"><Document /></el-icon></span>
            <div class="paper-tags">
              <span class="v2-tag v2-tag-brand">{{ p.mode === 'CUSTOM' ? '自定义组卷' : '随机抽题' }}</span>
              <span class="v2-tag">{{ p.positionCode }}</span>
            </div>
          </div>
          <h3 class="paper-name">{{ p.name }}</h3>
          <div class="paper-meta">
            <span><el-icon><Document /></el-icon> {{ p.totalCount }} 题</span>
            <span><el-icon><Clock /></el-icon> {{ p.durationMin }} 分钟</span>
          </div>
          <div class="paper-foot">
            <span class="tiny muted">交卷后可对照 9 维题解补评</span>
            <el-button type="primary" :loading="startingId === p.id" :disabled="startingId !== null && startingId !== p.id" @click="startPaper(p)">
              开始考试
            </el-button>
          </div>
        </article>
      </div>

      <div v-if="paperTotal > paperSize" class="pager-row">
        <el-pagination
          v-model:current-page="paperPage"
          :page-size="paperSize"
          :total="paperTotal"
          layout="prev, pager, next, total"
          background
          @current-change="loadPapers"
        />
      </div>
    </section>

    <!-- 历史成绩 -->
    <section class="v2-card history-card">
      <div class="v2-card-hd wrap">
        <div>
          <h3>考试记录</h3>
          <span class="sub">共 {{ historyTotal }} 次考试记录</span>
        </div>
        <el-radio-group v-model="statusFilter" size="small" @change="onStatusChange">
          <el-radio-button value="">全部</el-radio-button>
          <el-radio-button value="ONGOING">进行中</el-radio-button>
          <el-radio-button value="SUBMITTED">已交卷</el-radio-button>
          <el-radio-button value="ABANDONED">已弃考</el-radio-button>
        </el-radio-group>
      </div>

      <div v-if="historyLoading" class="v2-card-pad"><div class="v2-skeleton sk-table" /></div>
      <EmptyState v-else-if="historyError" glyph="!" :description="historyError">
        <template #action>
          <el-button size="small" @click="loadHistory">重试</el-button>
        </template>
      </EmptyState>
      <EmptyState v-else-if="!history.length" description="暂无考试记录，选择一套试卷开始第一次模拟吧" />
      <div v-else class="v2-table-scroll">
        <table class="v2-table">
          <thead>
            <tr>
              <th>试卷名称</th>
              <th>状态</th>
              <th>得分</th>
              <th>题数</th>
              <th>用时</th>
              <th>开考时间</th>
              <th style="text-align: right">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="row in history" :key="row.id">
              <td><strong class="paper-link" @click="openRow(row)">{{ row.paperName }}</strong></td>
              <td><span class="v2-tag" :class="statusMeta(row.status).cls">{{ statusMeta(row.status).label }}</span></td>
              <td>
                <b v-if="row.score !== undefined && row.score !== null" class="score-cell">{{ Number(row.score).toFixed(1) }}</b>
                <span v-else class="muted">—</span>
              </td>
              <td>{{ row.questionCount }}</td>
              <td>{{ usedMinutes(row) }}</td>
              <td class="muted small">{{ formatTime(row.startAt) }}</td>
              <td style="text-align: right">
                <el-button v-if="row.status === 'ONGOING'" link type="primary" @click="resumeOngoing(row)">继续考试</el-button>
                <el-button v-else link type="primary" @click="openRow(row)">查看报告</el-button>
              </td>
            </tr>
          </tbody>
        </table>
      </div>

      <div v-if="historyTotal > historySize" class="pager-wrap">
        <el-pagination
          v-model:current-page="historyPage"
          :page-size="historySize"
          :total="historyTotal"
          layout="prev, pager, next, total"
          background
          @current-change="loadHistory"
        />
      </div>
    </section>
  </div>
</template>

<style scoped>
.ongoing-banner {
  border-color: var(--v2-warning);
  background: var(--v2-warning-weak);
  padding: var(--v2-space-3) var(--v2-space-5);
  margin-bottom: var(--v2-space-5);
}
.ongoing-list { display: flex; flex-direction: column; gap: var(--v2-space-3); }
.ongoing-item { display: flex; align-items: center; justify-content: space-between; gap: var(--v2-space-3); flex-wrap: wrap; }

.papers-section { margin-bottom: var(--v2-space-6); }
.section-bar { display: flex; align-items: center; justify-content: space-between; gap: var(--v2-space-4); flex-wrap: wrap; margin-bottom: var(--v2-space-4); }
.section-bar h2 { font-size: var(--v2-fs-5); }
.filter-row { display: flex; align-items: center; gap: var(--v2-space-2); }

.paper-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(330px, 1fr));
  gap: var(--v2-space-5);
}
@media (min-width: 1920px) {
  .paper-grid { grid-template-columns: repeat(4, minmax(0, 1fr)); }
}
.sk-paper { height: 160px; }
.paper-card {
  padding: var(--v2-space-5);
  display: flex;
  flex-direction: column;
  gap: var(--v2-space-3);
  transition: all 0.15s ease;
}
.paper-card:hover { border-color: var(--v2-brand); box-shadow: var(--v2-shadow-md); }
.paper-top { display: flex; align-items: center; justify-content: space-between; }
.paper-icon {
  width: 40px;
  height: 40px;
  border-radius: var(--v2-radius-md);
  background: var(--v2-brand-weak);
  color: var(--v2-brand);
  display: grid;
  place-items: center;
}
.paper-tags { display: flex; gap: var(--v2-space-2); }
.paper-name { font-size: var(--v2-fs-5); font-weight: 600; margin: 0; line-height: var(--v2-lh-tight); }
.paper-meta { display: flex; gap: var(--v2-space-5); color: var(--v2-text-3); font-size: var(--v2-fs-2); }
.paper-meta span { display: inline-flex; align-items: center; gap: 4px; }
.paper-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--v2-space-3);
  margin-top: auto;
  padding-top: var(--v2-space-3);
  border-top: 1px solid var(--v2-border-2);
}
.pager-row { display: flex; justify-content: center; margin-top: var(--v2-space-5); }

.history-card .v2-card-hd.wrap { flex-wrap: wrap; }
.sk-table { height: 200px; }
.paper-link { cursor: pointer; font-weight: 600; color: var(--v2-text-1); }
.paper-link:hover { color: var(--v2-brand); }
.score-cell { font-variant-numeric: tabular-nums; color: var(--v2-brand); font-size: var(--v2-fs-4); }
.pager-wrap { display: flex; justify-content: flex-end; padding: var(--v2-space-4) var(--v2-space-5); }

@media (max-width: 767px) {
  .paper-grid { grid-template-columns: minmax(0, 1fr); }
}
</style>
