/**
 * saveState.ts 单测：逐题保存状态机（第二批 N01~N03 / E01~E03 共用不变量）
 * - 状态区分：saved / pending / saving / failed（答题卡与笔记徽标依据）
 * - 同 key 串行 + 期间新编辑以最新内容补存（不会旧覆盖新）
 * - 失败显式 failed、不自动重试；重试显式发起
 * - flushAll 只补发 pending、不重试 failed（手动交卷阻断依据）
 * - guard：上下文失效的响应不得应用（stale）
 * - createRequestSequence：读取请求仅最新序号可应用（N01）
 */
import { describe, expect, it, vi } from 'vitest'
import { SaveTracker, createRequestSequence } from '@/utils/saveState'
import type { SaveContext } from '@/utils/saveState'

/** 手动驱动微任务队列（pump 的 await 链全部落地） */
const drain = (): Promise<void> => new Promise((r) => setTimeout(r, 0))

describe('SaveTracker 状态机基础', () => {
  it('未登记 key 视为已保存；markDirty 置 pending；保存成功回 saved', async () => {
    const t = new SaveTracker()
    expect(t.statusOf(1)).toBe('saved')
    t.markDirty(1)
    expect(t.statusOf(1)).toBe('pending')
    let calls = 0
    await t.enqueue(1, async () => {
      calls++
    })
    expect(calls).toBe(1)
    expect(t.statusOf(1)).toBe('saved')
    expect(t.report().clean).toBe(true)
  })

  it('saving 期间状态可见（答题卡「在途」），收尾后清除', async () => {
    const t = new SaveTracker()
    t.markDirty(7)
    let release!: () => void
    const gate = new Promise<void>((r) => {
      release = r
    })
    const p = t.enqueue(7, async () => {
      await gate
    })
    await drain()
    expect(t.statusOf(7)).toBe('saving')
    expect(t.savingKeys()).toEqual([7])
    release()
    await p
    expect(t.statusOf(7)).toBe('saved')
  })

  it('seed 批量登记初始状态；clear 全清', () => {
    const t = new SaveTracker()
    t.seed([1, 2, 3])
    expect(t.statusOf(2)).toBe('saved')
    t.markDirty(2)
    t.clear()
    expect(t.statusOf(2)).toBe('saved')
    expect(t.hasUnsaved()).toBe(false)
  })
})

describe('SaveTracker 同 key 串行与最新内容（N01/E01 不变量）', () => {
  it('同 key 永不并发：重试链上第二个请求等待第一个完成后才开始', async () => {
    const t = new SaveTracker()
    const order: string[] = []
    let release1!: () => void
    const gate = new Promise<void>((r) => {
      release1 = r
    })
    let fail1 = true
    t.markDirty(1)
    const p1 = t.enqueue(1, async () => {
      order.push('first-start')
      await gate
      order.push('first-end')
      if (fail1) throw new Error('down')
    })
    await drain()
    expect(order).toEqual(['first-start'])
    release1()
    await p1 // 第一个失败收尾（显式 failed）
    expect(order).toEqual(['first-start', 'first-end'])
    expect(t.statusOf(1)).toBe('failed')
    t.markRetry(1) // 显式重试 → pending
    const p2 = t.enqueue(1, async () => {
      order.push('second')
    })
    await p2
    expect(order).toEqual(['first-start', 'first-end', 'second'])
    expect(t.statusOf(1)).toBe('saved')
  })

  it('同 key 永不并发：任意时刻最多一个 run 在执行', async () => {
    const t = new SaveTracker()
    let active = 0
    let maxActive = 0
    let attempts = 0
    const run = async (): Promise<void> => {
      active++
      maxActive = Math.max(maxActive, active)
      await new Promise((r) => setTimeout(r, 2))
      active--
      attempts++
      if (attempts === 1) throw new Error('first attempt fails')
    }
    t.markDirty(1)
    const p1 = t.enqueue(1, run)
    await p1
    t.markRetry(1)
    await t.enqueue(1, run)
    t.markRetry(1)
    await t.enqueue(1, run)
    expect(maxActive).toBe(1)
  })

  it('在途期间新编辑（markDirty）：pending 不被成功结果覆盖，泵自动循环以最新内容补存', async () => {
    const t = new SaveTracker()
    const sent: string[] = []
    const content = new Map<number, string>([[1, 'v1']])
    let release!: () => void
    const gate = new Promise<void>((r) => {
      release = r
    })
    t.markDirty(1)
    const p = t.enqueue(1, async () => {
      sent.push(content.get(1) ?? '') // 内容在尝试开始时读取（贴近暂存函数语义）
      await gate
    })
    await drain()
    // 在途时用户继续输入：pending 必须不能被第一轮成功结果覆盖掉
    content.set(1, 'v2')
    t.markDirty(1)
    release()
    await p
    // 泵自动循环第二轮，以执行时读到的最新内容补存，最终干净收尾
    expect(sent).toEqual(['v1', 'v2'])
    expect(t.statusOf(1)).toBe('saved')
  })

  it('在途期间新编辑经 flushAll 补存：content 读取发生在执行时（最新值）', async () => {
    const t = new SaveTracker()
    const content = new Map<number, string>()
    const sent: string[] = []
    const run = async (ctx: SaveContext): Promise<void> => {
      sent.push(content.get(ctx.key) ?? '')
    }
    content.set(5, 'v1')
    t.markDirty(5)
    const first = t.enqueue(5, run)
    await drain()
    content.set(5, 'v2') // 在途时改内容
    t.markDirty(5)
    await first
    const report = await t.flushAll((k) => void t.enqueue(k, run))
    expect(sent).toEqual(['v1', 'v2'])
    expect(report.clean).toBe(true)
  })
})

describe('SaveTracker 失败语义（E01：失败显式可见、不静默覆盖）', () => {
  it('保存失败置 failed，调用 onError；不自动重试', async () => {
    const t = new SaveTracker()
    const onError = vi.fn()
    let calls = 0
    t.markDirty(2)
    const end = await t.enqueue(
      2,
      async () => {
        calls++
        throw new Error('network down')
      },
      { onError },
    )
    expect(end).toBe('failed')
    expect(calls).toBe(1)
    expect(t.statusOf(2)).toBe('failed')
    expect(t.failedKeys()).toEqual([2])
    expect(onError).toHaveBeenCalledTimes(1)
    expect(t.report().clean).toBe(false)
  })

  it('markRetry 后再次 enqueue 可重试成功（E01 恢复网络后重试）', async () => {
    const t = new SaveTracker()
    let fail = true
    t.markDirty(3)
    await t.enqueue(3, async () => {
      if (fail) throw new Error('down')
    })
    expect(t.statusOf(3)).toBe('failed')
    t.markRetry(3)
    expect(t.statusOf(3)).toBe('pending')
    fail = false
    const end = await t.enqueue(3, async () => {})
    expect(end).toBe('saved')
    expect(t.statusOf(3)).toBe('saved')
  })

  it('failed 状态下继续编辑回到 pending（最新输入待保存）', async () => {
    const t = new SaveTracker()
    t.markDirty(4)
    await t.enqueue(4, async () => {
      throw new Error('down')
    })
    expect(t.statusOf(4)).toBe('failed')
    t.markDirty(4)
    expect(t.statusOf(4)).toBe('pending')
  })
})

describe('SaveTracker guard（切题/换场次后迟到响应不得应用）', () => {
  it('guard=false：run 已执行（服务端副作用存在）收尾 stale，且在途标记被清理（无新编辑→saved）', async () => {
    const t = new SaveTracker()
    t.markDirty(1)
    let guardCalls = 0
    const end = await t.enqueue(
      1,
      async () => {},
      {
        guard: () => {
          guardCalls++
          return false // 响应返回时用户已切题
        },
      },
    )
    expect(end).toBe('stale')
    expect(guardCalls).toBe(1)
    // 无新编辑：内容已落库，saving 标记不得卡死（否则徽标永远「保存中」）
    expect(t.statusOf(1)).toBe('saved')
  })

  it('guard=false 且请求失败：返回 stale 且不污染为 failed（RA-2）', async () => {
    const t = new SaveTracker()
    t.markDirty(1)
    let onErrCalled = 0
    const end = await t.enqueue(
      1,
      async () => {
        throw new Error('network error')
      },
      {
        guard: () => false,
        onError: () => {
          onErrCalled++
        },
      },
    )
    expect(end).toBe('stale')
    expect(t.statusOf(1)).toBe('saved')
    expect(onErrCalled).toBe(0)
  })

  it('在途请求失败前已有新编辑：泵继续以最新内容重试而非吞掉编辑（RA-2）', async () => {
    const t = new SaveTracker()
    const attempts: string[] = []
    let latest = 'v1'
    let rejectFirst!: (e: Error) => void
    t.markDirty(1)
    const p = t.enqueue(1, async () => {
      const snap = latest
      attempts.push(snap)
      if (attempts.length === 1) {
        await new Promise<void>((_, rej) => {
          rejectFirst = rej
        })
      }
    })
    await drain()
    latest = 'v2'
    t.markDirty(1)
    rejectFirst(new Error('transient'))
    const end = await p
    expect(end).toBe('saved')
    expect(attempts).toEqual(['v1', 'v2'])
    expect(t.statusOf(1)).toBe('saved')
  })

  it('guard=false 且在途期间有新编辑：泵以最新内容补存（guard 仅拦 UI 应用），状态不卡死（N01）', async () => {
    const t = new SaveTracker()
    const sent: string[] = []
    const content = new Map<number, string>([[1, 'v1']])
    let release!: () => void
    const gate = new Promise<void>((r) => {
      release = r
    })
    t.markDirty(1)
    const p1 = t.enqueue(
      1,
      async () => {
        sent.push(content.get(1) ?? '') // 内容在尝试开始时读取
        await gate
      },
      { guard: () => false }, // 模拟切题：两次响应均不得应用
    )
    await drain()
    content.set(1, 'v2')
    t.markDirty(1) // 在途期间编辑
    release()
    const end1 = await p1
    expect(end1).toBe('stale')
    // 上下文失效：泵停在 stale，但编辑保持 pending 真实状态（未丢失、未被假 saved 覆盖）
    expect(t.statusOf(1)).toBe('pending')
    // 真实视图流程：切题保护对话选择「保存后切换」→ 再次 enqueue 补存最新内容
    const end2 = await t.enqueue(
      1,
      async () => {
        sent.push(content.get(1) ?? '')
      },
      { guard: () => false },
    )
    expect(end2).toBe('stale')
    expect(sent).toEqual(['v1', 'v2']) // 最新内容已发送服务端（guard 仅拦本地 UI 应用）
    expect(t.statusOf(1)).toBe('saved') // 第二次尝试落库且无更新编辑：不卡死
  })

  it('run 抛错且 guard=false：不调用 onError（不弹迟到的错误提示）', async () => {
    const t = new SaveTracker()
    const onError = vi.fn()
    t.markDirty(2)
    const end = await t.enqueue(
      2,
      async () => {
        throw new Error('late failure')
      },
      { guard: () => false, onError },
    )
    expect(end).toBe('stale')
    expect(t.statusOf(2)).toBe('saved')
    expect(onError).not.toHaveBeenCalled()
  })
})

describe('SaveTracker.flushAll（手动交卷前暂存）', () => {
  it('补发全部 pending 并等待排空；报告 clean=true', async () => {
    const t = new SaveTracker()
    const run = async (): Promise<void> => {}
    t.markDirty(1)
    t.markDirty(2)
    t.markDirty(3)
    const trigger = vi.fn((k: number) => void t.enqueue(k, run))
    const report = await t.flushAll(trigger)
    expect(trigger.mock.calls.map((c) => c[0]).sort()).toEqual([1, 2, 3])
    expect(report.clean).toBe(true)
    expect(report.failed).toEqual([])
    expect(report.pending).toEqual([])
  })

  it('不自动重试 failed（重试必须显式）；报告携带失败题号（E01 阻断依据）', async () => {
    const t = new SaveTracker()
    const failing = new Set<number>([2])
    const run = async (ctx: SaveContext): Promise<void> => {
      if (failing.has(ctx.key)) throw new Error('down')
    }
    t.markDirty(1)
    t.markDirty(2)
    const report = await t.flushAll((k) => void t.enqueue(k, run))
    expect(report.clean).toBe(false)
    expect(report.failed).toEqual([2])
    // 再次 flushAll：failed 不补发（不产生新的尝试）
    const trigger = vi.fn((k: number) => void t.enqueue(k, run))
    const report2 = await t.flushAll(trigger)
    expect(trigger).not.toHaveBeenCalled()
    expect(report2.failed).toEqual([2])
  })

  it('排空期间新 pending 被下一轮补发（最后一秒输入）', async () => {
    const t = new SaveTracker()
    const saved: number[] = []
    const run = async (ctx: SaveContext): Promise<void> => {
      saved.push(ctx.key)
    }
    t.markDirty(1)
    // 第一轮 trigger 时追加一个新 pending（模拟最后一秒输入）
    const trigger = (k: number): void => {
      void t.enqueue(k, run)
      if (k === 1 && !t.hasUnsaved([9])) t.markDirty(9)
    }
    const report = await t.flushAll(trigger)
    expect(saved.sort()).toEqual([1, 9])
    expect(report.clean).toBe(true)
  })

  it('maxRounds 兜底：持续产生 pending 不会无限循环', async () => {
    const t = new SaveTracker()
    let rounds = 0
    const trigger = (k: number): void => {
      void t.enqueue(k, async () => {})
      rounds++
      if (rounds < 100) t.markDirty(k) // 永远改
    }
    await t.flushAll(trigger, 3)
    expect(rounds).toBeLessThan(10)
  })
})

describe('SaveTracker.onChange / snapshot', () => {
  it('状态变化触发监听（视图同步渲染依据）', async () => {
    const t = new SaveTracker()
    const seen: string[] = []
    t.onChange(() => seen.push(t.statusOf(1)))
    t.markDirty(1)
    await t.enqueue(1, async () => {})
    expect(seen[0]).toBe('pending')
    expect(seen[seen.length - 1]).toBe('saved')
    expect(t.snapshot()[1]).toBe('saved')
  })

  it('onChange 返回退订函数', () => {
    const t = new SaveTracker()
    const fn = vi.fn()
    const off = t.onChange(fn)
    off()
    t.markDirty(1)
    expect(fn).not.toHaveBeenCalled()
  })
})

describe('createRequestSequence（N01 慢请求乱序防线）', () => {
  it('仅最新序号可应用：A→B→A 延迟第一个 A 请求场景', () => {
    const seq = createRequestSequence()
    const a1 = seq.next() // 请求 A（1）
    const b = seq.next() // 请求 B（2）
    const a2 = seq.next() // 回到 A 的新请求（3）
    expect(seq.isCurrent(a1)).toBe(false) // 迟到的 A（1）不得应用
    expect(seq.isCurrent(b)).toBe(false) // 迟到的 B（2）不得应用
    expect(seq.isCurrent(a2)).toBe(true) // 最新请求可应用
  })

  it('新请求发出后旧请求立即失效', () => {
    const seq = createRequestSequence()
    const s1 = seq.next()
    expect(seq.isCurrent(s1)).toBe(true)
    seq.next()
    expect(seq.isCurrent(s1)).toBe(false)
  })
})

describe('切换场次时隔离同题的请求', () => {
  it.each([true, false])('上一场迟到的成功或失败不改写新场次，失败=%s', async (failed) => {
    const t = new SaveTracker()
    let release!: () => void
    const gate = new Promise<void>((resolve) => { release = resolve })
    let calls = 0
    t.markDirty(1)
    const old = t.enqueue(1, async () => {
      await gate
      if (failed) throw new Error('上一场请求失败')
    })
    const queued = t.enqueue(1, async () => { calls++ })
    await drain()
    t.clear()
    t.markDirty(1)
    release()
    expect(await old).toBe('stale')
    expect(await queued).toBe('stale')
    expect(calls).toBe(0)
    expect(t.statusOf(1)).toBe('pending')
  })

  it('失败后失焦及跳题不得隐式重试', async () => {
    const t = new SaveTracker()
    t.markDirty(2)
    await t.enqueue(2, async () => { throw new Error('offline') })
    let calls = 0
    expect(await t.enqueue(2, async () => { calls++ })).toBe('failed')
    expect(calls).toBe(0)
  })
})
