/**
 * 查询状态工具（第三批改版 B01/C01 共用）
 * - createSeqGuard：请求序号守卫——慢响应返回时仅最新序号可落地，按请求序号舍弃旧结果
 *   （题库列表 B01、AI 会话消息与关联题上下文 C01 均使用）
 * - 题库查询模式规则：三种查询路由各自支持的条件维度不同（B7 关键词仅岗位；
 *   L1 学习状态仅岗位+分类；B4 普通筛选全量）。切换模式时清理不支持的条件，
 *   界面不显示未生效筛选，禁用控件旁给出原因说明（B01）
 */

/* ---------- 请求序号守卫 ---------- */

export interface SeqGuard {
  /** 发起请求前取号 */
  next(): number
  /** 响应落地前校验：是否仍是最新一次请求 */
  isCurrent(seq: number): boolean
  /** 使所有已取号请求过期（页面卸载 / 手动重置时使用） */
  invalidate(): void
}

export function createSeqGuard(): SeqGuard {
  let seq = 0
  return {
    next: () => ++seq,
    isCurrent: (s) => s === seq,
    invalidate: () => {
      seq += 1
    },
  }
}

/* ---------- 题库筛选模式（B01） ---------- */

/**
 * 题库查询路由：
 * - keyword：B7 全文搜索（仅岗位维度）
 * - learn：L1 按学习状态过滤（仅岗位 + 分类）
 * - normal：B4 多维筛选（全量条件）
 */
export type BankQueryMode = 'keyword' | 'learn' | 'normal'

/** 题库筛选条件快照（岗位由全局 store 承载，不在此列） */
export interface BankFilterState {
  category: string
  difficulty: number
  frequency: number
  entTag: string
  knowledge: string
  tag: string
  learnStatus: string
  sort: string
}

/** 由关键词与学习状态推导当前查询模式（关键词优先，二者互斥） */
export function resolveBankQueryMode(keyword: string, learnStatus: string): BankQueryMode {
  if (keyword.trim()) return 'keyword'
  if (learnStatus) return 'learn'
  return 'normal'
}

/** 各查询模式支持的条件字段（岗位维度均支持，不在此表内） */
export const BANK_MODE_SUPPORTED: Record<BankQueryMode, readonly (keyof BankFilterState)[]> = {
  keyword: [],
  learn: ['category', 'learnStatus'],
  normal: ['category', 'difficulty', 'frequency', 'entTag', 'knowledge', 'tag', 'learnStatus', 'sort'],
}

/** 禁用控件旁的解释文案（normal 模式全量支持，无需说明） */
export const BANK_MODE_HINT: Record<BankQueryMode, string> = {
  keyword: '关键词全文搜索仅支持岗位维度，清除关键词后可重新组合其他筛选',
  learn: '按学习状态查询仅支持岗位与分类，清除后可重新组合其他筛选',
  normal: '',
}

/**
 * 清理当前查询模式不支持的条件（幂等，直接改写传入对象）。
 * 返回本次被清理的字段名，供界面提示与测试断言；未被清理则返回空数组。
 * 泛型保留调用方的窄字段类型（如 Difficulty | 0），清空按数字→0、字符串→'' 回写。
 */
export function clearUnsupportedFilters<F extends object>(
  mode: BankQueryMode,
  filters: F,
): (keyof F & string)[] {
  const supported = new Set<string>(BANK_MODE_SUPPORTED[mode])
  const cleared: (keyof F & string)[] = []
  const rec = filters as unknown as Record<string, string | number>
  for (const key of Object.keys(rec)) {
    if (supported.has(key)) continue
    const v = rec[key]
    if (typeof v === 'number' ? v !== 0 : v !== '') {
      rec[key] = typeof v === 'number' ? 0 : ''
      cleared.push(key as keyof F & string)
    }
  }
  return cleared
}
