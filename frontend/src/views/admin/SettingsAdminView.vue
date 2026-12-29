<script setup lang="ts">
/**
 * A10 系统设置：AI 每日配额管理（I13）+ 系统配置表（O5/O6）
 * - AI 配额：问答 / 面试每日次数（保存后跨页生效；A5101 耗尽拦截）；上游模型只读展示（I1）
 * - 系统配置：O5 列表行内编辑保存（O6）；保存提示「已保存，动态热下发将于后续版本接入」
 */
import { onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Check, Close, Edit } from '@element-plus/icons-vue'
import PageHeader from '@/components/PageHeader.vue'
import EmptyState from '@/components/EmptyState.vue'
import { adminConfigs, adminUpdateConfig } from '@/api/admin'
import { adminGetQuotaConfig, adminUpdateQuotaConfig, aiModel } from '@/api/ai'
import type { ConfigVO } from '@/api/types'

const pageLoading = ref(false)

/* ---------------- AI 配额（I13） ---------------- */

const quota = reactive({ chat: 20, interview: 3, saving: false })
const modelInfo = reactive({ model: '', configured: false })

async function loadQuota(): Promise<void> {
  const [q, m] = await Promise.all([adminGetQuotaConfig(), aiModel()])
  quota.chat = q.chatDailyLimit
  quota.interview = q.interviewDailyLimit
  modelInfo.model = m.model
  modelInfo.configured = m.configured
}

async function saveQuota(): Promise<void> {
  if (!Number.isFinite(quota.chat) || !Number.isFinite(quota.interview) || quota.chat < 0 || quota.interview < 0) {
    ElMessage.warning('配额需为非负整数')
    return
  }
  quota.saving = true
  try {
    const res = await adminUpdateQuotaConfig({ chatDailyLimit: quota.chat, interviewDailyLimit: quota.interview })
    quota.chat = res.chatDailyLimit
    quota.interview = res.interviewDailyLimit
    ElMessage.success('AI 配额已保存，跨页立即生效（A5101 耗尽拦截）')
  } catch {
    /* 全局提示 */
  } finally {
    quota.saving = false
  }
}

/* ---------------- 系统配置（O5/O6 行内编辑） ---------------- */

const configs = ref<ConfigVO[]>([])
const editingKey = ref('')
const editDraft = ref('')
const savingKey = ref('')

async function loadConfigs(): Promise<void> {
  try {
    configs.value = await adminConfigs()
  } catch {
    /* 全局提示 */
  }
}

function startEdit(c: ConfigVO): void {
  editingKey.value = c.configKey
  editDraft.value = c.configValue
}

function cancelEdit(): void {
  editingKey.value = ''
  editDraft.value = ''
}

async function saveConfig(c: ConfigVO): Promise<void> {
  if (editDraft.value === c.configValue) {
    cancelEdit()
    return
  }
  savingKey.value = c.configKey
  try {
    await adminUpdateConfig(c.configKey, editDraft.value)
    c.configValue = editDraft.value
    c.updatedAt = new Date().toISOString().slice(0, 19).replace('T', ' ')
    ElMessage.success(`「${c.configKey}」已保存，动态热下发将于后续版本接入`)
    cancelEdit()
  } catch {
    /* 全局提示 */
  } finally {
    savingKey.value = ''
  }
}

const SAVED_TIP = '已保存，动态热下发将于后续版本接入：修改立即写库并参与下次读取，进程内存缓存随 TTL 刷新。'

/* ---------------- 初始化 ---------------- */

onMounted(async () => {
  pageLoading.value = true
  try {
    await loadQuota()
    await loadConfigs()
  } catch {
    /* 全局提示 */
  } finally {
    pageLoading.value = false
  }
})
</script>

<template>
  <div v-loading="pageLoading">
    <PageHeader title="系统设置" subtitle="AI 每日配额（svc-ai）与系统配置表（sys_config · O5/O6）">
      <template #actions>
        <span class="v2-tag" :class="modelInfo.configured ? 'v2-tag-success' : 'v2-tag-warning'">
          {{ modelInfo.configured ? `模型已配置：${modelInfo.model || '—'}` : '上游模型未配置（env AI_MODEL）' }}
        </span>
      </template>
    </PageHeader>

    <div class="settings-grid">
      <!-- AI 配额卡片 -->
      <section class="v2-card v2-card-pad">
        <h3 class="card-title">AI 配额（svc-ai · I13）</h3>
        <p class="small muted card-desc">按用户每日计数，问答与面试独立；耗尽返回 A5101，保存后跨页生效。</p>
        <div class="quota-form">
          <div class="q-item">
            <label>助教问答 · 每日次数 / 用户</label>
            <el-input-number v-model="quota.chat" :min="0" :max="999" :step="5" controls-position="right" class="q-input" />
          </div>
          <div class="q-item">
            <label>模拟面试 · 每日场次 / 用户</label>
            <el-input-number v-model="quota.interview" :min="0" :max="99" :step="1" controls-position="right" class="q-input" />
          </div>
          <div class="q-item">
            <label>上游模型（env AI_MODEL · 只读）</label>
            <el-input :model-value="modelInfo.model || '（未配置）'" disabled class="q-input" />
          </div>
        </div>
        <el-button type="primary" :loading="quota.saving" @click="saveQuota">保存 AI 配置</el-button>
      </section>

      <!-- 系统配置卡片 -->
      <section class="v2-card">
        <header class="v2-card-hd">
          <h3>系统配置（sys_config · O5/O6）</h3>
          <span class="sub">行内编辑 · 点击行「编辑」修改值</span>
        </header>
        <el-table :data="configs" size="small">
          <el-table-column label="配置项" min-width="180">
            <template #default="{ row }">
              <span class="mono small">{{ row.configKey }}</span>
            </template>
          </el-table-column>
          <el-table-column label="当前值" min-width="200">
            <template #default="{ row }">
              <el-input
                v-if="editingKey === row.configKey"
                v-model="editDraft"
                size="small"
                autofocus
                @keyup.enter="saveConfig(row as ConfigVO)"
              />
              <span v-else class="mono small">{{ row.configValue }}</span>
            </template>
          </el-table-column>
          <el-table-column label="说明" min-width="220" show-overflow-tooltip>
            <template #default="{ row }">
              <span class="small muted">{{ row.description || '—' }}</span>
            </template>
          </el-table-column>
          <el-table-column label="更新时间" width="150">
            <template #default="{ row }">
              <span class="tiny muted mono">{{ row.updatedAt }}</span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="150" fixed="right">
            <template #default="{ row }">
              <template v-if="editingKey === row.configKey">
                <el-button size="small" text type="success" :icon="Check" :loading="savingKey === row.configKey" @click="saveConfig(row as ConfigVO)">保存</el-button>
                <el-button size="small" text :icon="Close" @click="cancelEdit">取消</el-button>
              </template>
              <el-button v-else size="small" text type="primary" :icon="Edit" :disabled="editingKey !== ''" @click="startEdit(row as ConfigVO)">编辑</el-button>
            </template>
          </el-table-column>
          <template #empty>
            <EmptyState description="暂无系统配置项" />
          </template>
        </el-table>
        <p class="small muted cfg-foot">
          <el-icon class="mid"><Check /></el-icon>
          {{ SAVED_TIP }}
        </p>
      </section>
    </div>
  </div>
</template>

<style scoped>
.settings-grid {
  display: grid;
  gap: var(--v2-space-5);
  grid-template-columns: minmax(0, 2fr) minmax(0, 3fr);
  align-items: start;
}
@media (max-width: 1365px) {
  .settings-grid {
    grid-template-columns: minmax(0, 1fr);
  }
}
.card-title {
  font-size: var(--v2-fs-4);
  color: var(--v2-text-1);
}
.card-desc {
  margin: var(--v2-space-1) 0 var(--v2-space-4);
}
.quota-form {
  display: flex;
  flex-direction: column;
  gap: var(--v2-space-4);
  margin-bottom: var(--v2-space-5);
}
.q-item label {
  display: block;
  font-size: var(--v2-fs-2);
  color: var(--v2-text-2);
  margin-bottom: var(--v2-space-1);
}
.q-input {
  width: 260px;
  max-width: 100%;
}
.cfg-foot {
  display: flex;
  align-items: center;
  gap: var(--v2-space-2);
  padding: var(--v2-space-3) var(--v2-space-5);
  border-top: 1px solid var(--v2-border-2);
  margin: 0;
}
.mid {
  vertical-align: -2px;
  flex-shrink: 0;
}
</style>
