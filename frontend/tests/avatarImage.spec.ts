/**
 * 头像选图纯函数单测：文件校验、文件头尺寸解析（先读尺寸再解码）、裁剪数学（等比正方形、约束）
 */
import { describe, expect, it } from 'vitest'
import {
  AVATAR_MAX_BYTES,
  baseScale,
  clampTransform,
  displaySize,
  parseImageDimensions,
  readImageDimensions,
  sourceRect,
  validateAvatarFile,
  validateImageSize,
} from '@/utils/avatarImage'

function jpegBytes(width: number, height: number): Uint8Array {
  // SOF0 段：FF C0 [len=17] [precision=08] [height:2] [width:2] [comps=03]…（补足 ≥24 字节便于头解析）
  return new Uint8Array([
    0xff, 0xd8,
    0xff, 0xc0, 0x00, 0x11, 0x08,
    (height >> 8) & 0xff, height & 0xff,
    (width >> 8) & 0xff, width & 0xff,
    0x03, 0x01, 0x22, 0x00, 0x02, 0x11, 0x01, 0x03, 0x11, 0x01,
    0xff, 0xda, 0x00, 0x0c, 0x03, 0x01, 0x00, 0x02, 0x11, 0x03, 0x11, 0x00, 0x3f, 0x00, // SOS 头
    0x00, 0x00, 0x00, 0x00,
    0xff, 0xd9,
  ])
}

function pngBytes(width: number, height: number): Uint8Array {
  const bytes = new Uint8Array(33)
  bytes.set([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a], 0)
  const view = new DataView(bytes.buffer)
  view.setUint32(16, width) // IHDR 宽（大端）
  view.setUint32(20, height) // IHDR 高
  return bytes
}

describe('validateAvatarFile（AV02 前置）', () => {
  it('JPG / PNG 通过', () => {
    expect(validateAvatarFile({ type: 'image/jpeg', size: 1000 })).toBeNull()
    expect(validateAvatarFile({ type: 'image/png', size: 1000 })).toBeNull()
    expect(validateAvatarFile({ type: '', name: 'a.jpg', size: 1000 })).toBeNull()
  })

  it('GIF / 其他类型拒绝', () => {
    expect(validateAvatarFile({ type: 'image/gif', size: 1000 })).toContain('JPG 或 PNG')
    expect(validateAvatarFile({ type: '', name: 'a.webp', size: 1000 })).toContain('JPG 或 PNG')
  })

  it('超过 5 MiB 拒绝', () => {
    expect(validateAvatarFile({ type: 'image/jpeg', size: AVATAR_MAX_BYTES + 1 })).toContain('5 MB')
    expect(validateAvatarFile({ type: 'image/jpeg', size: AVATAR_MAX_BYTES })).toBeNull()
  })

  it('空文件拒绝', () => {
    expect(validateAvatarFile({ type: 'image/jpeg', size: 0 })).toContain('为空')
  })
})

describe('validateImageSize（限制解码像素）', () => {
  it('异常尺寸拒绝', () => {
    expect(validateImageSize(0, 100)).toContain('尺寸异常')
    expect(validateImageSize(Number.NaN, 100)).toContain('尺寸异常')
  })

  it('超单边 / 超像素量拒绝', () => {
    expect(validateImageSize(8193, 10)).toContain('过大')
    expect(validateImageSize(7000, 6000)).toContain('过大') // 42MP > 40MP
  })

  it('常规尺寸通过', () => {
    expect(validateImageSize(320, 320)).toBeNull()
    expect(validateImageSize(8000, 4000)).toBeNull() // 32MP ≤ 40MP
  })
})

describe('parseImageDimensions（文件头，不解码）', () => {
  it('解析 JPEG SOF 尺寸', () => {
    expect(parseImageDimensions(jpegBytes(320, 240))).toEqual({ width: 320, height: 240 })
  })

  it('解析 PNG IHDR 尺寸', () => {
    expect(parseImageDimensions(pngBytes(1024, 768))).toEqual({ width: 1024, height: 768 })
  })

  it('非 PNG/JPEG 头 → null（伪类型拒绝）', () => {
    const gif = new Uint8Array(64)
    gif.set([0x47, 0x49, 0x46, 0x38], 0) // GIF8
    expect(parseImageDimensions(gif)).toBeNull()
    expect(parseImageDimensions(new Uint8Array(16))).toBeNull()
  })

  it('损坏 JPEG 流 → null', () => {
    const broken = new Uint8Array([0xff, 0xd8, 0x00, 0x01, 0x02])
    expect(parseImageDimensions(broken)).toBeNull()
  })
})

describe('readImageDimensions（Blob 入口）', () => {
  it('从 Blob 读取 JPEG 尺寸', async () => {
    const blob = new Blob([jpegBytes(640, 480).slice().buffer as ArrayBuffer], { type: 'image/jpeg' })
    await expect(readImageDimensions(blob)).resolves.toEqual({ width: 640, height: 480 })
  })

  it('无法识别 → null', async () => {
    const blob = new Blob([new Uint8Array(32)], { type: 'image/jpeg' })
    await expect(readImageDimensions(blob)).resolves.toBeNull()
  })
})

describe('裁剪数学（等比正方形输出，禁止拉伸）', () => {
  const vp = { box: 320, naturalWidth: 100, naturalHeight: 200 }

  it('baseScale 为 cover 比例', () => {
    expect(baseScale(vp)).toBe(3.2) // 320/100 > 320/200
  })

  it('zoom=1 时源区域为整宽正方形（sw===sh）', () => {
    const t = { zoom: 1, offsetX: 0, offsetY: 0 }
    const r = sourceRect(vp, t)
    expect(r.sw).toBe(r.sh)
    expect(r.sw).toBeCloseTo(100, 6)
    expect(r.sx).toBeCloseTo(0, 6)
  })

  it('偏移与缩放后源区域仍为正方形（无拉伸）', () => {
    const t = clampTransform(vp, { zoom: 2, offsetX: 120, offsetY: -80 })
    const r = sourceRect(vp, t)
    expect(r.sw).toBeCloseTo(r.sh, 6)
  })

  it('clampTransform：zoom 下限 1、偏移受覆盖约束', () => {
    const t = clampTransform(vp, { zoom: 0.5, offsetX: 9999, offsetY: -9999 })
    expect(t.zoom).toBe(1)
    // zoom=1：宽 100 图放大后恰好覆盖横向（无余量），高 200 图纵向余量 ±160
    expect(t.offsetX).toBe(0)
    expect(t.offsetY).toBe(-160)
  })

  it('displaySize 与 clamp 一致', () => {
    const t = clampTransform(vp, { zoom: 2, offsetX: 0, offsetY: 0 })
    const d = displaySize(vp, t)
    expect(d.width).toBeCloseTo(640, 6)
    expect(d.height).toBeCloseTo(1280, 6)
  })

  it('zoom 上限 8', () => {
    expect(clampTransform(vp, { zoom: 99, offsetX: 0, offsetY: 0 }).zoom).toBe(8)
  })
})
