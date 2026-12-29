<script setup lang="ts">
/**
 * U11 错题本（L8 分页列表 / L10 移出）
 * - 移出可选「同时标为已掌握」：removeWrong(qid, markLearned=true) 事务内同步学习状态（修复 1.0 D3）
 * - 按解决状态筛选：全部 / 未解决 / 已解决
 */
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { listWrong, removeWrong } from '@/api/learning'
import type { WrongVO } from '@/api/types'
import EmptyState from '@/components/EmptyState.vue'
import PageHeader from '@/components/PageHeader.vue'

const router = useRouter()

const loading = ref(false)
const error = ref('')
const items = ref<WrongVO[]>([])
const total = ref(0)
const page = ref(1)
const size = ref(20)
/** '' 全部 / 0 未解决 / 1 已解决 */
const resolved = ref<0 | 1 | ''>('')

async function load(): Promise<void> {
  loading.value = true
  error.value = ''
  try {
    const res = await listWrong({
      page: page.value,
      size: size.value,
      resolved: resolved.value === '' ? undefined : resolved.value,
    })
    items.value = res.list
    total.value = res.total
  } catch {
    error.value = '错题本加载失败，请稍后重试'
  } finally {
    loading.value = false
  }
}

function setResolved(v: 0 | 1 | ''): void {
  resolved.value = v
  page.value = 1
  void load()
}

function onSizeChange(): void {
  page.value = 1
  void load()
}

/** L10 移出错题本：markLearned=true 时事务内同步掌握状态 */
async function moveOut(item: WrongVO, markLearned: boolean): Promise<void> {
  const tip = markLearned
    ? `移出「${item.title}」并标记为已掌握？（推荐：复习过后再移出）`
    : `仅把「${item.title}」移出错题本？（学习状态保持不变）`
  try {
    await ElMessageBox.confirm(tip, markLearned ? '移出并标为已掌握' : '仅移出', {
      type: markLearned ? 'success' : 'warning',
      confirmButtonText: markLearned ? '移出并标为已掌握' : '仅移出',
      cancelButtonText: '再想想',
    })
  } catch {
    return
  }
  try {
    await removeWrong(item.questionId, markLearned)
    ElMessage.success(markLearned ? '已移出并标记为已掌握' : '已移出错题本')
    if (items.value.length === 1 && page.value > 1) page.value -= 1
    void load()
  } catch {
    /* 错误提示由 http 全局处理 */
  }
}

function goQuestion(id: number): void {
  void router.push({ name: 'question-detail', params: { id } })
}

function fmtTime(iso: string): string {
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return iso
  const p = (n: number): string => String(n).padStart(2, '0')
  return `${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`
}

const diffLabel = (d: number): string => (d === 1 ? '简单' : d === 2 ? '中等' : '困难')

onMounted(load)
</script>

<template>
  <div class="wrong-page">
    <PageHeader
      title="错题本"
      subtitle="错题按错误次数排序攻坚；移出时可选同步标记已掌握（事务内一致）"
    >
      <template #actions>
        <el-radio-group :model-value="resolved" size="small" @change="(v: 0 | 1 | '') => setResolved(v)">
          <el-radio-button :value="''">全部</el-radio-button>
          <el-radio-button :value="0">未解决</el-radio-button>
          <el-radio-button :value="1">已解决</el-radio-button>
        </el-radio-group>
      </template>
    </PageHeader>

    <div v-if="error" class="v2-card v2-card-pad error-box">
      <p class="muted">{{ error }}</p>
      <el-button size="small" type="primary" plain @click="load">重试</el-button>
    </div>

    <div v-else-if="loading" class="v2-card list-card">
      <div v-for="i in Math.min(size, 6)" :key="i" class="sk-row">
        <div class="v2-skeleton sk-line" />
      </div>
    </div>

    <div v-else class="v2-card list-card">
      <EmptyState
        v-if="!items.length"
        :description="resolved === 0 ? '没有未解决的错题，太强了！保持手感继续刷题' : '错题本是空的——做错或标记「不会」的题会自动进入这里'"
        glyph="✅"
      >
        <template #action>
          <el-button type="primary" @click="router.push('/drill')">去随机刷题</el-button>
        </template>
      </EmptyState>

      <ul v-else class="wrong-list">
        <li v-for="item in items" :key="item.questionId" class="wrong-row">
          <div class="wrong-main flex1" role="button" tabindex="0" @click="goQuestion(item.questionId)" @keyup.enter="goQuestion(item.questionId)">
            <div class="row wrap" style="gap: var(--v2-space-2)">
              <span class="wrong-title truncate">{{ item.title }}</span>
              <span class="v2-tag" :class="item.resolved === 1 ? 'v2-tag-success' : 'v2-tag-danger'">
                {{ item.resolved === 1 ? '已解决' : '未解决' }}
              </span>
            </div>
            <div class="row wrap small muted" style="gap: var(--v2-space-3); margin-top: 4px">
              <span class="v2-tag" :class="`diff-${item.difficulty}`">{{ diffLabel(item.difficulty) }}</span>
              <span>错误 {{ item.wrongCount }} 次</span>
              <span>最近做错 {{ fmtTime(item.wrongAt) }}</span>
            </div>
          </div>
          <div class="wrong-acts">
            <el-dropdown trigger="click" @command="(cmd: string) => moveOut(item, cmd === 'learned')">
              <el-button size="small" type="primary" plain>移出错题本 ▾</el-button>
              <template #dropdown>
                <el-dropdown-menu>
                  <el-dropdown-item command="learned">移出并标为已掌握（推荐）</el-dropdown-item>
                  <el-dropdown-item command="only" divided>仅移出（保持学习状态）</el-dropdown-item>
                </el-dropdown-menu>
              </template>
            </el-dropdown>
          </div>
        </li>
      </ul>

      <div v-if="total > size" class="pager">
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
</template>

<style scoped>
.error-box {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--v2-space-4);
}

.list-card {
  overflow: hidden;
}
.wrong-list {
  list-style: none;
  padding: var(--v2-space-2) var(--v2-space-4);
}
.wrong-row {
  display: flex;
  align-items: center;
  gap: var(--v2-space-4);
  padding: 12px var(--v2-space-3);
  border-bottom: 1px dashed var(--v2-border-2);
}
.wrong-row:last-child {
  border-bottom: 0;
}
.wrong-main {
  cursor: pointer;
  min-width: 0;
}
.wrong-main:hover .wrong-title {
  color: var(--v2-brand);
}
.wrong-title {
  color: var(--v2-text-1);
  font-weight: 600;
  max-width: 100%;
}
.wrong-acts {
  flex-shrink: 0;
}

.sk-row {
  padding: 14px var(--v2-space-4);
}
.sk-row + .sk-row {
  border-top: 1px solid var(--v2-border-2);
}
.sk-line {
  height: 14px;
  width: 70%;
}

.pager {
  display: flex;
  justify-content: center;
  padding: var(--v2-space-4);
  border-top: 1px solid var(--v2-border-2);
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

@media (max-width: 767px) {
  .wrong-row {
    flex-direction: column;
    align-items: stretch;
  }
  .wrong-acts {
    display: flex;
    justify-content: flex-end;
  }
}
</style>
