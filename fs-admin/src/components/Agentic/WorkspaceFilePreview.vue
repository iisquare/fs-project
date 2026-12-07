<script setup lang="ts">
/**
 * 网页端工作空间文件预览。
 *
 * 文件内容仍走当前空间鉴权后的下载接口，只在浏览器内存中生成 Blob 地址，不暴露对象存储路径。
 * 文本、Markdown、图片、PDF、音视频和 DOCX 可直接查看；其余格式保留下载入口。
 */
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import {
  Close,
  Document,
  Download,
  FullScreen,
} from '@element-plus/icons-vue'
import ButtonCopy from '@/components/Button/ButtonCopy.vue'
import MarkdownEditor from '@/components/Editor/MarkdownEditor.vue'
import ApiUtil from '@/utils/ApiUtil'

interface WorkspacePreviewEntry {
  name: string
  path: string
  size: number
}

type PreviewLoader = (path: string) => Promise<{ blob: Blob; filename: string }>
type PreviewKind =
  | 'text'
  | 'markdown'
  | 'image'
  | 'pdf'
  | 'video'
  | 'audio'
  | 'docx'
  | 'unsupported'

const props = defineProps<{
  loader: PreviewLoader
}>()

const MAX_TEXT_PREVIEW = 2 * 1024 * 1024
const MAX_MEDIA_PREVIEW = 100 * 1024 * 1024
const MAX_RENDER_LINES = 20_000
const PREVIEW_WRAP_KEY = 'fs_workspace_preview_wrap'
const PREVIEW_FONT_KEY = 'fs_workspace_preview_font_size'

const TEXT_EXTS = new Set([
  'txt', 'text', 'log', 'csv', 'tsv', 'json', 'jsonc', 'json5', 'yaml', 'yml',
  'toml', 'ini', 'cfg', 'conf', 'config', 'properties', 'env', 'xml', 'html',
  'htm', 'xhtml', 'css', 'scss', 'sass', 'less', 'styl', 'js', 'jsx', 'mjs',
  'cjs', 'ts', 'tsx', 'mts', 'cts', 'vue', 'svelte', 'astro', 'py', 'pyi',
  'go', 'java', 'kt', 'kts', 'groovy', 'gradle', 'c', 'cc', 'cpp', 'cxx',
  'h', 'hh', 'hpp', 'cs', 'fs', 'fsx', 'vb', 'php', 'rb', 'rs', 'swift',
  'dart', 'lua', 'pl', 'r', 'scala', 'clj', 'cljs', 'ex', 'exs', 'erl',
  'hrl', 'sql', 'graphql', 'gql', 'proto', 'sh', 'bash', 'zsh', 'fish',
  'ps1', 'psm1', 'bat', 'cmd', 'tex', 'lock', 'gitignore', 'gitattributes',
  'editorconfig', 'dockerignore',
])
const MARKDOWN_EXTS = new Set(['md', 'markdown', 'mdown', 'mkd', 'mdx'])
const IMAGE_EXTS = new Set(['png', 'jpg', 'jpeg', 'gif', 'webp', 'bmp', 'avif', 'svg'])
const VIDEO_EXTS = new Set(['mp4', 'webm', 'mov', 'm4v', 'ogv'])
const AUDIO_EXTS = new Set(['mp3', 'wav', 'm4a', 'aac', 'flac', 'ogg', 'oga'])
const TEXT_FILENAMES = new Set([
  'dockerfile', 'containerfile', 'makefile', 'rakefile', 'gemfile', 'procfile',
  'brewfile', 'license', 'licence', 'notice', 'readme', 'changelog', 'authors',
  'contributors',
])

const visible = ref(false)
const entry = ref<WorkspacePreviewEntry | null>(null)
const loading = ref(false)
const downloading = ref(false)
const error = ref('')
const text = ref('')
const blob = ref<Blob | null>(null)
const filename = ref('')
const objectUrl = ref('')
const docxHost = ref<HTMLElement | null>(null)
const fullscreen = ref(false)
const wordWrap = ref(localStorage.getItem(PREVIEW_WRAP_KEY) !== 'false')
const fontSize = ref(restoreFontSize())
const markdownSource = ref(false)
const imageFit = ref(true)
const imageZoom = ref(1)
const imageNaturalWidth = ref(0)
const imageNaturalHeight = ref(0)
const imageStageRef = ref<HTMLElement | null>(null)
const imageStageWidth = ref(0)
const imageStageHeight = ref(0)
const previewSerial = ref(0)
let requestId = 0
let imageStageObserver: ResizeObserver | null = null

function restoreFontSize(): number {
  const value = Number(localStorage.getItem(PREVIEW_FONT_KEY))
  return Number.isFinite(value) ? Math.min(20, Math.max(11, value)) : 12
}

watch(wordWrap, (value) => {
  localStorage.setItem(PREVIEW_WRAP_KEY, String(value))
})

watch(fontSize, (value) => {
  localStorage.setItem(PREVIEW_FONT_KEY, String(value))
})

function extensionOf(name: string): string {
  const value = String(name ?? '').trim()
  const index = value.lastIndexOf('.')
  return index < 0 || index === value.length - 1 ? '' : value.slice(index + 1).toLowerCase()
}

function previewKindOf(name: string): PreviewKind {
  const suffix = extensionOf(name)
  if (IMAGE_EXTS.has(suffix)) return 'image'
  if (MARKDOWN_EXTS.has(suffix)) return 'markdown'
  if (VIDEO_EXTS.has(suffix)) return 'video'
  if (AUDIO_EXTS.has(suffix)) return 'audio'
  if ('pdf' === suffix) return 'pdf'
  if ('docx' === suffix) return 'docx'
  if (TEXT_EXTS.has(suffix)) return 'text'
  if (!suffix && TEXT_FILENAMES.has(name.toLowerCase())) return 'text'
  return 'unsupported'
}

const kind = computed<PreviewKind>(() => (
  entry.value ? previewKindOf(entry.value.name) : 'unsupported'
))
const typeLabel = computed(() => {
  const suffix = extensionOf(entry.value?.name ?? '')
  if ('markdown' === kind.value) return 'Markdown'
  if ('image' === kind.value) return '图片'
  if ('pdf' === kind.value) return 'PDF'
  if ('video' === kind.value) return '视频'
  if ('audio' === kind.value) return '音频'
  if ('docx' === kind.value) return 'Word'
  if ('text' === kind.value) return suffix ? suffix.toUpperCase() : '文本'
  return suffix ? suffix.toUpperCase() : '文件'
})
const contentLines = computed(() => text.value.split(/\r\n|\r|\n/))
const lineCount = computed(() => (text.value ? contentLines.value.length : 0))
const displayLines = computed(() => contentLines.value.slice(0, MAX_RENDER_LINES))
const linesTruncated = computed(() => Math.max(0, lineCount.value - displayLines.value.length))
const canCopy = computed(() => (
  ('text' === kind.value || 'markdown' === kind.value) && !!text.value && !loading.value
))
const sourceVisible = computed(() => (
  'text' === kind.value || ('markdown' === kind.value && markdownSource.value)
))
const codeViewStyle = computed(() => ({
  '--workspace-code-font-size': `${fontSize.value}px`,
}))
const imageStyle = computed(() => {
  if (!imageNaturalWidth.value || !imageNaturalHeight.value) return {}
  if (!imageStageWidth.value || !imageStageHeight.value) {
    return { maxWidth: '100%', maxHeight: '100%' }
  }
  const fitScale = Math.min(
    imageStageWidth.value / imageNaturalWidth.value,
    imageStageHeight.value / imageNaturalHeight.value
  )
  const scale = fitScale * (imageFit.value ? 1 : imageZoom.value)
  return {
    width: `${Math.max(1, imageNaturalWidth.value * scale)}px`,
    height: `${Math.max(1, imageNaturalHeight.value * scale)}px`,
    maxWidth: 'none',
    maxHeight: 'none',
  }
})
const imageDimensions = computed(() => (
  imageNaturalWidth.value && imageNaturalHeight.value
    ? `${imageNaturalWidth.value} × ${imageNaturalHeight.value}`
    : ''
))

function formatSize(value: number): string {
  const size = Math.max(0, Number(value) || 0)
  if (size < 1024) return `${size} B`
  if (size < 1024 * 1024) return `${(size / 1024).toFixed(1)} KB`
  if (size < 1024 * 1024 * 1024) return `${(size / 1024 / 1024).toFixed(1)} MB`
  return `${(size / 1024 / 1024 / 1024).toFixed(1)} GB`
}

function releaseObjectUrl(): void {
  if (!objectUrl.value) return
  if (objectUrl.value.startsWith('blob:')) URL.revokeObjectURL(objectUrl.value)
  objectUrl.value = ''
}

function clearContent(): void {
  releaseObjectUrl()
  loading.value = false
  error.value = ''
  text.value = ''
  blob.value = null
  filename.value = ''
  imageNaturalWidth.value = 0
  imageNaturalHeight.value = 0
  if (docxHost.value) docxHost.value.innerHTML = ''
}

async function readText(content: Blob): Promise<string> {
  const buffer = await content.arrayBuffer()
  let value = new TextDecoder('utf-8').decode(buffer)
  if (value.includes('\uFFFD')) {
    try {
      const gbk = new TextDecoder('gbk').decode(buffer)
      if (!gbk.includes('\uFFFD')) value = gbk
    } catch {
      // 浏览器不支持 GBK 时保留 UTF-8 解码结果
    }
  }
  return value.replace(/^\uFEFF/, '')
}

async function inspectImage(url: string, id: number): Promise<void> {
  const image = await new Promise<HTMLImageElement>((resolve, reject) => {
    const probe = new Image()
    probe.onload = () => resolve(probe)
    probe.onerror = () => reject(new Error('图片加载失败'))
    probe.src = url
  })
  if (id !== requestId) return
  imageNaturalWidth.value = image.naturalWidth
  imageNaturalHeight.value = image.naturalHeight
}

function stopImageStageObserver(): void {
  imageStageObserver?.disconnect()
  imageStageObserver = null
  imageStageWidth.value = 0
  imageStageHeight.value = 0
}

async function observeImageStage(): Promise<void> {
  stopImageStageObserver()
  await nextTick()
  const stage = imageStageRef.value
  if (!stage) return
  const sync = (width: number, height: number): void => {
    imageStageWidth.value = Math.max(1, width)
    imageStageHeight.value = Math.max(1, height)
  }
  const rect = stage.getBoundingClientRect()
  sync(rect.width - 32, rect.height - 32)
  imageStageObserver = new ResizeObserver(([entry]) => {
    if (entry) sync(entry.contentRect.width, entry.contentRect.height)
  })
  imageStageObserver.observe(stage)
}

function previewLimit(kindValue: PreviewKind): number {
  if ('text' === kindValue || 'markdown' === kindValue) return MAX_TEXT_PREVIEW
  if ('unsupported' === kindValue) return 0
  return MAX_MEDIA_PREVIEW
}

async function renderDocx(content: Blob, id: number): Promise<void> {
  await nextTick()
  const host = docxHost.value
  if (!host) return
  const { renderAsync } = await import('docx-preview')
  if (id !== requestId) return
  host.innerHTML = ''
  await renderAsync(content, host, undefined, {
    inWrapper: true,
    hideWrapperOnPrint: true,
    breakPages: true,
    ignoreWidth: false,
    ignoreHeight: false,
    ignoreFonts: false,
    ignoreLastRenderedPageBreak: true,
    renderHeaders: true,
    renderFooters: true,
    renderFootnotes: true,
    renderEndnotes: true,
    renderComments: false,
    renderChanges: false,
    useBase64URL: true,
    className: 'fs-docx-page',
  })
  if (id !== requestId) return
  if (!host.querySelector('.fs-docx-page-wrapper > section')) {
    throw new Error('文档内容为空或格式无法解析')
  }
}

async function load(target: WorkspacePreviewEntry): Promise<void> {
  const id = ++requestId
  const targetKind = previewKindOf(target.name)
  const limit = previewLimit(targetKind)
  if (limit > 0 && Number(target.size) > limit) {
    error.value = `文件大小为 ${formatSize(target.size)}，超过 ${formatSize(limit)} 的内置预览上限，请下载后查看。`
    return
  }
  if ('unsupported' === targetKind) return

  loading.value = true
  error.value = ''
  try {
    const result = await props.loader(target.path)
    if (id !== requestId) return
    blob.value = result.blob
    filename.value = result.filename || target.name
    if ('image' === targetKind) {
      objectUrl.value = URL.createObjectURL(result.blob)
      await inspectImage(objectUrl.value, id)
    } else if (['pdf', 'video', 'audio'].includes(targetKind)) {
      objectUrl.value = URL.createObjectURL(result.blob)
    } else if ('docx' === targetKind) {
      await renderDocx(result.blob, id)
    } else {
      const value = await readText(result.blob)
      if (id !== requestId) return
      if (value.includes('\0')) throw new Error('文件包含二进制内容，无法按文本预览')
      text.value = value
    }
  } catch (problem: any) {
    if (id !== requestId) return
    error.value = ApiUtil.message(problem) || problem?.message || '读取文件失败'
  } finally {
    if (id === requestId) {
      loading.value = false
      if ('image' === targetKind) void observeImageStage()
    }
  }
}

function open(next: WorkspacePreviewEntry): void {
  previewSerial.value += 1
  requestId += 1
  stopImageStageObserver()
  clearContent()
  entry.value = {
    name: String(next.name ?? ''),
    path: String(next.path ?? ''),
    size: Number(next.size) || 0,
  }
  markdownSource.value = false
  fitImage()
  visible.value = true
  void load(entry.value)
}

function handleClosed(): void {
  // 关闭动画期间用户可能立即打开了下一个文件，迟到的 closed 不能清掉新会话。
  if (!visible.value) reset()
}

function reset(): void {
  requestId += 1
  stopImageStageObserver()
  clearContent()
  entry.value = null
  fullscreen.value = false
  markdownSource.value = false
  fitImage()
}

function saveBlob(content: Blob, name: string): void {
  const link = document.createElement('a')
  const url = URL.createObjectURL(content)
  link.href = url
  link.download = name
  link.click()
  window.setTimeout(() => URL.revokeObjectURL(url), 1000)
}

async function downloadOriginal(): Promise<void> {
  if (!entry.value || downloading.value) return
  downloading.value = true
  try {
    const content = blob.value ?? (await props.loader(entry.value.path)).blob
    saveBlob(content, filename.value || entry.value.name)
  } catch (problem: any) {
    ElMessage.error(ApiUtil.message(problem) || problem?.message || '下载失败')
  } finally {
    downloading.value = false
  }
}

function mediaFailed(): void {
  error.value = '文件加载失败，可能已被移动、删除或格式不受浏览器支持'
}

function zoomImage(delta: number): void {
  imageFit.value = false
  imageZoom.value = Math.min(4, Math.max(0.25, Number((imageZoom.value + delta).toFixed(2))))
}

function fitImage(): void {
  imageFit.value = true
  imageZoom.value = 1
}

function onImageWheel(event: WheelEvent): void {
  if (!event.ctrlKey) return
  event.preventDefault()
  zoomImage(event.deltaY < 0 ? 0.1 : -0.1)
}

function stepFont(delta: number): void {
  fontSize.value = Math.min(20, Math.max(11, fontSize.value + delta))
}

function toggleFullscreen(): void {
  fullscreen.value = !fullscreen.value
}

onBeforeUnmount(() => {
  requestId += 1
  stopImageStageObserver()
  releaseObjectUrl()
})

defineExpose({ open })
</script>

<template>
  <el-dialog
    v-model="visible"
    width="min(1040px, calc(100vw - 40px))"
    top="24px"
    append-to-body
    destroy-on-close
    :show-close="false"
    :fullscreen="fullscreen"
    :title="entry?.name || '文件预览'"
    class="workspace-preview-dialog"
    @closed="handleClosed">
    <template #header>
      <div v-if="entry" class="workspace-preview-header">
        <span class="workspace-preview-heading" :title="entry.path">
          <span class="workspace-preview-icon"><el-icon><Document /></el-icon></span>
          <span class="workspace-preview-title">
            <span class="workspace-preview-name-line">
              <strong :title="entry.name">{{ entry.name }}</strong>
              <span class="workspace-preview-type">{{ typeLabel }}</span>
              <span class="workspace-preview-meta-item">{{ formatSize(entry.size) }}</span>
              <span v-if="lineCount" class="workspace-preview-meta-item">
                {{ lineCount.toLocaleString() }} 行
              </span>
              <span v-if="text" class="workspace-preview-meta-item">
                {{ text.length.toLocaleString() }} 字符
              </span>
              <span v-if="imageDimensions" class="workspace-preview-meta-item">
                {{ imageDimensions }}
              </span>
              <span v-if="linesTruncated && sourceVisible" class="workspace-preview-meta-warning">
                仅展示前 {{ MAX_RENDER_LINES.toLocaleString() }} 行
              </span>
            </span>
          </span>
        </span>

        <div class="workspace-preview-tools">
          <div
            v-if="'markdown' === kind || sourceVisible || 'image' === kind"
            class="workspace-preview-formatbar"
            role="toolbar"
            aria-label="显示调整">
            <div v-if="'markdown' === kind" class="format-segment">
              <button
                type="button"
                :class="{ 'is-active': !markdownSource }"
                :aria-pressed="!markdownSource"
                @click="markdownSource = false">
                预览
              </button>
              <button
                type="button"
                :class="{ 'is-active': markdownSource }"
                :aria-pressed="markdownSource"
                @click="markdownSource = true">
                源码
              </button>
            </div>

            <div v-if="sourceVisible" class="format-stepper format-switch">
              <span class="format-label">换行</span>
              <el-switch
                v-model="wordWrap"
                size="small"
                inline-prompt
                active-text="开"
                inactive-text="关" />
            </div>

            <div v-if="sourceVisible" class="format-stepper">
              <span class="format-label">字号</span>
              <button
                type="button"
                class="format-step"
                :disabled="fontSize <= 11"
                aria-label="缩小字号"
                @click="stepFont(-1)">
                −
              </button>
              <output>{{ fontSize }}</output>
              <button
                type="button"
                class="format-step"
                :disabled="fontSize >= 20"
                aria-label="放大字号"
                @click="stepFont(1)">
                +
              </button>
            </div>

            <div v-if="'image' === kind" class="format-stepper">
              <span class="format-label">缩放</span>
              <button
                type="button"
                class="format-step"
                :disabled="imageZoom <= 0.25"
                aria-label="缩小图片"
                @click="zoomImage(-0.1)">
                −
              </button>
              <output>{{ Math.round(imageZoom * 100) }}%</output>
              <button
                type="button"
                class="format-step"
                :disabled="imageZoom >= 4"
                aria-label="放大图片"
                @click="zoomImage(0.1)">
                +
              </button>
            </div>

            <button
              v-if="'image' === kind"
              type="button"
              class="format-toggle format-fit"
              :disabled="imageFit"
              @click="fitImage">
              适应
            </button>
          </div>

          <div class="workspace-preview-actions" role="toolbar" aria-label="预览操作">
            <ButtonCopy
              v-if="canCopy"
              :content="text"
              title="复制文件内容" />
            <el-tooltip content="下载文件" placement="bottom">
              <el-button
                circle
                text
                :icon="Download"
                :loading="downloading"
                aria-label="下载文件"
                @click="downloadOriginal" />
            </el-tooltip>
            <el-tooltip :content="fullscreen ? '退出全屏' : '全屏预览'" placement="bottom">
              <el-button
                circle
                text
                :icon="FullScreen"
                :aria-label="fullscreen ? '退出全屏' : '全屏预览'"
                @click="toggleFullscreen" />
            </el-tooltip>
            <el-button
              circle
              text
              :icon="Close"
              aria-label="关闭预览"
              @click="visible = false" />
          </div>
        </div>
      </div>
    </template>

    <div
      v-if="entry"
      :key="previewSerial"
      class="workspace-preview-body">
      <div
        v-if="loading && 'docx' !== kind"
        class="workspace-preview-loading"
        role="status"
        aria-live="polite">
        <span class="workspace-preview-loading-icon"><el-icon><Document /></el-icon></span>
        <strong>正在准备预览</strong>
        <span>{{ typeLabel }} · {{ formatSize(entry.size) }}</span>
        <el-progress
          :percentage="100"
          :show-text="false"
          :stroke-width="4"
          indeterminate />
      </div>

      <div v-else-if="error" class="workspace-preview-state is-error" role="alert">
        <el-icon><Document /></el-icon>
        <strong>无法预览这个文件</strong>
        <span>{{ error }}</span>
        <el-button type="primary" plain @click="downloadOriginal">下载文件</el-button>
      </div>

      <div v-else-if="'unsupported' === kind" class="workspace-preview-state">
        <el-icon><Document /></el-icon>
        <strong>暂不支持此格式的内置预览</strong>
        <span>{{ typeLabel }} 文件可下载后使用本机应用查看。</span>
        <el-button type="primary" plain @click="downloadOriginal">下载文件</el-button>
      </div>

      <template v-else>
        <div
          v-if="sourceVisible"
          class="workspace-code-viewport"
          :class="{ 'is-wrapped': wordWrap }"
          :style="codeViewStyle"
          role="region"
          :aria-label="`${entry.name} 源码预览`">
          <div class="workspace-code-lines">
            <div
              v-for="(line, index) in displayLines"
              :key="index"
              class="workspace-code-line">
              <span class="workspace-code-number" aria-hidden="true">{{ index + 1 }}</span>
              <span class="workspace-code-text">{{ line || ' ' }}</span>
            </div>
          </div>
        </div>

        <el-scrollbar v-else-if="'markdown' === kind" class="workspace-preview-scroll">
          <div class="workspace-markdown-preview">
            <MarkdownEditor :model-value="text" readonly />
          </div>
        </el-scrollbar>

        <div
          v-else-if="'image' === kind"
          ref="imageStageRef"
          class="workspace-image-preview"
          :class="{ 'is-zoomed': !imageFit }"
          @wheel="onImageWheel">
          <img
            :key="objectUrl"
            :src="objectUrl"
            :alt="entry.name"
            :style="imageStyle" />
        </div>

        <iframe
          v-else-if="'pdf' === kind && objectUrl"
          class="workspace-pdf-preview"
          :src="objectUrl"
          :title="entry.name" />

        <div v-else-if="'video' === kind" class="workspace-media-preview">
          <video v-if="objectUrl" :src="objectUrl" controls @error="mediaFailed" />
        </div>

        <div v-else-if="'audio' === kind" class="workspace-media-preview is-audio">
          <el-icon><Document /></el-icon>
          <span>{{ entry.name }}</span>
          <audio v-if="objectUrl" :src="objectUrl" controls @error="mediaFailed" />
        </div>

        <el-scrollbar v-else-if="'docx' === kind" class="workspace-preview-scroll">
          <div ref="docxHost" class="workspace-docx-preview" />
        </el-scrollbar>
        <div
          v-if="'docx' === kind && loading"
          class="workspace-preview-loading is-overlay"
          role="status"
          aria-live="polite">
          <span class="workspace-preview-loading-icon"><el-icon><Document /></el-icon></span>
          <strong>正在准备预览</strong>
          <span>{{ typeLabel }} · {{ formatSize(entry.size) }}</span>
          <el-progress
            :percentage="100"
            :show-text="false"
            :stroke-width="4"
            indeterminate />
        </div>
      </template>
    </div>
  </el-dialog>
</template>

<style scoped>
:global(.workspace-preview-dialog.el-dialog) {
  display: flex;
  flex-direction: column;
  box-sizing: border-box;
  height: calc(100vh - 48px);
  min-height: 360px;
  max-height: calc(100vh - 48px);
  margin-bottom: 0;
  padding: 0;
  overflow: hidden;
  border-radius: 12px;
}

:global(.workspace-preview-dialog.is-fullscreen) {
  height: 100vh;
  max-height: none;
  border-radius: 0;
}

:global(.workspace-preview-dialog .el-dialog__header) {
  flex: none;
  padding: 0;
  margin: 0;
}

:global(.workspace-preview-dialog .el-dialog__body) {
  display: flex;
  flex: 1;
  min-height: 0;
  padding: 0;
}

.workspace-preview-header {
  display: flex;
  align-items: center;
  gap: 12px;
  min-height: 50px;
  padding: 0 10px 0 14px;
  border-bottom: 1px solid var(--el-border-color-lighter);
  background: color-mix(in srgb, var(--el-bg-color) 96%, transparent);
  box-shadow: 0 1px 4px rgb(31 35 41 / 4%);
  backdrop-filter: blur(18px);
}

.workspace-preview-heading {
  display: flex;
  flex: 1;
  align-items: center;
  gap: 8px;
  min-width: 0;
  justify-self: start;
}

.workspace-preview-icon {
  display: inline-flex;
  flex: none;
  align-items: center;
  justify-content: center;
  width: 26px;
  height: 26px;
  border-radius: 6px;
  color: var(--el-color-primary);
  background: var(--el-color-primary-light-9);
  font-size: 14px;
}

.workspace-preview-title {
  display: flex;
  flex: 1;
  min-width: 0;
  align-items: center;
  line-height: 1.35;
}

.workspace-preview-name-line {
  display: flex;
  flex: 1;
  align-items: center;
  gap: 7px;
  min-width: 0;
  overflow: hidden;
}

.workspace-preview-name-line strong {
  flex: 0 1 auto;
  overflow: hidden;
  color: var(--el-text-color-primary);
  font-size: 13px;
  font-weight: 600;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.workspace-preview-type {
  flex: none;
  padding: 1px 5px;
  border-radius: 4px;
  color: var(--el-color-primary);
  background: var(--el-color-primary-light-9);
  font-size: 9px;
  font-weight: 600;
}

.workspace-preview-meta-item {
  flex: none;
  color: var(--el-text-color-placeholder);
  font-size: 10px;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}

.workspace-preview-meta-warning {
  flex: none;
  color: var(--el-color-warning-dark-2);
  font-size: 10px;
  white-space: nowrap;
}

.workspace-preview-body {
  position: relative;
  display: flex;
  width: 100%;
  height: 100%;
  min-height: 0;
  flex: 1;
  overflow: hidden;
  flex-direction: column;
  background: var(--el-bg-color);
}

.workspace-preview-formatbar {
  display: flex;
  flex: none;
  align-items: center;
  gap: 8px;
}

.format-segment {
  display: inline-flex;
  padding: 2px;
  border-radius: 7px;
  background: var(--el-fill-color-light);
}

.format-segment button {
  height: 23px;
  padding: 0 9px;
  border: 0;
  border-radius: 5px;
  background: transparent;
  color: var(--el-text-color-secondary);
  font: inherit;
  font-size: 10.5px;
  line-height: 1;
  cursor: pointer;
  transition:
    color 0.16s,
    background-color 0.16s,
    box-shadow 0.16s;
}

.format-segment button:hover {
  color: var(--el-color-primary);
}

.format-segment button.is-active {
  color: var(--el-color-primary);
  background: var(--el-bg-color);
  box-shadow: 0 1px 3px rgb(31 35 41 / 10%);
}

.format-stepper {
  display: inline-flex;
  height: 27px;
  align-items: center;
  gap: 1px;
  padding: 0 3px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 7px;
  background: color-mix(in srgb, var(--el-bg-color) 78%, var(--el-fill-color-light));
}

.format-label {
  padding: 0 5px 0 2px;
  color: var(--el-text-color-placeholder);
  font-size: 9.5px;
  white-space: nowrap;
}

.format-switch {
  padding-right: 5px;
}

.format-switch :deep(.el-switch) {
  transform: scale(0.86);
  transform-origin: center;
}

.format-step {
  display: inline-flex;
  width: 21px;
  height: 21px;
  align-items: center;
  justify-content: center;
  padding: 0;
  border: 0;
  border-radius: 4px;
  background: transparent;
  color: var(--el-text-color-secondary);
  font: inherit;
  font-size: 13px;
  line-height: 1;
  cursor: pointer;
}

.format-step:hover:not(:disabled) {
  color: var(--el-color-primary);
  background: var(--el-color-primary-light-9);
}

.format-step:disabled {
  cursor: default;
  opacity: 0.35;
}

.format-stepper output {
  display: inline-flex;
  min-width: 24px;
  align-items: center;
  justify-content: center;
  color: var(--el-text-color-placeholder);
  font-size: 9.5px;
  font-variant-numeric: tabular-nums;
}

.format-toggle {
  height: 23px;
  padding: 0 8px;
  border: 0;
  border-radius: 5px;
  background: transparent;
  color: var(--el-text-color-secondary);
  font: inherit;
  font-size: 10px;
  cursor: pointer;
}

.format-toggle:hover:not(:disabled),
.format-toggle.is-active {
  color: var(--el-color-primary);
  background: var(--el-color-primary-light-9);
}

.format-toggle:disabled {
  cursor: default;
  opacity: 0.38;
}

.format-fit {
  height: 27px;
  padding: 0 7px;
  border: 1px solid var(--el-border-color-lighter);
  background: var(--el-bg-color);
}

.workspace-preview-actions {
  display: flex;
  align-items: center;
  gap: 2px;
}

.workspace-preview-tools {
  display: flex;
  flex: none;
  align-items: center;
  gap: 6px;
}

.workspace-preview-formatbar + .workspace-preview-actions {
  padding-left: 6px;
  border-left: 1px solid var(--el-border-color-lighter);
}

.workspace-preview-actions :deep(.el-button + .el-button) {
  margin-left: 0;
}

.workspace-preview-actions :deep(.button-copy.el-button),
.workspace-preview-actions > :deep(.el-button) {
  width: 28px;
  height: 28px;
  padding: 0;
  border-radius: 7px;
}

.workspace-preview-scroll {
  width: 100%;
  height: 100%;
  min-height: 0;
  flex: 1 1 auto;
}

.workspace-code-viewport {
  width: 100%;
  height: 100%;
  min-height: 0;
  flex: 1 1 auto;
  overflow: auto;
  color: var(--el-text-color-primary);
  background:
    linear-gradient(
      90deg,
      var(--el-fill-color-lighter) 0,
      var(--el-fill-color-lighter) 52px,
      var(--el-border-color-lighter) 52px,
      var(--el-border-color-lighter) 53px,
      var(--el-bg-color) 53px
    );
  font-family: Consolas, 'Courier New', monospace;
  font-size: var(--workspace-code-font-size, 12px);
  line-height: 1.65;
  tab-size: 2;
  scrollbar-color: var(--el-border-color) transparent;
}

.workspace-code-lines {
  box-sizing: border-box;
  width: max-content;
  min-width: 100%;
  min-height: 100%;
  padding: 12px 0 24px;
}

.workspace-code-line {
  display: flex;
  width: max-content;
  min-width: 100%;
  align-items: flex-start;
}

.workspace-code-number {
  position: sticky;
  left: 0;
  z-index: 1;
  flex: 0 0 52px;
  box-sizing: border-box;
  padding: 0 12px 0 8px;
  color: var(--el-text-color-placeholder);
  background: var(--el-fill-color-lighter);
  font-size: 0.92em;
  text-align: right;
  user-select: none;
}

.workspace-code-line:hover .workspace-code-text {
  background: var(--el-fill-color-lighter);
}

.workspace-code-text {
  display: block;
  flex: 1;
  min-width: 0;
  padding: 0 24px 0 14px;
  color: var(--el-text-color-primary);
  white-space: pre;
}

.workspace-code-viewport.is-wrapped .workspace-code-lines,
.workspace-code-viewport.is-wrapped .workspace-code-line {
  width: 100%;
  min-width: 0;
}

.workspace-code-viewport.is-wrapped .workspace-code-text {
  overflow-wrap: anywhere;
  white-space: pre-wrap;
  word-break: break-word;
}

.workspace-markdown-preview {
  box-sizing: border-box;
  max-width: 900px;
  min-height: 100%;
  margin: 0 auto;
  padding: 22px 32px 48px;
}

.workspace-markdown-preview :deep(.fs-markdown-preview-body) {
  font-size: 14px;
  line-height: 1.8;
}

.workspace-media-preview {
  display: flex;
  min-height: 0;
  flex: 1;
  align-items: safe center;
  justify-content: safe center;
  padding: 16px;
  overflow: auto;
}

.workspace-image-preview {
  display: flex;
  min-height: 0;
  flex: 1;
  align-items: safe center;
  justify-content: safe center;
  box-sizing: border-box;
  padding: 16px;
  overflow: hidden;
  width: 100%;
  height: 100%;
  isolation: isolate;
  contain: paint;
  background-color: var(--el-fill-color-lighter);
  background-image:
    linear-gradient(45deg, var(--el-fill-color-light) 25%, transparent 25%),
    linear-gradient(-45deg, var(--el-fill-color-light) 25%, transparent 25%),
    linear-gradient(45deg, transparent 75%, var(--el-fill-color-light) 75%),
    linear-gradient(-45deg, transparent 75%, var(--el-fill-color-light) 75%);
  background-position: 0 0, 0 8px, 8px -8px, -8px 0;
  background-size: 16px 16px;
}

.workspace-image-preview.is-zoomed {
  overflow: auto;
}

.workspace-image-preview img {
  display: block;
  max-width: none;
  max-height: none;
  object-fit: contain;
  border-radius: 3px;
  background: transparent;
  box-shadow: 0 4px 24px rgb(0 0 0 / 14%);
}

.workspace-pdf-preview {
  width: 100%;
  min-height: 0;
  flex: 1;
  border: 0;
  background: var(--el-fill-color-lighter);
}

.workspace-media-preview video {
  max-width: 100%;
  max-height: 100%;
  background: #000;
}

.workspace-media-preview.is-audio {
  flex-direction: column;
  gap: 14px;
  color: var(--el-text-color-secondary);
}

.workspace-media-preview.is-audio > .el-icon {
  font-size: 42px;
  color: var(--el-color-primary);
}

.workspace-media-preview.is-audio audio {
  width: min(560px, 100%);
}

.workspace-docx-preview {
  min-height: 100%;
  padding: 24px;
  background: #eef1f5;
}

.workspace-docx-preview :deep(.fs-docx-page-wrapper) {
  align-items: center;
  padding: 0;
  background: transparent;
}

.workspace-docx-preview :deep(.fs-docx-page-wrapper > section) {
  margin: 0 auto 24px;
  box-shadow: 0 2px 14px rgb(58 66 76 / 18%);
}

.workspace-preview-loading {
  display: flex;
  flex: 1;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 9px;
  padding: 48px;
  background: var(--el-bg-color);
}

.workspace-preview-loading.is-overlay {
  position: absolute;
  inset: 0;
  z-index: 2;
  background: color-mix(in srgb, var(--el-bg-color) 92%, transparent);
  backdrop-filter: blur(2px);
}

.workspace-preview-loading-icon {
  display: inline-flex;
  width: 44px;
  height: 44px;
  align-items: center;
  justify-content: center;
  margin-bottom: 2px;
  border-radius: 12px;
  color: var(--el-color-primary);
  background: var(--el-color-primary-light-9);
  font-size: 22px;
}

.workspace-preview-loading strong {
  color: var(--el-text-color-primary);
  font-size: 14px;
  font-weight: 600;
}

.workspace-preview-loading > span:not(.workspace-preview-loading-icon) {
  color: var(--el-text-color-placeholder);
  font-size: 11px;
}

.workspace-preview-loading :deep(.el-progress) {
  width: min(280px, 70%);
  margin-top: 8px;
}

.workspace-preview-state {
  display: flex;
  flex: 1;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 10px;
  padding: 48px;
  text-align: center;
}

.workspace-preview-state > .el-icon {
  margin-bottom: 2px;
  color: var(--el-text-color-secondary);
  font-size: 44px;
}

.workspace-preview-state strong {
  color: var(--el-text-color-primary);
  font-size: 15px;
  font-weight: 600;
}

.workspace-preview-state span {
  max-width: 520px;
  margin-bottom: 6px;
  color: var(--el-text-color-secondary);
  font-size: 12px;
  line-height: 1.7;
}

.workspace-preview-state.is-error > .el-icon {
  color: var(--el-color-danger);
}

@media (max-width: 720px) {
  .workspace-preview-header {
    gap: 6px;
    padding: 0 4px 0 8px;
  }

  .workspace-preview-icon,
  .workspace-preview-meta-item,
  .workspace-preview-meta-warning,
  .format-label {
    display: none;
  }

  .workspace-preview-formatbar {
    gap: 2px;
  }

  .workspace-preview-tools {
    gap: 3px;
  }

  .workspace-markdown-preview {
    padding: 16px 18px 36px;
  }
}
</style>
