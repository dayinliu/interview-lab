/**
 * 岗位状态：当前选中岗位（默认 java，支持 java/frontend；test/ops 灰态预留）
 * 缓存岗位列表 / 分类树 / 知识点树，避免页面间重复请求。
 * 「岗位是数据不是代码」（01 §2）：灰态判定 = status !== 1。
 */
import { defineStore } from 'pinia'
import * as bankApi from '@/api/bank'
import type { CategoryVO, KnowledgeNodeVO, PositionVO } from '@/api/types'

const CURRENT_KEY = 'v2-position'
export const DEFAULT_POSITION = 'java'

const categoryInflight = new Map<string, Promise<CategoryVO[]>>()
const treeInflight = new Map<string, Promise<KnowledgeNodeVO[]>>()

function readCurrentCode(): string {
  try {
    return localStorage.getItem(CURRENT_KEY) || DEFAULT_POSITION
  } catch {
    return DEFAULT_POSITION
  }
}

interface PositionState {
  positions: PositionVO[]
  /** 当前选中岗位 code */
  currentCode: string
  /** 分类缓存：positionCode → 分类列表 */
  categoryCache: Record<string, CategoryVO[]>
  /** 知识点树缓存：${positionCode}:${categorySlug} → 该分类知识树 */
  treeCache: Record<string, KnowledgeNodeVO[]>
  loadingPositions: boolean
}

export const usePositionStore = defineStore('position', {
  state: (): PositionState => ({
    positions: [],
    currentCode: readCurrentCode(),
    categoryCache: {},
    treeCache: {},
    loadingPositions: false,
  }),

  getters: {
    /** 当前岗位对象（未加载时按 code 兜底 null） */
    current(s): PositionVO | null {
      return s.positions.find((p) => p.code === s.currentCode) ?? null
    },
    /** 灰态岗位（建设中：status=0 预留岗位） */
    reservedPositions(s): PositionVO[] {
      return s.positions.filter((p) => p.status !== 1)
    },
    availablePositions(s): PositionVO[] {
      return s.positions.filter((p) => p.status === 1)
    },
    /** 岗位是否灰态（供切换器渲染禁用项） */
    isReserved: (s) => (code: string): boolean => {
      const p = s.positions.find((x) => x.code === code)
      return p ? p.status !== 1 : false
    },
    categories(s): CategoryVO[] {
      return s.categoryCache[s.currentCode] ?? []
    },
  },

  actions: {
    persistCurrent(): void {
      try {
        localStorage.setItem(CURRENT_KEY, this.currentCode)
      } catch {
        /* 忽略 */
      }
    },

    /** 拉取岗位列表（幂等：已有数据且非强制时跳过） */
    async fetchPositions(force = false): Promise<PositionVO[]> {
      if (!force && this.positions.length) return this.positions
      this.loadingPositions = true
      try {
        this.positions = await bankApi.listPositions()
        // 持久化的岗位不存在/灰态时回退 java（灰态不可作为当前岗位）
        const cur = this.positions.find((p) => p.code === this.currentCode)
        if (!cur || cur.status !== 1) {
          const fallback = this.positions.find((p) => p.code === DEFAULT_POSITION && p.status === 1)
          if (fallback) this.switchTo(fallback.code)
        }
        return this.positions
      } finally {
        this.loadingPositions = false
      }
    },

    /** 切换当前岗位（灰态岗位拒绝切换） */
    switchTo(code: string): void {
      if (this.isReserved(code) && this.positions.length) return
      if (this.currentCode === code) return
      this.currentCode = code
      this.persistCurrent()
    },

    /** 分类列表（按岗位缓存；空数组同样命中） */
    async fetchCategories(code?: string, force = false): Promise<CategoryVO[]> {
      const pos = code ?? this.currentCode
      if (!force && this.categoryCache[pos] !== undefined) return this.categoryCache[pos]
      if (!force && categoryInflight.has(pos)) return categoryInflight.get(pos)!
      const p = bankApi.listCategories(pos)
        .then((list) => {
          this.categoryCache = { ...this.categoryCache, [pos]: list }
          return list
        })
        .finally(() => {
          categoryInflight.delete(pos)
        })
      categoryInflight.set(pos, p)
      return p
    },

    /** 知识点树（按 岗位 + 分类 缓存，B3 category 必填） */
    async fetchTree(code?: string, category?: string, force = false): Promise<KnowledgeNodeVO[]> {
      const pos = code ?? this.currentCode
      if (!pos || !category) return []
      const key = `${pos}:${category}`
      if (!force && this.treeCache[key] !== undefined) return this.treeCache[key]
      if (!force && treeInflight.has(key)) return treeInflight.get(key)!
      const p = bankApi.knowledgeTree(pos, category)
        .then((tree) => {
          this.treeCache = { ...this.treeCache, [key]: tree }
          return tree
        })
        .finally(() => {
          treeInflight.delete(key)
        })
      treeInflight.set(key, p)
      return p
    },

    /** 失效分类缓存（code 为空时清空全部） */
    invalidateCategories(code?: string): void {
      if (code) {
        const next = { ...this.categoryCache }
        delete next[code]
        this.categoryCache = next
        this.invalidateTree(code)
      } else {
        this.categoryCache = {}
        this.treeCache = {}
      }
    },

    /** 失效知识点树缓存（可按岗位或 岗位+分类 精确失效） */
    invalidateTree(code?: string, category?: string): void {
      const next = { ...this.treeCache }
      if (code && category) {
        delete next[`${code}:${category}`]
      } else if (code) {
        for (const k of Object.keys(next)) if (k.startsWith(`${code}:`)) delete next[k]
      } else {
        this.treeCache = {}
        return
      }
      this.treeCache = next
    },
  },
})
