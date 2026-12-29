/**
 * queryState 单测（第三批 B01/C01 共用工具）：
 * - SeqGuard：请求序号取号 / 最新判定 / 失效化
 * - 题库查询模式：模式推导、按模式清理不支持条件（幂等）、禁用解释文案
 */
import { describe, expect, it } from 'vitest'
import {
  BANK_MODE_HINT,
  BANK_MODE_SUPPORTED,
  clearUnsupportedFilters,
  createSeqGuard,
  resolveBankQueryMode,
  type BankFilterState,
} from '@/utils/queryState'

describe('createSeqGuard 请求序号守卫', () => {
  it('next 递增取号，isCurrent 仅对最新序号为真', () => {
    const g = createSeqGuard()
    const a = g.next()
    expect(g.isCurrent(a)).toBe(true)
    const b = g.next()
    expect(b).toBe(a + 1)
    expect(g.isCurrent(a)).toBe(false) // 旧请求过期
    expect(g.isCurrent(b)).toBe(true)
  })

  it('慢响应落地校验：A 慢 B 快时仅 B 可落地（C01 A→B→A 场景）', () => {
    const g = createSeqGuard()
    const a = g.next()
    const b = g.next()
    // B 先返回
    expect(g.isCurrent(b)).toBe(true)
    // 随后切回 A：取新号
    const a2 = g.next()
    expect(g.isCurrent(b)).toBe(false)
    expect(g.isCurrent(a)).toBe(false)
    expect(g.isCurrent(a2)).toBe(true)
  })

  it('invalidate 使所有已取号请求过期，后续取号重新有效', () => {
    const g = createSeqGuard()
    const a = g.next()
    g.invalidate()
    expect(g.isCurrent(a)).toBe(false)
    const b = g.next()
    expect(g.isCurrent(b)).toBe(true)
    expect(b).toBe(a + 2)
  })

  it('各页面守卫实例相互独立', () => {
    const g1 = createSeqGuard()
    const g2 = createSeqGuard()
    const s1 = g1.next()
    g2.next()
    expect(g1.isCurrent(s1)).toBe(true)
  })
})

describe('resolveBankQueryMode 模式推导', () => {
  it('关键词优先：关键词存在时恒为 keyword（与学习状态互斥）', () => {
    expect(resolveBankQueryMode('HashMap', 'learned')).toBe('keyword')
    expect(resolveBankQueryMode('  HashMap  ', '')).toBe('keyword')
  })

  it('纯空白关键词不算搜索，落到学习状态/普通模式', () => {
    expect(resolveBankQueryMode('   ', 'learned')).toBe('learn')
    expect(resolveBankQueryMode('', 'reviewing')).toBe('learn')
  })

  it('无关键词无学习状态为普通筛选', () => {
    expect(resolveBankQueryMode('', '')).toBe('normal')
  })
})

describe('clearUnsupportedFilters 按模式清理', () => {
  const full: BankFilterState = {
    category: 'java-concurrent',
    difficulty: 3,
    frequency: 2,
    entTag: '美团',
    knowledge: 'JMM',
    tag: '并发',
    learnStatus: 'learned',
    sort: '-createdAt',
  }

  it('keyword 模式仅岗位生效：清理全部条件字段并如实回报', () => {
    const f = { ...full }
    const cleared = clearUnsupportedFilters('keyword', f)
    expect(cleared.sort()).toEqual(
      ['category', 'difficulty', 'entTag', 'frequency', 'knowledge', 'learnStatus', 'sort', 'tag'].sort(),
    )
    expect(f).toEqual({ category: '', difficulty: 0, frequency: 0, entTag: '', knowledge: '', tag: '', learnStatus: '', sort: '' })
  })

  it('learn 模式保留分类与学习状态，清理其余（不显示未生效筛选）', () => {
    const f = { ...full }
    const cleared = clearUnsupportedFilters('learn', f)
    expect(cleared.sort()).toEqual(['difficulty', 'entTag', 'frequency', 'knowledge', 'sort', 'tag'].sort())
    expect(f.category).toBe('java-concurrent')
    expect(f.learnStatus).toBe('learned')
    expect(f.difficulty).toBe(0)
    expect(f.sort).toBe('')
  })

  it('normal 模式全量支持：不清理任何条件', () => {
    const f = { ...full }
    expect(clearUnsupportedFilters('normal', f)).toEqual([])
    expect(f).toEqual(full)
  })

  it('幂等：清理后的二次调用返回空数组且不再改动', () => {
    const f = { ...full }
    clearUnsupportedFilters('keyword', f)
    expect(clearUnsupportedFilters('keyword', f)).toEqual([])
    expect(f).toEqual({ category: '', difficulty: 0, frequency: 0, entTag: '', knowledge: '', tag: '', learnStatus: '', sort: '' })
  })

  it('空值不算被清理（避免误报切换提示）', () => {
    const f: BankFilterState = { category: '', difficulty: 0, frequency: 0, entTag: '', knowledge: '', tag: '', learnStatus: '', sort: '' }
    expect(clearUnsupportedFilters('keyword', f)).toEqual([])
  })

  it('模式支持表与解释文案自洽：keyword/learn 有禁用说明，normal 无', () => {
    expect(BANK_MODE_SUPPORTED.keyword).toEqual([])
    expect(BANK_MODE_SUPPORTED.learn).toContain('category')
    expect(BANK_MODE_SUPPORTED.learn).toContain('learnStatus')
    expect(BANK_MODE_SUPPORTED.normal.length).toBe(8)
    expect(BANK_MODE_HINT.keyword).not.toBe('')
    expect(BANK_MODE_HINT.learn).not.toBe('')
    expect(BANK_MODE_HINT.normal).toBe('')
  })
})
