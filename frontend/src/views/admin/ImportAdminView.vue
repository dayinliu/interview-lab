<script setup lang="ts">
/**
 * A4 批量导入（B18~B20）
 * - JSON 文件拖拽 / 多选（el-upload，FormData multipart，≤100 题/文件由服务端校验）
 * - dry-run 预检 / 正式增量导入两种模式（biz_key 三态幂等 upsert）
 * - 导入结果汇总 + 行级错误明细抽屉（line=0 文件级错误 与 行级错误 分组清晰展示）
 * - 导入批次历史表（B19）+ 批次详情抽屉（B20）
 */
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import type { UploadFile, UploadUserFile } from 'element-plus'
import { Delete, Document, Download, Upload, UploadFilled } from '@element-plus/icons-vue'
import PageHeader from '@/components/PageHeader.vue'
import EmptyState from '@/components/EmptyState.vue'
import { adminImport, adminImportBatchDetail, adminListImportBatches } from '@/api/bank'
import type { ImportBatchDetailVO, ImportBatchVO, ImportResult } from '@/api/types'

const dryRun = ref(true)
const uploading = ref(false)
const fileList = ref<UploadUserFile[]>([])

/** 结果绑定执行上下文（I01/I02）：提交时冻结模式与文件快照，结果永不随当前控件状态改标 */
const resultCtx = ref<{ data: ImportResult; mode: boolean; fileNames: string[] } | null>(null)
const result = computed<ImportResult | null>(() => resultCtx.value?.data ?? null)

/* ---------------- M01：最小可用样例与字段说明 ---------------- */

/**
 * 最小合法样例（07 §2 Schema 全约束：quickAnswer 30~200 字、deepAnalysis ≥300 字、
 * followUps ≥1、岗位必填 codeExample、围栏带语言标注、正文无 URL/敏感信息/版本断言词），
 * 可直接通过预检；dry-run 不落库，正式导入按 biz_key 幂等 upsert。
 */
const IMPORT_SAMPLE_JSON = JSON.stringify(
  {
    schemaVersion: '2.0',
    position: 'java',
    categorySlug: 'java-basics',
    questions: [
      {
        position: 'java',
        categorySlug: 'java-basics',
        knowledgeSlug: 'data-types',
        title: 'String 为什么被设计成不可变？不可变带来哪些好处与代价？',
        difficulty: 2,
        frequency: 2,
        quickAnswer:
          '不可变字符串让值可以被安全共享：常量池复用同一实例、hashCode 可缓存、并发场景无需加锁，也避免了引用外泄后值被篡改。代价是每次修改都产生新对象，高频拼接应改用 StringBuilder 复用缓冲区。',
        deepAnalysis:
          '不可变设计的核心是把字符串从「可变容器」变成「值对象」。好处主要有四点：一是常量池可以安全复用同一实例，多个引用共享而不必担心一方修改影响另一方；二是哈希值可以在首次计算后缓存，作为映射表键值时避免重复计算；三是并发读取无需任何同步措施，天然线程安全；四是作为参数或字段传递时，接收方无法通过引用篡改原始内容，降低了防御性拷贝的成本。代价则在于每次拼接、替换都会生成新对象，循环中频繁拼接会产生大量临时对象加重回收压力，应改用可变缓冲区复用字符数组，拼接完成后再一次成型。理解这一权衡有助于在日常编码时正确选择字符串操作方式，避免无谓的性能损耗，也能解释为什么文本块、格式化等语法糖在底层仍然遵循同一套值语义。',
        codeExample:
          '```text\nString a = "hello";          // 字面量进入常量池\nString b = a.concat("!!");   // 生成新对象，a 保持不变\n```',
        followUps: [
          {
            question: '字符串常量池在什么时机入池？intern 方法的语义是什么？',
            hint: '字面量在类加载解析期入池；运行期 intern 首次入池并返回常量池中的引用。',
          },
        ],
      },
    ],
  },
  null,
  2,
)

const helpOpen = ref(false)

function downloadSample(): void {
  const blob = new Blob([IMPORT_SAMPLE_JSON], { type: 'application/json;charset=utf-8' })
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = 'import-min-sample.json'
  document.body.appendChild(a)
  a.click()
  document.body.removeChild(a)
  URL.revokeObjectURL(url)
  ElMessage.success('已下载最小可用样例 import-min-sample.json')
}

/* ---------------- 导入执行 ---------------- */

const MAX_FILE_SIZE_BYTES = 5 * 1024 * 1024

function validateJsonFile(name: string, size?: number): string | null {
  if (!/\.json$/i.test(name)) return `文件「${name}」不是 .json 文件，已忽略`
  if (size !== undefined && size > MAX_FILE_SIZE_BYTES) return `文件「${name}」超过 5MB 大小上限，已忽略`
  return null
}

/** 文件集合签名：增删/替换任一文件都视为新的执行上下文 */
const fileSignature = computed(() =>
  fileList.value.map((f) => `${f.uid}:${f.name}:${f.size ?? f.raw?.size ?? 0}`).join('|'),
)

// I02：编辑文件或模式后，上一次执行的结果即告过期 → 重置（执行中不清，等待收尾后按新上下文呈现）
watch([dryRun, fileSignature], () => {
  if (!uploading.value && resultCtx.value) resultCtx.value = null
})

function onFileChange(file: UploadFile, files: UploadFile[]): void {
  const invalid = files.filter((f) => validateJsonFile(f.name, f.size ?? f.raw?.size) !== null)
  if (invalid.length) {
    const err = validateJsonFile(file.name, file.size ?? file.raw?.size)
    if (err) ElMessage.warning(err)
    else ElMessage.warning('仅支持 .json 且单文件 ≤5MB，超限文件已移除')
  }
  fileList.value = invalid.length ? files.filter((f) => !invalid.includes(f)) : files
}

function onFileRemove(_file: UploadFile, files: UploadFile[]): void {
  fileList.value = files
}

async function runImport(): Promise<void> {
  if (uploading.value) return // 请求中的重复点击一律忽略（仅一次确认触发一次执行）
  const raws = fileList.value.map((f) => f.raw).filter((r): r is NonNullable<typeof r> => Boolean(r))
  if (raws.length === 0) {
    ElMessage.warning('请先选择要导入的 JSON 文件')
    return
  }
  for (const f of raws) {
    const err = validateJsonFile(f.name, f.size)
    if (err) {
      ElMessage.warning(err)
      return
    }
  }
  // 提交时捕获模式与文件快照：确认窗口到请求结束期间结果只绑定这次执行
  const mode = dryRun.value
  const fileNames = raws.map((f) => f.name)
  uploading.value = true
  if (!mode) {
    try {
      await ElMessageBox.confirm(
        `正式导入 ${raws.length} 个文件？增量 upsert 按 biz_key 幂等，阻断条目不入库，操作将落审计日志。`,
        '正式导入确认',
        { confirmButtonText: '确认导入', cancelButtonText: '取消', type: 'warning' },
      )
    } catch {
      uploading.value = false
      return
    }
  }
  resultCtx.value = null
  try {
    const data = await adminImport(raws, mode)
    resultCtx.value = { data, mode, fileNames }
    if (data.errors.length === 0) {
      if (mode) ElMessage.success('预检通过：无阻断错误，确认无误后可切换正式导入')
      else ElMessage.success(`正式导入完成：新增 ${data.inserted} · 更新 ${data.updated}`)
    } else {
      ElMessage.warning(`发现 ${data.errors.length} 条错误，详见错误明细`)
    }
    await loadBatches()
  } catch {
    /* 全局提示（含 F3 单文件超限等） */
  } finally {
    uploading.value = false
  }
}

function clearFiles(): void {
  if (uploading.value) return
  fileList.value = []
  resultCtx.value = null
}

/* ---------------- 错误明细抽屉 ---------------- */

const errDrawer = reactive({ visible: false })

const fileErrors = computed(() => result.value?.errors.filter((e) => e.line === 0) ?? [])
const lineErrors = computed(() => result.value?.errors.filter((e) => e.line !== 0) ?? [])

/* ---------------- 批次历史 ---------------- */

const batches = reactive({
  rows: [] as ImportBatchVO[],
  total: 0,
  page: 1,
  size: 10,
  loading: false,
})

async function loadBatches(): Promise<void> {
  batches.loading = true
  try {
    const res = await adminListImportBatches({ page: batches.page, size: batches.size })
    batches.rows = res.list
    batches.total = res.total
  } catch {
    /* 全局提示 */
  } finally {
    batches.loading = false
  }
}

const batchDrawer = reactive({ visible: false, loading: false, detail: null as ImportBatchDetailVO | null })

async function openBatch(b: ImportBatchVO): Promise<void> {
  batchDrawer.visible = true
  batchDrawer.loading = true
  batchDrawer.detail = b
  try {
    batchDrawer.detail = await adminImportBatchDetail(b.id)
  } catch {
    /* 失败时保留列表行数据展示 */
  } finally {
    batchDrawer.loading = false
  }
}

const STATUS_TAG: Record<number, { label: string; tag: 'success' | 'warning' | 'danger' | 'info' }> = {
  0: { label: '处理中', tag: 'warning' },
  1: { label: '完成', tag: 'success' },
  2: { label: '失败', tag: 'danger' },
}

function statusOf(s: number): { label: string; tag: 'success' | 'warning' | 'danger' | 'info' } {
  return STATUS_TAG[s] ?? { label: `未知(${s})`, tag: 'info' }
}

onMounted(() => {
  void loadBatches()
})
</script>

<template>
  <div>
    <PageHeader title="批量导入" subtitle="v2 格式 JSON（07 §2 Schema）· biz_key 增量幂等 upsert（B18~B20）">
      <template #actions>
        <el-button :icon="Delete" :disabled="fileList.length === 0 || uploading" @click="clearFiles">清空文件</el-button>
      </template>
    </PageHeader>

    <!-- 模式与上传区 -->
    <div class="import-top">
      <div class="mode-row">
        <el-radio-group v-model="dryRun" :disabled="uploading">
          <el-radio-button :value="true">🧪 dry-run 预检（不落库）</el-radio-button>
          <el-radio-button :value="false">🚀 正式增量导入</el-radio-button>
        </el-radio-group>
        <span class="muted small">幂等性由 biz_key 三态保证（新增/更新/跳过），阻断条目不入库，修复后重导即可。</span>
      </div>

      <div class="v2-card upload-card">
        <el-upload
          v-model:file-list="fileList"
          drag
          multiple
          :auto-upload="false"
          :disabled="uploading"
          accept=".json,application/json"
          :on-change="onFileChange"
          :on-remove="onFileRemove"
        >
          <template #trigger>
            <div class="upload-inner">
              <el-icon class="upload-icon"><UploadFilled /></el-icon>
              <p class="upload-main">拖拽 JSON 文件到此处，或 <em>点击选择</em>（支持多选）</p>
              <p class="tiny muted">仅 .json · 单文件 ≤5MB / ≤100 题 · UTF-8 无 BOM · Schema draft-07 校验</p>
            </div>
          </template>
          <template #tip>
            <div class="upload-tip small muted">
              <el-icon class="mid"><Document /></el-icon>
              已选 {{ fileList.length }} 个文件；导入执行后自动登记批次（import_batch）并归口审计。
            </div>
          </template>
        </el-upload>
        <div class="upload-actions">
          <el-button type="primary" size="large" :icon="Upload" :loading="uploading" :disabled="fileList.length === 0" @click="runImport">
            {{ dryRun ? '开始预检' : '确认正式导入' }}
          </el-button>
        </div>
      </div>

      <!-- M01：最小可用样例与行级错误说明 -->
      <div class="v2-card help-card">
        <div class="row-between help-head">
          <h3 class="help-title">样例与说明</h3>
          <div class="row wrap help-actions" style="gap: var(--v2-space-2)">
            <el-button size="small" type="primary" plain :icon="Download" @click="downloadSample">下载最小可用样例</el-button>
            <el-button size="small" text type="primary" @click="helpOpen = !helpOpen">
              {{ helpOpen ? '收起说明 ▴' : '展开字段与错误说明 ▾' }}
            </el-button>
          </div>
        </div>
        <template v-if="helpOpen">
          <div class="help-grid">
            <div>
              <h4 class="help-sub">必填字段与约束（07 §2 Schema）</h4>
              <div class="v2-table-scroll">
                <table class="v2-table">
                  <thead>
                    <tr><th style="width: 150px">字段</th><th style="width: 64px">必填</th><th>说明</th></tr>
                  </thead>
                  <tbody>
                    <tr><td class="mono">schemaVersion</td><td>是</td><td class="small">固定 "2.0"</td></tr>
                    <tr><td class="mono">position</td><td>是</td><td class="small">java / frontend（预留岗位禁止导入）</td></tr>
                    <tr><td class="mono">categorySlug</td><td>是</td><td class="small">须存在于该岗位知识树（R10 阻断 B1101）</td></tr>
                    <tr><td class="mono">questions[].knowledgeSlug</td><td>建议</td><td class="small">须存在于岗位知识树（R10 阻断 B3102）</td></tr>
                    <tr><td class="mono">questions[].title</td><td>是</td><td class="small">≤200 字；stem 缺省时须含疑问语义（？/? 或疑问词）</td></tr>
                    <tr><td class="mono">difficulty / frequency</td><td>是</td><td class="small">均须为 1/2/3；frequency=1 不在高频白名单将自动降级 2（R05 警告）</td></tr>
                    <tr><td class="mono">quickAnswer</td><td>是</td><td class="small">30~200 字面试速答</td></tr>
                    <tr><td class="mono">deepAnalysis</td><td>是</td><td class="small">≥300 字深度解析</td></tr>
                    <tr><td class="mono">followUps</td><td>是</td><td class="small">1~5 条；question 必填 ≤200 字，hint ≤300 字</td></tr>
                    <tr><td class="mono">codeExample</td><td>条件</td><td class="small">java 岗位与前端代码类五分类必填；须以 ```语言 围栏开头（R08）</td></tr>
                    <tr><td class="mono">stem / caseStudy / pitfalls / versionDiff</td><td>否</td><td class="small">≤2000 / 1500 / 800 / 600 字；正文命中版本断言词时 versionDiff 必填（R07）</td></tr>
                    <tr><td class="mono">全文红线</td><td>—</td><td class="small">禁止外部 URL 与题库站点名词（R01）、密钥形态与公网 IP（R02），命中即整条阻断</td></tr>
                  </tbody>
                </table>
              </div>
            </div>
            <div>
              <h4 class="help-sub">错误定位说明（errors[]）</h4>
              <ul class="help-list small">
                <li><b>line = 0</b>：文件级错误，整个文件被拒绝（如 JSON 解析失败、单文件超限），需修复文件本身后重传。</li>
                <li><b>line &gt; 0</b>：行级错误，对应 questions[] 中第 line 条（从 1 计）。仅该条不入库，其余条目正常处理；修复后重新导入即可（biz_key 幂等）。</li>
                <li><b>B1101</b>：结构归属错误——岗位/分类不存在于知识树或岗位为预留岗位。</li>
                <li><b>B1103</b>：质检阻断，消息前缀 [R01]~[R08] 指明规则——R01 来源红线、R02 敏感信息、R03 必填缺失、R04 长度越界、R08 围栏语言标注。</li>
                <li><b>B3102</b>：知识点或企业标签不存在于该岗位知识树。</li>
                <li>警告类（R05 高频降级 / R07 版本复核 / R09 近似重复 / R12 改写走样 / R14 Markdown 规范）不进错误明细，入库后见「质检问题」列表。</li>
              </ul>
            </div>
          </div>
        </template>
      </div>

      <!-- 结果汇总（绑定本次执行的冻结上下文：I01/I02） -->
      <div v-if="resultCtx && result" class="v2-card result-card">
        <header class="v2-card-hd">
          <h3>
            {{ resultCtx.mode ? '预检结果（仅预检，尚未写入）' : '正式导入结果' }}
            <span class="v2-tag" :class="resultCtx.mode ? 'v2-tag-brand' : 'v2-tag-success'">{{ resultCtx.mode ? 'dry-run' : '正式' }}</span>
          </h3>
          <span class="sub">批次 #{{ result.batchId }} · {{ result.fileCount }} 个文件（{{ resultCtx.fileNames.join('、') }}）</span>
        </header>
        <p class="result-banner" :class="resultCtx.mode ? 'banner-dry' : 'banner-formal'">
          {{
            resultCtx.mode
              ? '本次执行仅为 dry-run 预检，未写入任何数据；修改模式或文件后需重新执行。'
              : '本次为正式增量导入，以下统计已入库（biz_key 幂等 upsert），已登记批次与审计。'
          }}
        </p>
        <div class="result-tiles">
          <div class="rtile">
            <span class="rt-v">{{ result.inserted }}</span>
            <span class="rt-l">新增</span>
          </div>
          <div class="rtile">
            <span class="rt-v">{{ result.updated }}</span>
            <span class="rt-l">更新</span>
          </div>
          <div class="rtile">
            <span class="rt-v">{{ result.skipped }}</span>
            <span class="rt-l">跳过</span>
          </div>
          <div class="rtile" :class="{ danger: result.errors.length > 0 }">
            <span class="rt-v">{{ result.errors.length }}</span>
            <span class="rt-l">错误</span>
          </div>
        </div>
        <div v-if="result.errors.length > 0" class="result-actions">
          <el-button type="warning" @click="errDrawer.visible = true">查看错误明细（{{ result.errors.length }}）</el-button>
          <span class="small muted">line=0 为文件级错误（整文件拒绝）；其余为行级错误，阻断条目不入库。</span>
        </div>
      </div>
    </div>

    <!-- 批次历史 -->
    <div class="v2-card">
      <header class="v2-card-hd">
        <h3>导入批次历史</h3>
        <span class="sub">import_batch · 04 §3.2 · 点击行查看批次详情</span>
      </header>
      <el-table :data="batches.rows" v-loading="batches.loading" size="small" @row-click="openBatch">
        <el-table-column label="批次" prop="id" width="72" />
        <el-table-column label="文件名" min-width="200" show-overflow-tooltip prop="fileName" />
        <el-table-column label="岗位" width="100">
          <template #default="{ row }">
            <span class="mono small">{{ row.positionCode }}</span>
          </template>
        </el-table-column>
        <el-table-column label="总数" prop="totalCount" width="72" align="center" />
        <el-table-column label="新增" prop="insertCount" width="72" align="center" />
        <el-table-column label="更新" prop="updateCount" width="72" align="center" />
        <el-table-column label="跳过" prop="skipCount" width="72" align="center" />
        <el-table-column label="错误" width="72" align="center">
          <template #default="{ row }">
            <span :class="row.errorCount > 0 ? 'err-count' : 'muted'">{{ row.errorCount }}</span>
          </template>
        </el-table-column>
        <el-table-column label="方式" width="96" align="center">
          <template #default="{ row }">
            <el-tag size="small" :type="row.dryRun ? 'info' : 'primary'" effect="plain">{{ row.dryRun ? '预检' : '正式' }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="96" align="center">
          <template #default="{ row }">
            <el-tag size="small" :type="statusOf(row.status).tag" effect="light">{{ statusOf(row.status).label }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="时间" width="160">
          <template #default="{ row }">
            <span class="small muted mono">{{ row.createdAt }}</span>
          </template>
        </el-table-column>
        <template #empty>
          <EmptyState description="暂无导入批次" glyph="⇪" />
        </template>
      </el-table>
      <div class="batch-pager">
        <el-pagination
          v-model:current-page="batches.page"
          v-model:page-size="batches.size"
          :total="batches.total"
          layout="total, prev, pager, next"
          background
          @current-change="loadBatches"
        />
      </div>
    </div>

    <!-- 错误明细抽屉 -->
    <el-drawer v-model="errDrawer.visible" title="导入错误明细（R01~R14 机检）" :size="'min(640px, 100%)'">
      <div class="err-body">
        <template v-if="fileErrors.length">
          <h4 class="err-group-title">文件级错误（line=0 · 整文件拒绝）</h4>
          <div v-for="(e, i) in fileErrors" :key="`f${i}`" class="err-row file-level">
            <span class="v2-tag v2-tag-danger mono">{{ e.code }}</span>
            <span class="flex1 small">{{ e.message }}</span>
          </div>
        </template>
        <template v-if="lineErrors.length">
          <h4 class="err-group-title">行级错误（阻断条目不入库，修复后重导）</h4>
          <div class="v2-table-scroll">
            <table class="v2-table">
              <thead>
                <tr>
                  <th style="width: 72px">行号</th>
                  <th style="width: 96px">规则</th>
                  <th>说明</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="(e, i) in lineErrors" :key="`l${i}`">
                  <td class="mono">{{ e.line }}</td>
                  <td><span class="v2-tag v2-tag-warning mono">{{ e.code }}</span></td>
                  <td class="small">{{ e.message }}</td>
                </tr>
              </tbody>
            </table>
          </div>
        </template>
        <EmptyState v-if="!result || result.errors.length === 0" description="无错误明细" />
      </div>
    </el-drawer>

    <!-- 批次详情抽屉 -->
    <el-drawer v-model="batchDrawer.visible" :title="`批次 #${batchDrawer.detail?.id ?? ''} 详情`" :size="'min(600px, 100%)'">
      <div v-loading="batchDrawer.loading" class="drawer-body">
        <template v-if="batchDrawer.detail">
          <div class="bd-grid">
            <div class="bd-item"><span class="bd-l">文件名</span><span class="mono small">{{ batchDrawer.detail.fileName }}</span></div>
            <div class="bd-item"><span class="bd-l">岗位</span><span class="mono small">{{ batchDrawer.detail.positionCode }}</span></div>
            <div class="bd-item"><span class="bd-l">方式</span><el-tag size="small" :type="batchDrawer.detail.dryRun ? 'info' : 'primary'" effect="plain">{{ batchDrawer.detail.dryRun ? 'dry-run 预检' : '正式导入' }}</el-tag></div>
            <div class="bd-item"><span class="bd-l">状态</span><el-tag size="small" :type="statusOf(batchDrawer.detail.status).tag" effect="light">{{ statusOf(batchDrawer.detail.status).label }}</el-tag></div>
            <div class="bd-item"><span class="bd-l">总数</span><b>{{ batchDrawer.detail.totalCount }}</b></div>
            <div class="bd-item"><span class="bd-l">新增 / 更新</span><span>{{ batchDrawer.detail.insertCount }} / {{ batchDrawer.detail.updateCount }}</span></div>
            <div class="bd-item"><span class="bd-l">跳过 / 错误</span><span>{{ batchDrawer.detail.skipCount }} / <span :class="batchDrawer.detail.errorCount > 0 ? 'err-count' : ''">{{ batchDrawer.detail.errorCount }}</span></span></div>
            <div class="bd-item"><span class="bd-l">时间</span><span class="small mono muted">{{ batchDrawer.detail.createdAt }}</span></div>
          </div>
          <div class="bd-errors">
            <h4 class="err-group-title">历史错误报告（errorReport · {{ batchDrawer.detail.errorReport?.length ?? 0 }} 条）</h4>
            <template v-if="batchDrawer.detail.errorReport?.length">
              <div class="v2-table-scroll">
                <table class="v2-table">
                  <thead>
                    <tr>
                      <th style="width: 64px">行号</th>
                      <th style="width: 92px">规则</th>
                      <th>说明</th>
                    </tr>
                  </thead>
                  <tbody>
                    <tr v-for="(e, i) in batchDrawer.detail.errorReport" :key="i">
                      <td class="mono">{{ e.line }}</td>
                      <td><span class="v2-tag v2-tag-warning mono">{{ e.code }}</span></td>
                      <td class="small">{{ e.message }}</td>
                    </tr>
                  </tbody>
                </table>
              </div>
            </template>
            <p v-else class="small muted bd-note">该批次无错误明细记录。若状态为「失败」，请修正文件后重新导入。</p>
          </div>
        </template>
      </div>
    </el-drawer>
  </div>
</template>

<style scoped>
.import-top {
  margin-bottom: var(--v2-space-5);
}
.mode-row {
  display: flex;
  align-items: center;
  gap: var(--v2-space-4);
  flex-wrap: wrap;
  margin-bottom: var(--v2-space-4);
}

.upload-card {
  padding: var(--v2-space-4);
}
.upload-card :deep(.el-upload),
.upload-card :deep(.el-upload-dragger) {
  width: 100%;
}
.upload-card :deep(.el-upload-dragger) {
  padding: var(--v2-space-6);
}
.upload-inner {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: var(--v2-space-2);
}
.upload-icon {
  font-size: 40px;
  color: var(--v2-text-4);
}
.upload-main {
  font-size: var(--v2-fs-3);
  color: var(--v2-text-2);
}
.upload-main em {
  color: var(--v2-brand);
  font-style: normal;
}
.upload-tip {
  display: flex;
  align-items: center;
  gap: var(--v2-space-1);
}
.mid {
  vertical-align: -2px;
}
.upload-actions {
  display: flex;
  justify-content: flex-end;
  margin-top: var(--v2-space-3);
}

.help-card {
  margin-top: var(--v2-space-4);
  padding: var(--v2-space-4) var(--v2-space-5);
}
.help-head {
  flex-wrap: wrap;
  gap: var(--v2-space-2);
}
.help-title {
  font-size: var(--v2-fs-4);
  margin: 0;
  white-space: nowrap;
}
.help-sub {
  font-size: var(--v2-fs-3);
  margin: 0 0 var(--v2-space-2);
}
.help-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.2fr) minmax(0, 1fr);
  gap: var(--v2-space-5);
  margin-top: var(--v2-space-3);
}
@media (max-width: 1023px) {
  .help-grid {
    grid-template-columns: minmax(0, 1fr);
  }
}
.help-list {
  margin: 0;
  padding-left: 18px;
  display: flex;
  flex-direction: column;
  gap: var(--v2-space-2);
}

.result-card {
  margin-top: var(--v2-space-4);
}
.result-banner {
  margin: 0;
  padding: var(--v2-space-2) var(--v2-space-6);
  font-size: var(--v2-fs-2);
}
.banner-dry {
  color: var(--v2-warning);
  background: var(--v2-warning-weak);
}
.banner-formal {
  color: var(--v2-success);
  background: var(--v2-success-weak);
}
.result-tiles {
  display: flex;
  gap: var(--v2-space-6);
  padding: var(--v2-space-4) var(--v2-space-6);
}
.rtile {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 2px;
}
.rt-v {
  font-size: var(--v2-fs-6);
  font-weight: 700;
  color: var(--v2-text-1);
  font-variant-numeric: tabular-nums;
}
.rtile.danger .rt-v {
  color: var(--v2-danger);
}
.rt-l {
  font-size: var(--v2-fs-1);
  color: var(--v2-text-3);
}
.result-actions {
  display: flex;
  align-items: center;
  gap: var(--v2-space-3);
  padding: 0 var(--v2-space-6) var(--v2-space-4);
  flex-wrap: wrap;
}

.err-count {
  color: var(--v2-danger);
  font-weight: 700;
}
.batch-pager {
  display: flex;
  justify-content: flex-end;
  padding: var(--v2-space-3) var(--v2-space-5);
}

.err-body {
  display: flex;
  flex-direction: column;
  gap: var(--v2-space-3);
}
.err-group-title {
  font-size: var(--v2-fs-3);
  color: var(--v2-text-1);
  margin: 0;
}
.err-row {
  display: flex;
  align-items: flex-start;
  gap: var(--v2-space-2);
  padding: var(--v2-space-2) var(--v2-space-3);
  border: 1px solid var(--v2-border-2);
  border-radius: var(--v2-radius-sm);
}
.err-row.file-level {
  background: var(--v2-danger-weak);
}

.drawer-body {
  min-height: 160px;
}
.bd-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: var(--v2-space-3) var(--v2-space-5);
}
.bd-item {
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.bd-l {
  font-size: var(--v2-fs-1);
  color: var(--v2-text-3);
}
.bd-errors {
  margin-top: var(--v2-space-5);
}
.bd-note {
  margin-top: var(--v2-space-3);
  padding: var(--v2-space-3);
  border-radius: var(--v2-radius-sm);
  background: var(--v2-bg-sunken);
}
</style>
