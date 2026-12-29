<script setup lang="ts">
/**
 * 头像裁剪上传对话框
 * - 本地选图（JPG/PNG ≤5 MiB）→ 文件头读尺寸并限制解码像素（先读尺寸再解码）→ 圆形遮罩裁剪
 *   （拖动定位 + 滚轮/滑杆缩放 + 方向键/± 键盘替代）→ canvas 等比导出 320×320 JPEG（禁止拉伸）→ 上传；
 * - 取消 / 关闭无写入并释放临时 URL；上传失败保留原头像，可换图或重试；
 * - 图片内容不进 localStorage / 日志。
 */
import { computed, onBeforeUnmount, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { Plus, Refresh, ZoomIn, ZoomOut } from '@element-plus/icons-vue'
import { uploadAvatar } from '@/api/user'
import type { UserInfo } from '@/api/types'
import { useAuthStore } from '@/stores/auth'
import {
  ARROW_PAN_STEP,
  AVATAR_ACCEPT,
  AVATAR_OUTPUT_SIZE,
  ZOOM_MAX,
  ZOOM_MIN,
  ZOOM_STEP,
  clampTransform,
  displaySize,
  sourceRect,
  validateAvatarFile,
  validateImageSize,
  readImageDimensions,
  type CropTransform,
} from '@/utils/avatarImage'

const props = defineProps<{ modelValue: boolean }>()
const emit = defineEmits<{
  (e: 'update:modelValue', v: boolean): void
  /** 上传成功，携带服务端返回的最新 MeVO */
  (e: 'uploaded', me: UserInfo): void
}>()

const auth = useAuthStore()

const visible = computed({
  get: () => props.modelValue,
  set: (v: boolean) => emit('update:modelValue', v),
})

type Stage = 'pick' | 'crop'
const stage = ref<Stage>('pick')
const uploading = ref(false)
/** 行内错误（选择/解码/上传失败原因；不展示裸错误码） */
const errorText = ref('')

const fileInput = ref<HTMLInputElement | null>(null)
const cropBox = ref<HTMLDivElement | null>(null)

/** 图片显示模型：objectURL + 自然尺寸；容器像素（正方形）由渲染后实测 */
const objectUrl = ref('')
const img = new Image()
const imgLoaded = ref(false)
let selection = 0
const boxPx = ref(320)
const transform = reactive<CropTransform>({ zoom: 1, offsetX: 0, offsetY: 0 })

const viewport = computed(() => ({
  box: boxPx.value,
  naturalWidth: imgLoaded.value ? img.naturalWidth : 1,
  naturalHeight: imgLoaded.value ? img.naturalHeight : 1,
}))
const shown = computed(() => displaySize(viewport.value, transform))
const zoomPercent = computed({
  get: () => Math.round(transform.zoom * 100),
  set: (v: number) => applyZoom(v / 100),
})

/* ---------- 选择文件 ---------- */

function openPicker(): void {
  errorText.value = ''
  if (fileInput.value) fileInput.value.value = '' // 允许重复选择同一文件
  fileInput.value?.click()
}

async function onFileChange(ev: Event): Promise<void> {
  const input = ev.target as HTMLInputElement
  const file = input.files?.[0]
  if (!file) return
  releaseObjectUrl()
  const request = selection
  errorText.value = ''
  const pre = validateAvatarFile(file)
  if (pre) {
    errorText.value = pre
    return
  }
  // 先读尺寸（解析文件头，不整图解码），超限直接拒绝
  let dims: { width: number; height: number } | null = null
  try {
    dims = await readImageDimensions(file)
  } catch {
    dims = null
  }
  if (request !== selection || !visible.value) return
  if (!dims) {
    errorText.value = '无法识别的图片格式，请选择 JPG 或 PNG 图片'
    return
  }
  const sizeErr = validateImageSize(dims.width, dims.height)
  if (sizeErr) {
    errorText.value = sizeErr
    return
  }
  // 校验通过后才解码显示
  const url = URL.createObjectURL(file)
  objectUrl.value = url
  img.onerror = () => {
    if (request !== selection) return
    errorText.value = '图片无法解码，请更换图片'
    if (objectUrl.value === url) releaseObjectUrl()
  }
  img.onload = () => {
    if (request !== selection) return
    imgLoaded.value = true
    Object.assign(transform, clampTransform(viewport.value, { zoom: 1, offsetX: 0, offsetY: 0 }))
    stage.value = 'crop'
    requestAnimationFrame(measureBox)
  }
  img.src = url
}

function releaseObjectUrl(): void {
  selection++
  img.onload = img.onerror = null
  img.removeAttribute('src')
  if (objectUrl.value) {
    URL.revokeObjectURL(objectUrl.value)
    objectUrl.value = ''
  }
  imgLoaded.value = false
}

/* ---------- 裁剪交互 ---------- */

function measureBox(): void {
  const el = cropBox.value
  if (!el) return
  const rect = el.getBoundingClientRect()
  const size = Math.round(Math.min(rect.width || 0, rect.height || 0))
  if (size > 0 && size !== boxPx.value) {
    boxPx.value = size
    Object.assign(transform, clampTransform(viewport.value, transform))
  }
}

/** 拖动平移（指针 / 触屏） */
let dragging = false
let lastX = 0
let lastY = 0

function onPointerDown(ev: PointerEvent): void {
  if (!imgLoaded.value) return
  dragging = true
  lastX = ev.clientX
  lastY = ev.clientY
  ;(ev.currentTarget as HTMLElement).setPointerCapture(ev.pointerId)
}

function onPointerMove(ev: PointerEvent): void {
  if (!dragging) return
  const dx = ev.clientX - lastX
  const dy = ev.clientY - lastY
  lastX = ev.clientX
  lastY = ev.clientY
  Object.assign(transform, clampTransform(viewport.value, { ...transform, offsetX: transform.offsetX + dx, offsetY: transform.offsetY + dy }))
}

function onPointerUp(ev: PointerEvent): void {
  dragging = false
  ;(ev.currentTarget as HTMLElement).releasePointerCapture?.(ev.pointerId)
}

/** 滚轮 / 滑杆缩放：等比缩放并重新约束偏移（向容器中心收敛） */
function applyZoom(next: number): void {
  if (!imgLoaded.value) return
  const clamped = Math.max(ZOOM_MIN, Math.min(ZOOM_MAX, next))
  Object.assign(transform, clampTransform(viewport.value, { ...transform, zoom: clamped }))
}

function onWheel(ev: WheelEvent): void {
  if (!imgLoaded.value) return
  ev.preventDefault()
  applyZoom(transform.zoom + (ev.deltaY < 0 ? ZOOM_STEP : -ZOOM_STEP))
}

/** 键盘替代：方向键平移，+/-（=/_）缩放（容器可聚焦） */
function onKeydown(ev: KeyboardEvent): void {
  if (!imgLoaded.value) return
  const step = ARROW_PAN_STEP
  const pans: Record<string, [number, number]> = { ArrowLeft: [-step, 0], ArrowRight: [step, 0], ArrowUp: [0, -step], ArrowDown: [0, step] }
  if (pans[ev.key]) {
    ev.preventDefault()
    const [dx, dy] = pans[ev.key]
    Object.assign(transform, clampTransform(viewport.value, { ...transform, offsetX: transform.offsetX + dx, offsetY: transform.offsetY + dy }))
  } else if (ev.key === '+' || ev.key === '=') {
    ev.preventDefault()
    applyZoom(transform.zoom + ZOOM_STEP)
  } else if (ev.key === '-' || ev.key === '_') {
    ev.preventDefault()
    applyZoom(transform.zoom - ZOOM_STEP)
  }
}

/* ---------- 导出与上传 ---------- */

function exportSquareJpeg(): Promise<Blob> {
  const canvas = document.createElement('canvas')
  canvas.width = AVATAR_OUTPUT_SIZE
  canvas.height = AVATAR_OUTPUT_SIZE
  const ctx = canvas.getContext('2d')
  if (!ctx) return Promise.reject(new Error('canvas 不可用'))
  // 源区域为等比正方形 → 输出 320×320 固定尺寸，无拉伸
  const { sx, sy, sw, sh } = sourceRect(viewport.value, transform)
  ctx.fillStyle = '#ffffff'
  ctx.fillRect(0, 0, AVATAR_OUTPUT_SIZE, AVATAR_OUTPUT_SIZE)
  ctx.drawImage(img, sx, sy, sw, sh, 0, 0, AVATAR_OUTPUT_SIZE, AVATAR_OUTPUT_SIZE)
  return new Promise((resolve, reject) => {
    canvas.toBlob(
      (blob) => {
        if (blob && blob.size > 0) resolve(blob)
        else reject(new Error('导出失败'))
      },
      'image/jpeg',
      0.92,
    )
  })
}

async function confirmUpload(): Promise<void> {
  if (!imgLoaded.value || uploading.value) return
  uploading.value = true
  errorText.value = ''
  try {
    const gen = auth.sessionGen
    const blob = await exportSquareJpeg()
    if (gen !== auth.sessionGen) return
    const file = new File([blob], 'avatar.jpg', { type: 'image/jpeg' })
    const me = await uploadAvatar(file, { silent: true })
    if (gen !== auth.sessionGen) return
    await auth.applyMeUpdate(me)
    ElMessage.success('头像已更新')
    emit('uploaded', me)
    close()
  } catch {
    // 保留裁剪现场可重试；原头像不受影响（成功才写 store）
    errorText.value = '上传失败，请检查网络后重试'
  } finally {
    uploading.value = false
  }
}

function close(): void {
  visible.value = false
}

watch(
  () => props.modelValue,
  (open) => {
    if (open) {
      // 打开：回到选择阶段并清理上次现场
      stage.value = 'pick'
      errorText.value = ''
      releaseObjectUrl()
      transform.zoom = 1
      transform.offsetX = 0
      transform.offsetY = 0
    } else {
      // 取消 / 关闭：无写入，释放临时资源
      releaseObjectUrl()
    }
  },
)

onBeforeUnmount(releaseObjectUrl)
</script>

<template>
  <el-dialog
    v-model="visible"
    title="更换头像"
    width="min(460px, 94vw)"
    :close-on-click-modal="false"
    :close-on-press-escape="!uploading"
    :show-close="!uploading"
    append-to-body
  >
    <div class="cropper-body">
      <!-- 选择阶段 -->
      <div v-if="stage === 'pick'" class="pick-stage">
        <div class="pick-circle" aria-hidden="true">
          <el-icon :size="34"><Plus /></el-icon>
        </div>
        <p class="small muted pick-tip">选择 JPG 或 PNG 图片（本地不超过 5 MB），下一步可拖动与缩放调整裁剪范围。</p>
        <el-button type="primary" @click="openPicker">选择图片</el-button>
        <input
          ref="fileInput"
          class="visually-hidden"
          type="file"
          :accept="AVATAR_ACCEPT"
          aria-label="选择本地图片"
          @change="onFileChange"
        />
      </div>

      <!-- 裁剪阶段 -->
      <div v-else class="crop-stage">
        <div
          ref="cropBox"
          class="crop-box"
          role="application"
          aria-label="头像裁剪区域：拖动调整位置，滚轮或滑杆缩放，方向键微调"
          tabindex="0"
          @pointerdown="onPointerDown"
          @pointermove="onPointerMove"
          @pointerup="onPointerUp"
          @pointercancel="onPointerUp"
          @wheel="onWheel"
          @keydown="onKeydown"
        >
          <img
            class="crop-img"
            :src="objectUrl"
            alt="待裁剪图片"
            draggable="false"
            :style="{
              width: `${shown.width}px`,
              height: `${shown.height}px`,
              left: `calc(50% + ${transform.offsetX}px)`,
              top: `calc(50% + ${transform.offsetY}px)`,
            }"
          />
          <span class="crop-mask" aria-hidden="true" />
        </div>

        <div class="zoom-row">
          <el-icon class="muted" aria-hidden="true"><ZoomOut /></el-icon>
          <el-slider
            v-model="zoomPercent"
            :min="ZOOM_MIN * 100"
            :max="ZOOM_MAX * 100"
            :step="ZOOM_STEP * 100"
            aria-label="缩放"
            class="zoom-slider"
          />
          <el-icon class="muted" aria-hidden="true"><ZoomIn /></el-icon>
          <span class="tiny muted zoom-val">{{ zoomPercent }}%</span>
        </div>

        <p class="tiny muted center-tip">拖动调整位置 · 滚轮或滑杆缩放 · 方向键微调（± 缩放）</p>
      </div>

      <p v-if="errorText" class="form-error" role="alert">{{ errorText }}</p>
    </div>

    <template #footer>
      <div class="cropper-footer">
        <el-button v-if="stage === 'crop'" text :disabled="uploading" @click="releaseObjectUrl(); stage = 'pick'">
          <el-icon class="btn-ico" aria-hidden="true"><Refresh /></el-icon>换一张
        </el-button>
        <span v-else />
        <div class="footer-right">
          <el-button :disabled="uploading" @click="close">取消</el-button>
          <el-button v-if="stage === 'crop'" type="primary" :loading="uploading" @click="confirmUpload">确定上传</el-button>
        </div>
      </div>
    </template>
  </el-dialog>
</template>

<style scoped>
.cropper-body {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: var(--v2-space-4);
}
.pick-stage {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: var(--v2-space-4);
  padding: var(--v2-space-6) 0;
}
.pick-circle {
  width: 96px;
  height: 96px;
  border-radius: var(--v2-radius-full);
  border: 1px dashed var(--v2-border-1);
  background: var(--v2-bg-sunken);
  color: var(--v2-text-3);
  display: grid;
  place-items: center;
}
.pick-tip {
  text-align: center;
  max-width: 300px;
  margin: 0;
}

.crop-stage {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: var(--v2-space-4);
  width: 100%;
}
.crop-box {
  position: relative;
  width: min(320px, 72vw);
  aspect-ratio: 1 / 1;
  overflow: hidden;
  border-radius: var(--v2-radius-full);
  background: var(--v2-bg-sunken);
  cursor: grab;
  touch-action: none;
  outline: none;
}
.crop-box:focus-visible {
  box-shadow: 0 0 0 2px var(--v2-brand-weak), 0 0 0 4px var(--v2-brand);
}
.crop-box:active {
  cursor: grabbing;
}
.crop-img {
  position: absolute;
  transform: translate(-50%, -50%);
  max-width: none;
  user-select: none;
  -webkit-user-drag: none;
}
/* 圆形遮罩：四角压暗，中心原样 */
.crop-mask {
  position: absolute;
  inset: 0;
  border-radius: var(--v2-radius-full);
  box-shadow: 0 0 0 9999px var(--v2-bg-mask);
  pointer-events: none;
}

.zoom-row {
  display: flex;
  align-items: center;
  gap: var(--v2-space-3);
  width: min(320px, 72vw);
}
.zoom-slider {
  flex: 1;
}
.zoom-val {
  min-width: 42px;
  text-align: right;
}
.center-tip {
  margin: 0;
  text-align: center;
}

.form-error {
  margin: 0;
  color: var(--v2-danger);
  font-size: var(--v2-fs-2);
}

.cropper-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  width: 100%;
}
.footer-right {
  display: flex;
  gap: var(--v2-space-2);
}
.btn-ico {
  margin-right: 4px;
}

.visually-hidden {
  position: absolute;
  width: 1px;
  height: 1px;
  overflow: hidden;
  clip: rect(0 0 0 0);
  white-space: nowrap;
}
</style>
