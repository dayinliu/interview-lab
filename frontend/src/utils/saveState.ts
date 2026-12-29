/**
 * 逐题保存状态机（第二批 N01~N03 笔记 / E01~E03 考试共用）
 *
 * 不变量（对齐 Astra 审查第二批修复方案）：
 * 1. 状态按 key（题目 ID）区分：saved / pending / saving / failed，
 *    答题卡与笔记面板据此展示「待保存 / 已保存 / 保存失败」；
 * 2. 同 key 串行：同题同一时刻最多一个在途请求，后到内容排队其后执行，
 *    乱序完成不会用旧内容覆盖新内容；
 * 3. 发起前捕获上下文：run(ctx) 收到的 ctx 是本次尝试的快照（key + 请求序号 token），
 *    guard(ctx) 为假时结果一律不得应用（切题 / 换场次 / 换账号后迟到的响应）；
 * 4. 失败不静默回退：失败显式置 failed 并停在该题，不自动无限重试，
 *    重试只能由用户动作（重试保存）或后续编辑（重新变 pending）触发；
 * 5. flushAll 只补发 pending（尚未尝试保存的最新输入），不自动重试 failed，
 *    手动交卷据此实现「仍有失败或在途时不提交」。
 */

/** 单题保存状态 */
export type SaveStatus = 'saved' | 'pending' | 'saving' | 'failed'

/** 发起一次保存尝试时捕获的上下文快照 */
export interface SaveContext {
  /** 业务主键（题目 ID）——发起瞬间冻结，切题后不随当前页变化 */
  key: number
  /** 全局递增请求序号：仅最新序号的响应可应用（N01 慢请求乱序防线） */
  token: number
}

/** enqueue 收尾状态：saved=干净收尾 / failed=保存失败 / stale=guard 判定上下文已失效 */
export type SaveEndState = 'saved' | 'failed' | 'stale'

/** 保存执行体：读取最新内容并调用 API；抛错视为本次尝试失败 */
export type SaveRunner = (ctx: SaveContext) => Promise<void>

/** 结果应用守卫：返回 false 表示上下文已失效（切题/换场次），本次结果不得应用 */
export type SaveGuard = (ctx: SaveContext) => boolean

/** 失败回调（已过 guard 校验）：视图用于区分 E4101 已交卷冲突与普通失败提示 */
export type SaveErrorHandler = (err: unknown, ctx: SaveContext) => void

export interface EnqueueOptions {
  guard?: SaveGuard
  onError?: SaveErrorHandler
}

export interface FlushReport {
  /** 无 pending / saving / failed 才为 true（手动交卷的唯一放行条件） */
  clean: boolean
  /** 保存失败的题目（升序）——交卷阻断时逐题展示 */
  failed: number[]
  /** 仍在防抖等待或排队中的待保存题目（升序） */
  pending: number[]
  /** 在途请求的题目（升序） */
  saving: number[]
}

export type SaveListener = () => void

export class SaveTracker {
  private readonly statuses = new Map<number, SaveStatus>()
  private readonly chains = new Map<number, Promise<SaveEndState>>()
  private readonly listeners = new Set<SaveListener>()
  private seq = 0
  private generation = 0

  onChange(fn: SaveListener): () => void {
    this.listeners.add(fn)
    return () => {
      this.listeners.delete(fn)
    }
  }

  private emit(): void {
    for (const fn of this.listeners) fn()
  }

  /** 单题状态（未登记的 key 视为已保存） */
  statusOf(key: number): SaveStatus {
    return this.statuses.get(key) ?? 'saved'
  }

  /** 全量快照（供视图同步到响应式渲染） */
  snapshot(): Record<number, SaveStatus> {
    return Object.fromEntries(this.statuses) as Record<number, SaveStatus>
  }

  /** 批量登记初始状态（载入草稿后视为已保存；failed 不由此清除） */
  seed(keys: Iterable<number>, status: SaveStatus = 'saved'): void {
    for (const k of keys) this.statuses.set(k, status)
    this.emit()
  }

  /** 全部清空（切换考试场次时调用） */
  clear(): void {
    this.generation++
    this.statuses.clear()
    this.chains.clear()
    this.emit()
  }

  /** 标记待保存（用户输入变更；failed 状态下继续编辑同样回到 pending） */
  markDirty(key: number): void {
    this.statuses.set(key, 'pending')
    this.emit()
  }

  /** 将 failed 显式改回 pending（「重试保存」入口） */
  markRetry(key: number): void {
    if (this.statuses.get(key) === 'failed') {
      this.statuses.set(key, 'pending')
      this.emit()
    }
  }

  private keysWith(status: SaveStatus): number[] {
    const out: number[] = []
    for (const [k, s] of this.statuses) if (s === status) out.push(k)
    return out.sort((a, b) => a - b)
  }

  pendingKeys(): number[] {
    return this.keysWith('pending')
  }

  failedKeys(): number[] {
    return this.keysWith('failed')
  }

  savingKeys(): number[] {
    return this.keysWith('saving')
  }

  /** 是否存在未保存内容（可选限定 keys；pending/saving/failed 均算） */
  hasUnsaved(keys?: Iterable<number>): boolean {
    if (keys === undefined) {
      for (const s of this.statuses.values()) if (s !== 'saved') return true
      return false
    }
    for (const k of keys) if (this.statusOf(k) !== 'saved') return true
    return false
  }

  /** 当前报告（手动交卷前的放行判定依据） */
  report(): FlushReport {
    return {
      clean: !this.hasUnsaved(),
      failed: this.failedKeys(),
      pending: this.pendingKeys(),
      saving: this.savingKeys(),
    }
  }

  /**
   * 入队一次保存（同 key 与既有链条串行）。
   * Promise 永不 reject（错误经 onError 回调交付），收尾状态为 saved/failed/stale。
   */
  enqueue(key: number, run: SaveRunner, opts?: EnqueueOptions): Promise<SaveEndState> {
    const generation = this.generation
    const prev = this.chains.get(key) ?? Promise.resolve<SaveEndState>('saved')
    const mine = prev
      .then(() => this.pump(generation, key, run, opts))
      .catch((): SaveEndState => 'failed')
    this.chains.set(key, mine)
    void mine.then(
      () => {
        if (this.chains.get(key) === mine) this.chains.delete(key)
      },
      () => {},
    )
    return mine
  }

  /**
   * 泵：循环消化同 key 的 pending（期间的新编辑会在下一轮以最新内容保存），
   * 失败置 failed 并停止（不自动重试），guard 拒绝则直接收尾为 stale。
   */
  private async pump(generation: number, key: number, run: SaveRunner, opts?: EnqueueOptions): Promise<SaveEndState> {
    for (;;) {
      if (generation !== this.generation) return 'stale'
      const st = this.statuses.get(key)
      if (st === 'failed') return 'failed'
      if (st !== 'pending') return 'saved'
      const ctx: SaveContext = { key, token: ++this.seq }
      this.statuses.set(key, 'saving')
      this.emit()
      try {
        await run(ctx)
        if (generation !== this.generation) return 'stale'
        if (opts?.guard && !opts.guard(ctx)) {
          // 上下文已失效（切题/换场次）：清理在途标记防止卡死；
          // 期间若有新编辑（pending）则保留 pending 真实状态，由后续队列以最新内容补存
          if (this.statuses.get(key) === 'saving') {
            this.statuses.set(key, 'saved')
            this.emit()
          }
          return 'stale'
        }
        // 成功：仅当期间没有新编辑（状态仍是 saving）才置 saved；有新编辑则循环保存最新内容
        if (this.statuses.get(key) === 'saving') {
          this.statuses.set(key, 'saved')
          this.emit()
        }
        if (this.statuses.get(key) !== 'pending') return 'saved'
      } catch (err) {
        if (generation !== this.generation) return 'stale'
        if (opts?.guard && !opts.guard(ctx)) {
          if (this.statuses.get(key) === 'saving') {
            this.statuses.set(key, 'saved')
            this.emit()
          }
          return 'stale'
        }
        const st2 = this.statuses.get(key)
        // 若在途期间已有更新的编辑（pending），继续下一轮以最新内容尝试保存而非被旧失败吞掉
        if (st2 === 'pending') continue
        if (st2 === 'saving') {
          this.statuses.set(key, 'failed')
          this.emit()
        }
        opts?.onError?.(err, ctx)
        return 'failed'
      }
    }
  }

  /**
   * 排空全部未保存内容（手动交卷 / 弃考 / 离开页面前调用）。
   * - 只补发 pending（触发器由调用方注入，通常为 tracker.enqueue 的视图侧封装）；
   * - 不自动重试 failed（重试必须由用户显式发起，E01：失败时不提交）；
   * - maxRounds 兜底最后一秒连续输入，防止无限循环。
   */
  async flushAll(trigger: (key: number) => void, maxRounds = 4): Promise<FlushReport> {
    const generation = this.generation
    for (let round = 0; round < maxRounds; round++) {
      const toRun = this.pendingKeys()
      if (!toRun.length && this.chains.size === 0) break
      for (const k of toRun) trigger(k)
      await Promise.all(Array.from(this.chains.values()))
      if (generation !== this.generation) return this.report()
    }
    await Promise.all(Array.from(this.chains.values()))
    return this.report()
  }
}

/**
 * 递增请求序号守卫：读取类请求（笔记加载等）仅允许最新序号应用响应，
 * 迟到的旧响应一律丢弃（N01 A→B→A 延迟第一个 A 请求场景）。
 */
export function createRequestSequence(): { next(): number; isCurrent(n: number): boolean } {
  let seq = 0
  return {
    next: () => ++seq,
    isCurrent: (n: number) => n === seq,
  }
}
