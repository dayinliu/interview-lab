/**
 * ImportAdminView 管理端批量导入与质检交互单测：
 * - dry-run 预检与正式导入双模式切换清空过期结果，结果卡片绑定执行期冻结上下文
 * - 正式导入二次确认：取消不执行，确认期间锁定模式/清空按钮防重复点击
 * - 最小可用样例下载：生成合法 v2 JSON Blob 并触发下载
 * - 错误明细抽屉分组展示：line=0 文件级错误 与 line>0 行级错误分栏呈现
 */
import { createPinia, setActivePinia } from 'pinia'
import ElementPlus, { ElMessage, ElMessageBox } from 'element-plus'
import type { UploadFile } from 'element-plus'
import { mount, flushPromises } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const {
  adminImportMock,
  adminListImportBatchesMock,
  adminImportBatchDetailMock,
} = vi.hoisted(() => ({
  adminImportMock: vi.fn(),
  adminListImportBatchesMock: vi.fn(),
  adminImportBatchDetailMock: vi.fn(),
}))

vi.mock('@/api/bank', () => ({
  adminImport: adminImportMock,
  adminListImportBatches: adminListImportBatchesMock,
  adminImportBatchDetail: adminImportBatchDetailMock,
}))

import ImportAdminView from '@/views/admin/ImportAdminView.vue'
import type { ImportResult } from '@/api/types'

function makeUploadFile(name = 'java-batch.json', content = '{}', uid = 1): UploadFile {
  const raw = new File([content], name, { type: 'application/json' }) as File & { uid: number }
  raw.uid = uid
  return {
    name,
    size: raw.size,
    uid,
    status: 'ready',
    raw,
  }
}

function mountImportView() {
  return mount(ImportAdminView, {
    global: {
      plugins: [ElementPlus],
      stubs: { teleport: true },
    },
  })
}

async function selectFiles(wrapper: ReturnType<typeof mountImportView>, files: UploadFile[]) {
  const uploadCmp = wrapper.findComponent({ name: 'ElUpload' })
  const onChange = uploadCmp.props('onChange') as (f: UploadFile, list: UploadFile[]) => void
  onChange(files[files.length - 1], files)
  await flushPromises()
}

describe('ImportAdminView 双模式切换、二次确认、样例下载与错误分组', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    vi.restoreAllMocks()

    adminListImportBatchesMock.mockReset().mockResolvedValue({ list: [], total: 0, page: 1, size: 10 })
    adminImportMock.mockReset()
    adminImportBatchDetailMock.mockReset()
  })

  it('dry-run 预检完成后切换模式：立即清空过期结果卡片', async () => {
    const dryResult: ImportResult = {
      batchId: 1001,
      fileCount: 1,
      inserted: 5,
      updated: 2,
      skipped: 1,
      errors: [],
    }
    adminImportMock.mockResolvedValueOnce(dryResult)
    vi.spyOn(ElMessage, 'success').mockImplementation(() => ({ close: () => {} }) as never)

    const wrapper = mountImportView()
    await flushPromises()

    await selectFiles(wrapper, [makeUploadFile('q1.json', '{"questions":[]}', 1)])

    // 默认 dry-run 预检
    const runBtn = wrapper.find('.upload-actions button')
    expect(runBtn.text()).toContain('开始预检')
    await runBtn.trigger('click')
    await flushPromises()

    expect(adminImportMock).toHaveBeenCalledWith([expect.any(File)], true)
    expect(wrapper.find('.result-card').exists()).toBe(true)
    expect(wrapper.find('.result-card').text()).toContain('预检结果')
    expect(wrapper.find('.result-card').text()).toContain('q1.json')

    // 切换为「正式增量导入」模式 → 过期预检结果立即清空
    const radios = wrapper.findAll('.mode-row input[type="radio"]')
    await radios[1].setValue()
    await flushPromises()

    expect(wrapper.find('.result-card').exists()).toBe(false)
    expect(wrapper.find('.upload-actions button').text()).toContain('确认正式导入')
  })

  it('正式导入二次确认：取消不发请求；确认期间锁定模式与文件并仅执行一次', async () => {
    vi.spyOn(ElMessage, 'success').mockImplementation(() => ({ close: () => {} }) as never)

    const wrapper = mountImportView()
    await flushPromises()
    await selectFiles(wrapper, [makeUploadFile('formal.json', '{"questions":[]}', 2)])

    // 切换到正式导入模式
    const radios = wrapper.findAll('.mode-row input[type="radio"]')
    await radios[1].setValue()
    await flushPromises()

    // 1. 取消二次确认：不调用 adminImport
    const confirmSpy = vi.spyOn(ElMessageBox, 'confirm').mockRejectedValueOnce('cancel')
    await wrapper.find('.upload-actions button').trigger('click')
    await flushPromises()
    expect(confirmSpy).toHaveBeenCalledTimes(1)
    expect(adminImportMock).not.toHaveBeenCalled()

    // 2. 确认期间锁定：二次确认挂起时，模式单选组与清空按钮均禁用，重复点击不重入
    let resolveConfirm!: (v: unknown) => void
    confirmSpy.mockImplementationOnce(() => new Promise((r) => { resolveConfirm = r }) as never)
    adminImportMock.mockResolvedValueOnce({
      batchId: 1002,
      fileCount: 1,
      inserted: 3,
      updated: 0,
      skipped: 0,
      errors: [],
    })

    await wrapper.find('.upload-actions button').trigger('click')
    await flushPromises()

    // 确认期间模式锁定、重复点击无效
    expect(wrapper.findAll('.mode-row input[type="radio"]')[0].attributes('disabled')).toBeDefined()
    await wrapper.find('.upload-actions button').trigger('click')
    expect(confirmSpy).toHaveBeenCalledTimes(2)

    resolveConfirm('confirm')
    await flushPromises()

    expect(adminImportMock).toHaveBeenCalledTimes(1)
    expect(adminImportMock).toHaveBeenCalledWith([expect.any(File)], false)
    expect(wrapper.find('.result-card').text()).toContain('正式导入结果')
  })

  it('下载最小可用样例：生成包含合法 v2 Schema 的 JSON Blob 并触发下载', async () => {
    const capturedBlobs: Blob[] = []
    const origCreate = URL.createObjectURL
    const origRevoke = URL.revokeObjectURL
    const createUrlMock = vi.fn((b: Blob | MediaSource) => {
      capturedBlobs.push(b as Blob)
      return 'blob:sample-url'
    })
    const revokeUrlMock = vi.fn()
    Object.defineProperty(URL, 'createObjectURL', { configurable: true, writable: true, value: createUrlMock })
    Object.defineProperty(URL, 'revokeObjectURL', { configurable: true, writable: true, value: revokeUrlMock })
    const clickSpy = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {})
    const successSpy = vi.spyOn(ElMessage, 'success').mockImplementation(() => ({ close: () => {} }) as never)

    try {
      const wrapper = mountImportView()
      await flushPromises()

      const dlBtn = wrapper.findAll('.help-actions button').find((b) => b.text().includes('下载最小可用样例'))!
      await dlBtn.trigger('click')

      expect(createUrlMock).toHaveBeenCalledTimes(1)
      expect(clickSpy).toHaveBeenCalledTimes(1)
      expect(revokeUrlMock).toHaveBeenCalledWith('blob:sample-url')
      expect(successSpy).toHaveBeenCalledWith('已下载最小可用样例 import-min-sample.json')

      const text = await new Promise<string>((resolve, reject) => {
        const reader = new FileReader()
        reader.onload = () => resolve(String(reader.result ?? ''))
        reader.onerror = () => reject(reader.error)
        reader.readAsText(capturedBlobs[0])
      })
      const parsed = JSON.parse(text)
      expect(parsed.schemaVersion).toBe('2.0')
      expect(parsed.position).toBe('java')
      expect(Array.isArray(parsed.questions)).toBe(true)
      expect(parsed.questions.length).toBeGreaterThanOrEqual(1)
    } finally {
      Object.defineProperty(URL, 'createObjectURL', { configurable: true, writable: true, value: origCreate })
      Object.defineProperty(URL, 'revokeObjectURL', { configurable: true, writable: true, value: origRevoke })
    }
  })

  it('错误明细抽屉：区分 line=0 文件级错误与 line>0 行级错误分组展示', async () => {
    const errResult: ImportResult = {
      batchId: 1003,
      fileCount: 1,
      inserted: 1,
      updated: 0,
      skipped: 0,
      errors: [
        { line: 0, code: 'B1101', message: '文件级：分类不存在' },
        { line: 2, code: 'B1103', message: '[R03] quickAnswer 长度不足 30 字' },
        { line: 5, code: 'B3102', message: 'knowledgeSlug 不存在' },
      ],
    }
    adminImportMock.mockResolvedValueOnce(errResult)
    vi.spyOn(ElMessage, 'warning').mockImplementation(() => ({ close: () => {} }) as never)

    const wrapper = mountImportView()
    await flushPromises()

    await selectFiles(wrapper, [makeUploadFile('bad.json', '{"questions":[]}', 3)])
    await wrapper.find('.upload-actions button').trigger('click')
    await flushPromises()

    const viewErrBtn = wrapper.find('.result-actions button')
    expect(viewErrBtn.text()).toContain('查看错误明细（3）')
    await viewErrBtn.trigger('click')
    await flushPromises()

    const drawerText = wrapper.find('.err-body').text()
    expect(drawerText).toContain('文件级错误（line=0 · 整文件拒绝）')
    expect(drawerText).toContain('B1101')
    expect(drawerText).toContain('文件级：分类不存在')

    expect(drawerText).toContain('行级错误（阻断条目不入库，修复后重导）')
    const rows = wrapper.findAll('.err-body tbody tr')
    expect(rows).toHaveLength(2)
    expect(rows[0].text()).toContain('2')
    expect(rows[0].text()).toContain('B1103')
    expect(rows[1].text()).toContain('5')
    expect(rows[1].text()).toContain('B3102')
  })
})
