/**
 * 头像本地选图与裁剪的纯函数部分（供 AvatarCropper 使用，便于单测）
 * - 仅接受 JPG / PNG，本地体积 ≤5 MiB；
 * - 读取尺寸并限制解码像素（超大图拒绝解码，防内存放大）；
 * - 裁剪输出固定 320×320 正方形 JPEG：源区域保持等比（正方形 → 正方形），禁止拉伸。
 */

export const AVATAR_OUTPUT_SIZE = 320
export const AVATAR_MAX_BYTES = 5 * 1024 * 1024
export const AVATAR_ACCEPT = 'image/jpeg,image/png'
/** 单边像素上限 / 总像素上限：超过直接拒绝（读取真实尺寸后再解码） */
export const AVATAR_MAX_SIDE = 8192
export const AVATAR_MAX_PIXELS = 40_000_000

/** 选择文件阶段的前置校验（类型 + 体积） */
export function validateAvatarFile(file: { type?: string; name?: string; size: number }): string | null {
  const type = (file.type || '').toLowerCase()
  const name = (file.name || '').toLowerCase()
  const typeOk = type === 'image/jpeg' || type === 'image/jpg' || type === 'image/png' || (!type && (name.endsWith('.jpg') || name.endsWith('.jpeg') || name.endsWith('.png')))
  if (!typeOk) return '仅支持 JPG 或 PNG 图片'
  if (file.size > AVATAR_MAX_BYTES) return '图片不能超过 5 MB，请压缩后重试'
  if (file.size <= 0) return '图片内容为空，请重新选择'
  return null
}

/* ---------- 文件头尺寸解析：先读尺寸、校验后再解码 ---------- */

const PNG_SIGNATURE = 0x89
const JPEG_SIGNATURE0 = 0xff
const JPEG_SIGNATURE1 = 0xd8

/**
 * 从文件头解析图像自然尺寸（不解码整图）。
 * - PNG：IHDR 宽高（大端，偏移 16/20）；
 * - JPEG：扫描 SOF0~SOF3 / SOFn 段（偏移 +5 高 +7 宽，大端）。
 * @returns null 表示无法识别（非 PNG/JPEG 头）
 */
export function parseImageDimensions(bytes: Uint8Array): { width: number; height: number } | null {
  if (bytes.length < 24) return null
  // PNG
  if (bytes[0] === PNG_SIGNATURE && bytes[1] === 0x50 && bytes[2] === 0x4e && bytes[3] === 0x47) {
    const view = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength)
    return { width: view.getUint32(16), height: view.getUint32(20) }
  }
  // JPEG
  if (bytes[0] === JPEG_SIGNATURE0 && bytes[1] === JPEG_SIGNATURE1) {
    let offset = 2
    while (offset + 9 <= bytes.length) {
      if (bytes[offset] !== JPEG_SIGNATURE0) return null // 标记流损坏
      const marker = bytes[offset + 1]
      // SOF0~SOF3（基线/扩展/渐进）、SOF9~SOF11（算术/无损变体）均携带尺寸
      const isSof = (marker >= 0xc0 && marker <= 0xc3) || (marker >= 0xc5 && marker <= 0xc7) || (marker >= 0xc9 && marker <= 0xcb) || (marker >= 0xcd && marker <= 0xcf)
      if (isSof) {
        if (offset + 9 > bytes.length) return null
        const height = (bytes[offset + 5] << 8) | bytes[offset + 6]
        const width = (bytes[offset + 7] << 8) | bytes[offset + 8]
        return { width, height }
      }
      // 其余段跳过：长度字段（大端）+ 2 字节标记本身；独立标记 RST/TEM 无长度
      if (marker === 0xd8 || (marker >= 0xd0 && marker <= 0xd9) || marker === 0x01) {
        offset += 2
        continue
      }
      const segLen = (bytes[offset + 2] << 8) | bytes[offset + 3]
      if (segLen < 2) return null
      offset += 2 + segLen
    }
    return null
  }
  return null
}

/** Blob → ArrayBuffer（优先原生 arrayBuffer()，jsdom 等环境回退 FileReader） */
async function blobToArrayBuffer(blob: Blob): Promise<ArrayBuffer> {
  if (typeof blob.arrayBuffer === 'function') return blob.arrayBuffer()
  return new Promise<ArrayBuffer>((resolve, reject) => {
    const reader = new FileReader()
    reader.onload = () => resolve(reader.result as ArrayBuffer)
    reader.onerror = () => reject(reader.error ?? new Error('图片读取失败'))
    reader.readAsArrayBuffer(blob)
  })
}

/** 读取文件头并返回尺寸；无法识别返回 null（伪类型交给上层拒绝） */
export async function readImageDimensions(file: Blob): Promise<{ width: number; height: number } | null> {
  const head = new Uint8Array(await blobToArrayBuffer(file.slice(0, 64 * 1024)))
  const dims = parseImageDimensions(head)
  if (dims) return dims
  // JPEG 尺寸段可能超出头部 64KiB（如含大 EXIF）：回退到整文件头扫描
  if (head[0] === JPEG_SIGNATURE0 && head[1] === JPEG_SIGNATURE1) {
    const all = new Uint8Array(await blobToArrayBuffer(file))
    return parseImageDimensions(all)
  }
  return null
}

/** 解码前的尺寸校验（防止超大图整图解码） */
export function validateImageSize(width: number, height: number): string | null {
  if (!Number.isFinite(width) || !Number.isFinite(height) || width <= 0 || height <= 0) return '图片尺寸异常，请更换图片'
  if (width > AVATAR_MAX_SIDE || height > AVATAR_MAX_SIDE) return '图片尺寸过大，请缩小后再上传'
  if (width * height > AVATAR_MAX_PIXELS) return '图片像素量过大，请缩小后再上传'
  return null
}

export interface CropTransform {
  /** 缩放倍率（相对“恰好覆盖输出方形”的基准），≥1 */
  zoom: number
  /** 图像中心相对容器中心的水平偏移（容器像素） */
  offsetX: number
  /** 图像中心相对容器中心的垂直偏移（容器像素） */
  offsetY: number
}

export interface CropViewport {
  /** 容器（输出方形）边长（容器像素） */
  box: number
  /** 图像自然宽高 */
  naturalWidth: number
  naturalHeight: number
}

/** 基准缩放：恰好覆盖容器的 cover 比例 */
export function baseScale(vp: CropViewport): number {
  return Math.max(vp.box / vp.naturalWidth, vp.box / vp.naturalHeight)
}

/** 当前 transform 下的显示尺寸 */
export function displaySize(vp: CropViewport, t: CropTransform): { width: number; height: number } {
  const k = baseScale(vp) * t.zoom
  return { width: vp.naturalWidth * k, height: vp.naturalHeight * k }
}

/**
 * 约束 transform：zoom ≥ 1；偏移限制在「图像仍完整覆盖容器」的范围内（居中兜底）。
 */
export function clampTransform(vp: CropViewport, t: CropTransform): CropTransform {
  const zoom = Math.max(1, Math.min(t.zoom, 8))
  const { width, height } = displaySize(vp, { ...t, zoom })
  const maxX = Math.max(0, (width - vp.box) / 2)
  const maxY = Math.max(0, (height - vp.box) / 2)
  const clamp = (v: number, max: number): number => Math.max(-max, Math.min(max, Number.isFinite(v) ? v : 0))
  return { zoom, offsetX: clamp(t.offsetX, maxX), offsetY: clamp(t.offsetY, maxY) }
}

/** canvas.drawImage 的 9 参源区域（等比正方形，拉伸交由固定输出尺寸保证） */
export function sourceRect(vp: CropViewport, t: CropTransform): { sx: number; sy: number; sw: number; sh: number } {
  const k = baseScale(vp) * t.zoom
  // 容器中心对应的源坐标：图像中心 + 偏移反缩放
  const cx = vp.naturalWidth / 2 - t.offsetX / k
  const cy = vp.naturalHeight / 2 - t.offsetY / k
  const side = vp.box / k
  return {
    sx: cx - side / 2,
    sy: cy - side / 2,
    sw: side,
    sh: side,
  }
}

/** 键盘步进：方向键平移量（容器像素） */
export const ARROW_PAN_STEP = 10
/** 键盘/按钮缩放步进 */
export const ZOOM_STEP = 0.15
export const ZOOM_MIN = 1
export const ZOOM_MAX = 8
