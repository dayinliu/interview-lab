<script setup lang="ts">
/**
 * U12 我的笔记（L11 分页列表 / L12 upsert 保存 / L13 幂等删除）
 * - 列表：Markdown 摘要预览 + 快捷编辑（Dialog：编辑 ⇄ 预览切换）
 * - 保存前拉取全文（L11 单题接口，避免摘要被误存全文）
 */
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { deleteNote, listNotes, myNote, saveNote } from '@/api/learning'
import type { NoteVO } from '@/api/types'
import EmptyState from '@/components/EmptyState.vue'
import MarkdownView from '@/components/MarkdownView.vue'
import PageHeader from '@/components/PageHeader.vue'

const router = useRouter()

const loading = ref(false)
const error = ref('')
const items = ref<NoteVO[]>([])
const total = ref(0)
const page = ref(1)
const size = ref(20)

/* ---------- 编辑器状态 ---------- */
const editorOpen = ref(false)
const editorMode = ref<'edit' | 'preview'>('edit')
const editorSaving = ref(false)
const editorTarget = ref<{ questionId: number; title: string } | null>(null)
const editorContent = ref('')
const MAX_NOTE_LEN = 5000

async function load(): Promise<void> {
  loading.value = true
  error.value = ''
  try {
    const res = await listNotes({ page: page.value, size: size.value })
    items.value = res.list
    total.value = res.total
  } catch {
    error.value = '笔记加载失败，请稍后重试'
  } finally {
    loading.value = false
  }
}

function onSizeChange(): void {
  page.value = 1
  void load()
}

/** 打开编辑器：先取全文（列表摘要可能截断） */
async function openEditor(row: NoteVO): Promise<void> {
  editorTarget.value = { questionId: row.questionId, title: row.title }
  editorContent.value = row.content ?? row.excerpt ?? ''
  editorMode.value = 'edit'
  editorOpen.value = true
  try {
    const detail = await myNote(row.questionId)
    editorContent.value = detail.content
  } catch {
    /* 无笔记（404 L3101）：保留摘要作起点 */
  }
}

async function saveEditor(): Promise<void> {
  if (!editorTarget.value) return
  if (!editorContent.value.trim()) {
    ElMessage.warning('笔记内容不能为空；要删除请用删除按钮')
    return
  }
  if (editorContent.value.length > MAX_NOTE_LEN) {
    ElMessage.warning(`笔记最长 ${MAX_NOTE_LEN} 字，当前 ${editorContent.value.length} 字`)
    return
  }
  editorSaving.value = true
  try {
    await saveNote(editorTarget.value.questionId, editorContent.value)
    ElMessage.success('笔记已保存')
    editorOpen.value = false
    void load()
  } catch {
    /* 错误提示由 http 全局处理 */
  } finally {
    editorSaving.value = false
  }
}

async function removeNote(row: NoteVO): Promise<void> {
  try {
    await ElMessageBox.confirm(`删除「${row.title}」的笔记？删除后不可恢复。`, '删除笔记', {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '保留',
    })
  } catch {
    return
  }
  try {
    await deleteNote(row.questionId)
    ElMessage.success('笔记已删除')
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
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`
}

onMounted(load)
</script>

<template>
  <div class="notes-page">
    <PageHeader title="我的笔记" :subtitle="`学习时写下的思考与补充 · 共 ${total} 篇 · 支持 Markdown`">
      <template #actions>
        <el-button @click="router.push('/bank')">去题库记录第一篇</el-button>
      </template>
    </PageHeader>

    <div v-if="error" class="v2-card v2-card-pad error-box">
      <p class="muted">{{ error }}</p>
      <el-button size="small" type="primary" plain @click="load">重试</el-button>
    </div>

    <!-- 加载骨架 -->
    <div v-else-if="loading" class="grid note-grid">
      <div v-for="i in Math.min(size, 6)" :key="i" class="v2-card note-card">
        <div class="v2-skeleton sk-title" />
        <div class="v2-skeleton sk-line" />
        <div class="v2-skeleton sk-line short" />
      </div>
    </div>

    <div v-else class="grid note-grid">
      <EmptyState
        v-if="!items.length"
        description="还没有笔记——题目详情页右侧即可边学边记"
        glyph="✍️"
        class="span-all"
      >
        <template #action>
          <el-button type="primary" @click="router.push('/bank')">进入题库中心</el-button>
        </template>
      </EmptyState>

      <article v-for="row in items" :key="row.questionId" class="v2-card note-card">
        <div class="row-between note-head">
          <button type="button" class="note-title-btn" @click="goQuestion(row.questionId)">{{ row.title }}</button>
          <span class="tiny muted">{{ fmtTime(row.updatedAt) }}</span>
        </div>
        <div class="note-excerpt clamp-2">
          <MarkdownView :content="row.content || row.excerpt || ''" empty-text="（空笔记，点编辑补充内容）" />
        </div>
        <div class="note-acts">
          <el-button size="small" type="primary" plain @click="openEditor(row)">快捷编辑</el-button>
          <el-button size="small" text @click="goQuestion(row.questionId)">看题目 →</el-button>
          <el-button size="small" text type="danger" class="flex-right" @click="removeNote(row)">删除</el-button>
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

    <!-- 快捷编辑对话框 -->
    <el-dialog
      v-model="editorOpen"
      :title="editorTarget ? `编辑笔记 · ${editorTarget.title}` : '编辑笔记'"
      width="720px"
      :close-on-click-modal="false"
      class="note-editor-dialog"
    >
      <el-tabs v-model="editorMode">
        <el-tab-pane label="编辑" name="edit">
          <el-input
            v-model="editorContent"
            type="textarea"
            :rows="12"
            maxlength="5000"
            show-word-limit
            placeholder="支持 Markdown：**重点**、`代码`、> 引用、``` 代码块```"
          />
        </el-tab-pane>
        <el-tab-pane label="预览" name="preview">
          <div class="note-preview-box">
            <MarkdownView :content="editorContent" empty-text="暂无内容" />
          </div>
        </el-tab-pane>
      </el-tabs>
      <template #footer>
        <el-button @click="editorOpen = false">取消</el-button>
        <el-button type="primary" :loading="editorSaving" @click="saveEditor">保存笔记</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.error-box {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--v2-space-4);
}

.note-grid {
  grid-template-columns: repeat(auto-fill, minmax(380px, 1fr));
  gap: var(--v2-space-4);
}
@media (max-width: 1023px) {
  .note-grid {
    grid-template-columns: minmax(0, 1fr);
  }
}
.span-all {
  grid-column: 1 / -1;
}

.note-card {
  padding: var(--v2-space-5);
  display: flex;
  flex-direction: column;
  gap: var(--v2-space-3);
  min-height: 150px;
}
.note-head {
  align-items: flex-start;
  gap: var(--v2-space-3);
}
.note-title-btn {
  border: 0;
  background: transparent;
  padding: 0;
  cursor: pointer;
  font-size: var(--v2-fs-4);
  font-weight: 700;
  color: var(--v2-text-1);
  text-align: left;
  font-family: inherit;
  line-height: var(--v2-lh-tight);
}
.note-title-btn:hover {
  color: var(--v2-brand);
}
.note-excerpt {
  color: var(--v2-text-2);
  font-size: var(--v2-fs-2);
  flex: 1;
  min-height: 44px;
}
.note-excerpt :deep(.md-view) {
  font-size: var(--v2-fs-2);
}
.note-acts {
  display: flex;
  align-items: center;
  gap: var(--v2-space-2);
  border-top: 1px dashed var(--v2-border-2);
  padding-top: var(--v2-space-3);
}
.flex-right {
  margin-left: auto;
}

.note-preview-box {
  border: 1px solid var(--v2-border-2);
  border-radius: var(--v2-radius-sm);
  background: var(--v2-bg-sunken);
  padding: var(--v2-space-4);
  min-height: 220px;
  max-height: 420px;
  overflow-y: auto;
}

.sk-title {
  height: 20px;
  width: 60%;
}
.sk-line {
  height: 12px;
  width: 100%;
}
.sk-line.short {
  width: 40%;
}
.note-card .v2-skeleton + .v2-skeleton {
  margin-top: var(--v2-space-3);
}

.pager {
  display: flex;
  justify-content: center;
  padding: var(--v2-space-5) 0 var(--v2-space-2);
}
</style>
