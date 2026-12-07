<script setup lang="ts">
/**
 * 回复正文使用 Vditor 的只读预览渲染，和 fs-admin 的编排对话保持一致。
 *
 * 转换后的 HTML 仍经过 DOMPurify；知识库图片、本机图片、本机文件链接和图片查看器
 * 继续走 fs-bot 原有的鉴权与动作链路。Mermaid / ECharts 由本地运行时接管，
 * 不使用 Vditor 默认的 Mermaid loose 模式，也不使用会触发 Function() 的 ECharts 配置解析。
 */
import Vditor from 'vditor'
import 'vditor/dist/index.css'
import { ElScrollbar } from 'element-plus'
import {
  computed,
  h,
  nextTick,
  onBeforeUnmount,
  onMounted,
  ref,
  render as renderVNode,
  watch
} from 'vue'
import {
  knowledgeImageIds,
  localImagePaths,
  markdownImageRefs,
  markdownImageSources,
  resolveMarkdownImages
} from '@renderer/core/Markdown'
import {
  diagramSource,
  loadVditorScript,
  markDiagramError,
  parseEChartsOption,
  prepareVditorHtml,
  removeInlineEventHandlers,
  sanitizeMermaidSvg,
  VDITOR_CODE_RENDER_SKIP_HEIGHT,
  vditorCdn
} from '@renderer/core/VditorMarkdown'
import KnowledgeImageUtil from '@renderer/utils/KnowledgeImageUtil'
import LocalImageUtil from '@renderer/utils/LocalImageUtil'
import FileActionUtil from '@renderer/utils/FileActionUtil'
import type { FileContextMenuHandle, FileContextTarget } from '@renderer/core/FileContext'
import { imageTitle } from '@renderer/core/ImageTitle'
import { localPathAt, localPathsInText } from '@renderer/core/LocalPath'
import { renderedMessageHtml } from '@renderer/utils/MessageExportUtil'
import { useChatViewStore } from '@renderer/stores/chatView'
import { useThemeStore } from '@renderer/stores/theme'
import FileContextMenu from './FileContextMenu.vue'
import loadingImage from '@renderer/assets/images/knowledge-image-loading.svg?url'
import fallbackImage from '@renderer/assets/images/knowledge-image-fallback.svg?url'

interface MermaidRuntime {
  initialize(options: Record<string, unknown>): void
  render(id: string, source: string): Promise<{ svg: string } | string> | { svg: string } | string
}

interface EChartsInstance {
  setOption(option: Record<string, unknown>): void
  resize(): void
  dispose(): void
  getDataURL(options?: Record<string, unknown>): string
}

interface EChartsRuntime {
  init(
    element: HTMLElement,
    theme?: string | Record<string, unknown> | null,
    options?: { renderer?: 'canvas' | 'svg' }
  ): EChartsInstance
}

declare global {
  interface Window {
    mermaid?: MermaidRuntime
  }
}

const props = defineProps<{
  content: string
  /** 会话所属项目：正文里的相对路径按它的工作区目录解析（打开文件时用） */
  projectId?: string
  /** 会话标识：本机图片越界读取时，审批申请交回这段对话 */
  conversationId?: string
  /** 模型仍在输出：图表可能尚未闭合，解析失败不能提前标红 */
  streaming?: boolean
  /** 消息已正常完成；停止或失败时保留中性占位，不把半截图表标成错误 */
  complete?: boolean
  /** 独立预览窗口使用更宽松的正文字号与行距 */
  large?: boolean
  /** 大字号预览的正文字号（px） */
  fontSize?: number
  /** 大字号预览的行距倍数 */
  lineHeight?: number
}>()

const chatView = useChatViewStore()
const theme = useThemeStore()
const typographyStyle = computed<Record<string, string> | undefined>(() => {
  if (!props.large) return undefined
  return {
    '--chat-markdown-font-size': `${Number(props.fontSize) || 15}px`,
    '--chat-markdown-line-height': String(Number(props.lineHeight) || 1.8)
  }
})

/**
 * 已解析的图片标识 → 地址
 * 空串表示「服务端没给地址」，与「还没解析」区分开：前者不再重试，后者用占位图
 */
const urls = ref<Record<string, string>>({})

/** 已解析的本机图片路径 → 展示地址（空串表示没拿到，统一回落默认图） */
const localUrls = ref<Record<string, string>>({})

function imageUrl(id: string): string {
  return id in urls.value ? urls.value[id] || fallbackImage : loadingImage
}

function localImageUrl(path: string): string {
  return path in localUrls.value ? localUrls.value[path] || fallbackImage : loadingImage
}

/** 所有图片先交给 Vditor 渲染成占位图，实际地址在 DOM 挂载后逐张预加载 */
const source = computed(() =>
  resolveMarkdownImages(props.content, {
    placeholderImage: loadingImage
  })
)

/** 与 Markdown 图片节点一一对应的实际展示地址，空串表示无权访问或解析失败 */
const imageSources = computed(() =>
  markdownImageSources(props.content, {
    knowledgeImage: imageUrl,
    localImage: localImageUrl
  })
)
const imageRefs = computed(() => markdownImageRefs(props.content))

function isImagePlaceholder(source: string): boolean {
  return source === loadingImage || source.endsWith(loadingImage)
}

/**
 * Vditor 最终生成的 HTML 里先只保留占位图，同时把图片序号写进节点。
 * 这样既不会让真实地址提前进入浏览器，也不依赖给占位资源附加安全的 URL 后缀。
 */
function prepareImageHtml(html: string): string {
  const template = document.createElement('template')
  template.innerHTML = prepareVditorHtml(html)
  let markdownIndex = 0
  template.content.querySelectorAll<HTMLImageElement>('img').forEach((image) => {
    const actualSource = image.getAttribute('src') ?? ''
    image.dataset.imageName = image.alt.trim()
    // Vditor 可能把尚未加载的图片先输出成 src=""，这类节点仍然是正文里的 Markdown 图片。
    if (!actualSource || isImagePlaceholder(actualSource)) {
      image.dataset.imageIndex = String(markdownIndex++)
    } else {
      image.dataset.imageIndex = '-1'
      image.dataset.imageSource = actualSource
    }
    image.setAttribute('src', loadingImage)
  })
  return template.innerHTML
}

function pendingIds(text: string): string[] {
  return knowledgeImageIds(text).filter((id) => !(id in urls.value))
}

async function resolve(text: string): Promise<void> {
  const ids = pendingIds(text)
  if (!ids.length) return
  const result = await KnowledgeImageUtil.resolve(ids)
  const next = { ...urls.value }
  ids.forEach((id) => {
    next[id] = result[id] || ''
  })
  urls.value = next
}

function pendingLocalPaths(text: string): string[] {
  return localImagePaths(text).filter((path) => !(path in localUrls.value))
}

async function resolveLocal(text: string): Promise<void> {
  const list = pendingLocalPaths(text)
  if (!list.length) return
  const projectId = String(props.projectId ?? '')
  const conversationId = String(props.conversationId ?? '')
  const resolved = await Promise.all(
    list.map((path) => LocalImageUtil.resolve(projectId, path, conversationId))
  )
  // 解析期间切了项目或会话：这一批结果按旧权限算，丢弃后等新上下文重新解析
  if (
    projectId !== String(props.projectId ?? '') ||
    conversationId !== String(props.conversationId ?? '')
  ) {
    return
  }
  const next = { ...localUrls.value }
  list.forEach((path, index) => {
    next[path] = resolved[index] || ''
  })
  localUrls.value = next
}

const RESOLVE_WINDOW = 240
let resolveTimer: ReturnType<typeof setTimeout> | null = null

function needsResolve(text: string): boolean {
  return pendingIds(text).length > 0 || pendingLocalPaths(text).length > 0
}

function queueResolve(text: string): void {
  if (resolveTimer || !needsResolve(text)) return
  resolveTimer = setTimeout(() => {
    resolveTimer = null
    void resolve(props.content)
    void resolveLocal(props.content)
  }, RESOLVE_WINDOW)
}

watch(
  () => [props.content, props.projectId, props.conversationId] as const,
  ([, projectId, conversationId], previous) => {
    // 换了项目或会话：旧上下文签发的地址与解析结论都不再适用，清掉重新来
    if (previous && (previous[1] !== projectId || previous[2] !== conversationId)) {
      urls.value = {}
      localUrls.value = {}
    }
    queueResolve(props.content)
  },
  { immediate: true }
)

const rootRef = ref<HTMLDivElement>()
const renderRef = ref<HTMLDivElement>()
const preview = ref<{ list: string[]; index: number } | null>(null)
const fileContextMenuRef = ref<FileContextMenuHandle | null>(null)

/** 流式输出时合并高频更新；最终一次内容不会丢，末尾再补一轮渲染 */
const RENDER_WINDOW = 90
let renderTimer: ReturnType<typeof setTimeout> | null = null
let renderSequence = 0
let disposed = false
let chartCleanup: (() => void) | null = null
const tableScrollers: HTMLElement[] = []
const codeScrollers: HTMLElement[] = []
let codeNumberResizeObserver: ResizeObserver | null = null
let codeNumberSyncFrame = 0
let imageSyncFrame = 0
let imageLoadSequence = 0
interface ImageLoadTask {
  promise: Promise<void>
  finish: () => void
}
const imageLoadTasks = new WeakMap<HTMLImageElement, ImageLoadTask>()
const pendingImageTasks = new Set<ImageLoadTask>()

function beginImageLoadTask(image: HTMLImageElement): ImageLoadTask {
  imageLoadTasks.get(image)?.finish()
  let resolveTask!: () => void
  const promise = new Promise<void>((resolve) => {
    resolveTask = resolve
  })
  let settled = false
  const task: ImageLoadTask = {
    promise,
    finish: () => {
      if (settled) return
      settled = true
      pendingImageTasks.delete(task)
      if (imageLoadTasks.get(image) === task) imageLoadTasks.delete(image)
      resolveTask()
    }
  }
  imageLoadTasks.set(image, task)
  pendingImageTasks.add(task)
  return task
}

function disposeImageTasks(): void {
  for (const task of Array.from(pendingImageTasks)) task.finish()
  pendingImageTasks.clear()
}

interface ImageFrame {
  frame: HTMLSpanElement
  placeholder: HTMLImageElement
}
const imageFrames = new WeakMap<HTMLImageElement, ImageFrame>()

function imageFrame(image: HTMLImageElement): ImageFrame {
  const existing = imageFrames.get(image)
  if (existing) return existing
  const frame = document.createElement('span')
  frame.className = 'chat-image-frame'
  const placeholder = document.createElement('img')
  placeholder.className = 'chat-image-placeholder'
  placeholder.src = loadingImage
  placeholder.alt = ''
  placeholder.setAttribute('aria-hidden', 'true')
  image.parentNode?.insertBefore(frame, image)
  frame.append(placeholder, image)
  image.classList.add('chat-image-real')
  const value = { frame, placeholder }
  imageFrames.set(image, value)
  return value
}

function imageDisplayName(image: HTMLImageElement): string {
  const described = image.dataset.imageName?.trim() || image.alt.trim()
  if (described) return described
  const index = Number(image.dataset.imageIndex)
  if (index >= 0) {
    const ref = imageRefs.value[index]
    if (ref?.name) return ref.name
    if (ref?.localPath) return pathName(ref.localPath)
  }
  const source = image.dataset.imageSource || image.currentSrc || image.src
  const sourceName = pathName(source.split(/[?#]/)[0] || '')
  return sourceName || '图片'
}

function applyImageTitle(image: HTMLImageElement, placeholder: HTMLImageElement, error = ''): void {
  const name = imageDisplayName(image)
  const title = imageTitle(name, error)
  image.title = title
  placeholder.title = title
}

function markImageUnavailable(image: HTMLImageElement, error: string): void {
  const { frame, placeholder } = imageFrame(image)
  if (!placeholder.isConnected) frame.prepend(placeholder)
  frame.dataset.imageState = 'error'
  image.dataset.imageState = 'error'
  image.removeAttribute('src')
  image.removeAttribute('aria-busy')
  image.setAttribute('aria-hidden', 'true')
  placeholder.src = fallbackImage
  applyImageTitle(image, placeholder, error)
}

/**
 * 每张正文图片都先显示占位层，真实 img 在隐藏状态下完成加载。
 * 只有加载成功后才移除占位层；失败、无权限或地址缺失始终停在默认图。
 */
function syncImageElement(image: HTMLImageElement, desired: string | undefined): void {
  const task = beginImageLoadTask(image)
  const token = String(++imageLoadSequence)
  const { frame, placeholder } = imageFrame(image)
  if (!placeholder.isConnected) frame.prepend(placeholder)
  image.dataset.imageToken = token
  image.dataset.imageState = 'loading'
  frame.dataset.imageState = 'loading'
  placeholder.src = loadingImage
  image.setAttribute('aria-busy', 'true')
  image.setAttribute('aria-hidden', 'true')
  const displayName = imageDisplayName(image)
  if (!image.alt) image.alt = displayName
  image.dataset.imageName = displayName
  applyImageTitle(image, placeholder)

  if (!desired || desired === fallbackImage) {
    markImageUnavailable(image, '图片不可用或没有访问权限')
    task.finish()
    return
  }
  if (desired === loadingImage) return

  const loaded = () => {
    if (image.isConnected && image.dataset.imageToken === token) {
      frame.dataset.imageState = 'ready'
      image.dataset.imageState = 'ready'
      placeholder.remove()
      image.removeAttribute('aria-busy')
      image.removeAttribute('aria-hidden')
      applyImageTitle(image, placeholder)
    }
    task.finish()
  }
  const failed = () => {
    if (image.isConnected && image.dataset.imageToken === token) {
      markImageUnavailable(image, '图片加载失败')
    }
    task.finish()
  }
  image.addEventListener('load', loaded, { once: true })
  image.addEventListener('error', failed, { once: true })
  image.src = desired
  if (image.complete) {
    queueMicrotask(() => {
      if (image.naturalWidth > 0) loaded()
      else failed()
    })
  }
}

function syncImages(root: HTMLElement | null = renderRef.value ?? null): void {
  if (!root) return
  const images = Array.from(
    root.querySelectorAll<HTMLImageElement>('.chat-markdown-text img:not(.chat-image-placeholder)')
  )
  let placeholderIndex = 0
  images.forEach((image) => {
    const initialSource = image.getAttribute('src') ?? ''
    if (!('imageIndex' in image.dataset)) {
      if (isImagePlaceholder(initialSource)) {
        image.dataset.imageIndex = String(placeholderIndex++)
      } else {
        // 非 Markdown 生成的 img（例如正文中的原始 HTML）按自身 src 处理。
        image.dataset.imageIndex = '-1'
        image.dataset.imageSource = initialSource
      }
    }

    const index = Number(image.dataset.imageIndex)
    const desired = index >= 0 ? imageSources.value[index] : image.dataset.imageSource
    syncImageElement(image, desired)
  })
}

function scheduleImageSync(): void {
  if (imageSyncFrame) return
  imageSyncFrame = requestAnimationFrame(() => {
    imageSyncFrame = 0
    syncImages()
  })
}

async function waitForImageHydration(
  root: HTMLElement | null = renderRef.value ?? null,
  timeout = 8000
): Promise<void> {
  if (!root) return
  const started = performance.now()
  while (performance.now() - started < timeout) {
    const tasks = Array.from(root.querySelectorAll<HTMLImageElement>('img'))
      .map((image) => imageLoadTasks.get(image))
      .filter((task): task is ImageLoadTask => Boolean(task))
    if (!tasks.length) return
    const remaining = Math.max(0, timeout - (performance.now() - started))
    await Promise.race([
      Promise.all(tasks.map((task) => task.promise)),
      new Promise<void>((resolve) => window.setTimeout(resolve, remaining))
    ])
  }
}

function scheduleRender(): void {
  if (renderTimer) return
  renderTimer = setTimeout(() => {
    renderTimer = null
    void renderNow()
  }, RENDER_WINDOW)
}

watch(
  [source, () => Boolean(props.streaming), () => Boolean(props.complete), () => theme.resolved],
  scheduleRender
)
watch(imageSources, scheduleImageSync, { flush: 'post' })
watch(() => chatView.codeMode, scheduleCodeNumberSync, { flush: 'post' })

let mermaidReady: Promise<MermaidRuntime> | null = null

function applyMermaidTheme(runtime: MermaidRuntime): void {
  runtime.initialize({
    startOnLoad: false,
    securityLevel: 'strict',
    theme: 'dark' === theme.resolved ? 'dark' : 'default',
    flowchart: { htmlLabels: false, useMaxWidth: true },
    sequence: { useMaxWidth: true },
    gantt: { useMaxWidth: true }
  })
}

function loadMermaid(): Promise<MermaidRuntime> {
  if (mermaidReady) return mermaidReady
  mermaidReady = loadVditorScript('js/mermaid/mermaid.min.js?v=11.6.0', 'fsBotVditorMermaid', () =>
    Boolean(window.mermaid)
  ).then(() => {
    if (!window.mermaid) throw new Error('Mermaid 运行时未加载')
    applyMermaidTheme(window.mermaid)
    return window.mermaid
  })
  mermaidReady.catch(() => {
    mermaidReady = null
  })
  return mermaidReady
}

let chartsReady: Promise<EChartsRuntime> | null = null

function exportChartOption(option: Record<string, unknown>): Record<string, unknown> {
  const compactGrid = (grid: unknown): Record<string, unknown> => ({
    ...(grid && 'object' === typeof grid ? grid : {}),
    bottom: 16,
    containLabel: true
  })
  return {
    ...option,
    animation: false,
    grid: Array.isArray(option.grid)
      ? option.grid.map((grid) => compactGrid(grid))
      : compactGrid(option.grid)
  }
}

function loadECharts(): Promise<EChartsRuntime> {
  if (chartsReady) return chartsReady
  chartsReady = import('echarts').then((runtime) => ({ init: runtime.init }))
  chartsReady.catch(() => {
    chartsReady = null
  })
  return chartsReady
}

let mermaidId = 0

async function renderMermaid(block: HTMLElement, sequence: number): Promise<void> {
  const runtime = await loadMermaid()
  if (disposed || sequence !== renderSequence || !block.isConnected) return
  const id = `fsBotMermaid${Date.now()}${++mermaidId}`
  try {
    applyMermaidTheme(runtime)
    const rendered = await Promise.resolve(runtime.render(id, diagramSource(block)))
    if (disposed || sequence !== renderSequence || !block.isConnected) return
    const svg = 'string' === typeof rendered ? rendered : rendered.svg
    const safe = sanitizeMermaidSvg(svg)
    if (!safe) throw new Error('Mermaid 输出为空')
    block.innerHTML = safe
    block.dataset.state = 'ready'
  } finally {
    // Mermaid 渲染失败时会把炸弹图追加到 body，流式输出每次重试都会再挂一个。
    document.getElementById(`d${id}`)?.remove()
  }
}

/** 清掉流式重试和历史渲染留下的 Mermaid 错误图。 */
function removeMermaidErrorArtifacts(): void {
  document
    .querySelectorAll<HTMLElement>('body > [id^="dfsBotMermaid"]')
    .forEach((element) => element.remove())
}

async function renderECharts(block: HTMLElement, sequence: number): Promise<void> {
  const runtime = await loadECharts()
  if (disposed || sequence !== renderSequence || !block.isConnected) return
  const option = parseEChartsOption(diagramSource(block))
  block.querySelector('.fs-diagram-source')?.remove()
  // 先切到 ready 让 CSS 给 ECharts 固定画布尺寸，再初始化，避免先用占位高度布局。
  block.dataset.state = 'ready'
  const chart = runtime.init(block, 'dark' === theme.resolved ? 'dark' : null)
  const exportChart = async (width: number, height: number): Promise<string> => {
    const host = document.createElement('div')
    host.style.cssText = `position:fixed;left:-100000px;top:0;width:${width}px;height:${height}px;visibility:hidden;pointer-events:none;`
    host.setAttribute('aria-hidden', 'true')
    document.body.appendChild(host)
    const exportInstance = runtime.init(host, null, { renderer: 'svg' })
    try {
      exportInstance.setOption(exportChartOption(option))
      await new Promise<void>((resolve) =>
        requestAnimationFrame(() => requestAnimationFrame(() => resolve()))
      )
      const svg = host.querySelector('svg')
      if (!svg) {
        return exportInstance.getDataURL({
          type: 'png',
          pixelRatio: 2,
          backgroundColor: '#ffffff'
        })
      }
      const serialized = new XMLSerializer().serializeToString(svg)
      const source = `data:image/svg+xml;charset=utf-8,${encodeURIComponent(serialized)}`
      const image = new Image()
      await new Promise<void>((resolve, reject) => {
        image.onload = () => resolve()
        image.onerror = () => reject(new Error('ECharts SVG 转换失败'))
        image.src = source
      })
      const canvas = document.createElement('canvas')
      canvas.width = width * 2
      canvas.height = height * 2
      const context = canvas.getContext('2d')
      if (!context) throw new Error('ECharts 导出画布不可用')
      context.fillStyle = '#ffffff'
      context.fillRect(0, 0, canvas.width, canvas.height)
      context.drawImage(image, 0, 0, canvas.width, canvas.height)
      return canvas.toDataURL('image/png')
    } finally {
      exportInstance.dispose()
      host.remove()
    }
  }
  ;(
    block as HTMLElement & {
      __fsBotECharts?: EChartsInstance
      __fsBotEChartsExport?: (width: number, height: number) => Promise<string>
    }
  ).__fsBotECharts = chart
  ;(
    block as HTMLElement & {
      __fsBotEChartsExport?: (width: number, height: number) => Promise<string>
    }
  ).__fsBotEChartsExport = exportChart
  // 导出会直接读取 canvas：关闭动画并在下一帧后返回，避免截到数值尚未绘制的空图表。
  chart.setOption({ ...option, animation: false })
  await new Promise<void>((resolve) =>
    requestAnimationFrame(() => requestAnimationFrame(() => resolve()))
  )
  if (disposed || sequence !== renderSequence || !block.isConnected) return
  const observer = new ResizeObserver(() => chart.resize())
  observer.observe(block)
  const previous = chartCleanup
  chartCleanup = () => {
    observer.disconnect()
    chart.dispose()
    previous?.()
  }
}

async function renderDiagrams(root: HTMLElement, sequence: number): Promise<void> {
  const jobs: Promise<void>[] = []
  const streamInProgress = Boolean(props.streaming)
  const handleError = (block: HTMLElement, error: unknown): void => {
    if (disposed || sequence !== renderSequence) return
    // 流式输出或未正常完成时 JSON 往往只到一半；保持 pending，不提前标红。
    if (streamInProgress || false === props.complete) {
      block.dataset.state = 'pending'
      block.removeAttribute('title')
      return
    }
    markDiagramError(block, error)
  }
  root.querySelectorAll<HTMLElement>('.fs-mermaid-block').forEach((block) => {
    jobs.push(renderMermaid(block, sequence).catch((error) => handleError(block, error)))
  })
  root.querySelectorAll<HTMLElement>('.fs-echarts-block').forEach((block) => {
    jobs.push(renderECharts(block, sequence).catch((error) => handleError(block, error)))
  })
  await Promise.all(jobs)
  if (sequence !== renderSequence) return
}

function disposeCharts(): void {
  chartCleanup?.()
  chartCleanup = null
}

/**
 * Vditor 输出的是普通 table。这里把每个表格移进真正的 ElScrollbar，
 * 窄窗口下只横向滚动表格，不再撑宽或裁切整条消息。
 */
function mountTableScrollers(root: HTMLElement): void {
  root.querySelectorAll('table').forEach((table) => {
    if (!table.parentNode) return
    const container = document.createElement('div')
    container.className = 'chat-markdown-table'
    table.replaceWith(container)
    tableScrollers.push(container)
    renderVNode(
      h(
        ElScrollbar,
        { class: 'chat-markdown-scroll' },
        {
          default: () =>
            h('div', {
              class: 'chat-markdown-table-content',
              innerHTML: table.outerHTML
            })
        }
      ),
      container
    )
  })
}

function disposeTableScrollers(): void {
  tableScrollers.splice(0).forEach((container) => renderVNode(null, container))
}

function codeLanguageLabel(code: HTMLElement): string {
  const language = Array.from(code.classList)
    .find((name) => name.startsWith('language-'))
    ?.slice('language-'.length)
  return language || '代码'
}

/**
 * Vditor 的代码块默认在 code 元素上做原生滚动。这里把代码块交给 ElScrollbar：
 * 横竖滚动条和主题保持一致；语言类型与复制按钮固定在标题栏中，不随代码滚动。
 */
function mountCodeScrollers(root: HTMLElement): void {
  root.querySelectorAll<HTMLElement>('pre').forEach((pre) => {
    const code = pre.querySelector<HTMLElement>(':scope > code')
    if (!code || !pre.parentNode) return

    const container = document.createElement('div')
    container.className = 'chat-markdown-code'
    const maxHeight =
      code.style.maxHeight === VDITOR_CODE_RENDER_SKIP_HEIGHT ? '' : code.style.maxHeight
    const language = codeLanguageLabel(code)
    pre.querySelector<HTMLElement>(':scope > .vditor-copy')?.remove()
    code.style.removeProperty('max-height')

    pre.replaceWith(container)
    codeScrollers.push(container)
    renderVNode(
      h('div', { class: 'chat-markdown-code-shell' }, [
        h('div', { class: 'chat-markdown-code-header' }, [
          h('span', { class: 'chat-markdown-code-type' }, [
            h('span', { class: 'chat-markdown-code-dot', 'aria-hidden': 'true' }),
            language
          ]),
          h(
            'button',
            {
              type: 'button',
              class: 'chat-markdown-code-copy-button',
              'data-code-copy': '',
              title: '复制代码',
              'aria-label': '复制代码'
            },
            [
              h('svg', { viewBox: '0 0 16 16', width: 13, height: 13, 'aria-hidden': 'true' }, [
                h('rect', {
                  x: 5,
                  y: 5,
                  width: 7.5,
                  height: 8,
                  rx: 1.3,
                  fill: 'none',
                  stroke: 'currentColor',
                  'stroke-width': 1.2
                }),
                h('path', {
                  d: 'M3.5 10.7V3.8c0-.7.6-1.3 1.3-1.3h5.7',
                  fill: 'none',
                  stroke: 'currentColor',
                  'stroke-width': 1.2,
                  'stroke-linecap': 'round'
                })
              ]),
              h('span', { class: 'chat-markdown-code-copy-label' }, '复制')
            ]
          )
        ]),
        h(
          ElScrollbar,
          {
            class: 'chat-markdown-code-scroll',
            maxHeight: maxHeight || undefined
          },
          {
            default: () =>
              h('div', {
                class: 'chat-markdown-code-content',
                innerHTML: pre.outerHTML
              })
          }
        )
      ]),
      container
    )
  })
}

function disposeCodeScrollers(): void {
  codeScrollers.splice(0).forEach((container) => renderVNode(null, container))
}

/**
 * Vditor 只在渲染当下按 white-space 计算行号高度。
 * 切换自动换行或代码区宽度变化后，需要重新按每条逻辑代码行的实际视觉高度同步行号块。
 */
function syncCodeLineNumbers(root?: HTMLElement): void {
  const target = root ?? rootRef.value
  if (!target) return
  target
    .querySelectorAll<HTMLElement>('.chat-markdown-code-content pre > code.vditor-linenumber')
    .forEach((code) => {
      const rows = Array.from(
        code.querySelectorAll<HTMLElement>(':scope > .vditor-linenumber__rows > span')
      )
      if (!rows.length) return

      const style = getComputedStyle(code)
      if (style.whiteSpace !== 'pre-wrap' && style.whiteSpace !== 'pre-line') {
        rows.forEach((row) => row.style.removeProperty('height'))
        return
      }

      const clone = code.cloneNode(true) as HTMLElement
      clone
        .querySelectorAll('.vditor-linenumber__temp, .vditor-linenumber__rows')
        .forEach((element) => element.remove())
      const lines = String(clone.textContent ?? '').split(/\r\n|\r|\n/)
      if (lines.at(-1) === '') lines.pop()
      if (lines.length !== rows.length) return

      const width =
        code.clientWidth -
        Number.parseFloat(style.paddingLeft) -
        Number.parseFloat(style.paddingRight)
      if (!Number.isFinite(width) || width <= 0) return

      const measure = document.createElement('div')
      Object.assign(measure.style, {
        position: 'fixed',
        top: '0',
        left: '-100000px',
        width: `${width}px`,
        visibility: 'hidden',
        pointerEvents: 'none',
        whiteSpace: 'pre-wrap',
        wordBreak: 'break-word',
        overflowWrap: 'anywhere',
        boxSizing: 'border-box',
        fontFamily: style.fontFamily,
        fontSize: style.fontSize,
        fontStyle: style.fontStyle,
        fontWeight: style.fontWeight,
        letterSpacing: style.letterSpacing,
        lineHeight: style.lineHeight,
        tabSize: style.tabSize
      })
      document.body.appendChild(measure)
      rows.forEach((row, index) => {
        measure.textContent = lines[index] || '\u00a0'
        row.style.height = `${Math.ceil(measure.getBoundingClientRect().height)}px`
      })
      measure.remove()
    })
}

function scheduleCodeNumberSync(): void {
  if (codeNumberSyncFrame) return
  codeNumberSyncFrame = requestAnimationFrame(() => {
    codeNumberSyncFrame = 0
    syncCodeLineNumbers()
  })
}

function observeCodeLineNumbers(root: HTMLElement): void {
  codeNumberResizeObserver?.disconnect()
  if (typeof ResizeObserver === 'undefined') return
  codeNumberResizeObserver = new ResizeObserver(scheduleCodeNumberSync)
  root
    .querySelectorAll<HTMLElement>('.chat-markdown-code-content')
    .forEach((content) => codeNumberResizeObserver?.observe(content))
}

/**
 * 正文里的绝对路径默认是普通文本。这里只包一层轻量 span，给鼠标悬停与键盘聚焦提供
 * 可样式化的落点，不改 Markdown 文本本身；链接、代码块与图片由各自原有逻辑处理。
 */
function mountLocalPaths(root: HTMLElement): void {
  const walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT)
  const nodes: Text[] = []
  let current = walker.nextNode()
  while (current) {
    const parent = current.parentElement
    if (parent && !parent.closest('a, pre, script, style, .chat-image-frame')) {
      nodes.push(current as Text)
    }
    current = walker.nextNode()
  }
  nodes.forEach((node) => {
    const matches = localPathsInText(node.data)
    if (!matches.length) return
    const fragment = document.createDocumentFragment()
    let cursor = 0
    matches.forEach((match) => {
      if (match.start > cursor) {
        fragment.append(document.createTextNode(node.data.slice(cursor, match.start)))
      }
      const link = document.createElement('span')
      link.className = 'chat-local-path'
      link.dataset.chatPath = match.path
      link.setAttribute('role', 'link')
      link.tabIndex = 0
      link.title = '打开文件；右键查看更多操作'
      link.textContent = node.data.slice(match.start, match.end)
      fragment.append(link)
      cursor = match.end
    })
    if (cursor < node.data.length) {
      fragment.append(document.createTextNode(node.data.slice(cursor)))
    }
    node.replaceWith(fragment)
  })
}

function disposeCodeLineNumbers(): void {
  codeNumberResizeObserver?.disconnect()
  codeNumberResizeObserver = null
  if (codeNumberSyncFrame) {
    cancelAnimationFrame(codeNumberSyncFrame)
    codeNumberSyncFrame = 0
  }
}

async function renderNow(): Promise<void> {
  const host = renderRef.value
  if (!host || disposed) return
  fileContextMenuRef.value?.close()
  const sequence = ++renderSequence
  removeMermaidErrorArtifacts()
  disposeCharts()
  disposeTableScrollers()
  disposeCodeScrollers()
  disposeCodeLineNumbers()
  disposeImageTasks()
  const next = document.createElement('div')
  next.className = 'chat-markdown-text'
  host.replaceChildren(next)
  if (!source.value.trim()) return
  try {
    await Vditor.preview(next, source.value, {
      mode: 'dark' === theme.resolved ? 'dark' : 'light',
      lang: 'zh_CN',
      cdn: vditorCdn(),
      theme: {
        current: 'dark' === theme.resolved ? 'dark' : 'light'
      },
      hljs: {
        enable: true,
        lineNumber: true,
        style: 'dark' === theme.resolved ? 'github-dark' : 'github'
      },
      transform: prepareImageHtml,
      after: () => removeInlineEventHandlers(next)
    })
    if (sequence !== renderSequence || disposed) return
    syncImages(next)
    mountLocalPaths(next)
    mountTableScrollers(next)
    mountCodeScrollers(next)
    observeCodeLineNumbers(next)
    scheduleCodeNumberSync()
    await renderDiagrams(next, sequence)
  } catch (error) {
    if (sequence !== renderSequence || disposed) return
    next.classList.add('chat-markdown-error')
    next.textContent = `Markdown 渲染失败：${
      error instanceof Error ? error.message : String(error)
    }`
  }
}

onMounted(scheduleRender)

onBeforeUnmount(() => {
  disposed = true
  renderSequence++
  removeMermaidErrorArtifacts()
  if (resolveTimer) clearTimeout(resolveTimer)
  if (renderTimer) clearTimeout(renderTimer)
  if (imageSyncFrame) cancelAnimationFrame(imageSyncFrame)
  disposeImageTasks()
  disposeCharts()
  disposeTableScrollers()
  disposeCodeScrollers()
  disposeCodeLineNumbers()
})

/** 给预览窗口导出用：先确保当前 Markdown 已渲染，再生成自包含的快照。 */
async function ensureRenderedRoot(waitForImages = false): Promise<HTMLElement> {
  if (renderTimer) {
    window.clearTimeout(renderTimer)
    renderTimer = null
  }
  await resolve(props.content)
  await resolveLocal(props.content)
  if (renderTimer) {
    window.clearTimeout(renderTimer)
    renderTimer = null
  }
  await renderNow()
  await nextTick()
  if (waitForImages) await waitForImageHydration()
  const root = renderRef.value?.querySelector<HTMLElement>('.chat-markdown-text')
  if (!root) throw new Error('回复尚未渲染完成')
  return root
}

async function buildExportHtml(): Promise<string> {
  return renderedMessageHtml(await ensureRenderedRoot(true))
}

/** TXT 导出使用当前渲染结果，保留段落、列表、代码和表格的可读换行。 */
async function buildPlainText(): Promise<string> {
  const root = await ensureRenderedRoot()
  return root.innerText.replace(/\n{3,}/g, '\n\n').trim()
}

defineExpose({ buildExportHtml, buildPlainText })

function openPreview(event: MouseEvent): void {
  const image = (event.target as Element | null)?.closest?.('img')
  if (!image || !rootRef.value) return
  const images = Array.from(rootRef.value.querySelectorAll('img')).filter(
    (item) => item.dataset.imageState === 'ready'
  )
  const index = images.indexOf(image as HTMLImageElement)
  if (index < 0) return
  preview.value = {
    list: images.map((item) => item.getAttribute('src') ?? ''),
    index
  }
}

function onClick(event: MouseEvent): void {
  if (onCodeCopy(event)) return
  const localPathElement = (event.target as Element | null)?.closest?.<HTMLElement>(
    '[data-chat-path]'
  )
  const localPathValue = localPathElement?.dataset.chatPath ?? ''
  if (localPathValue) {
    event.preventDefault()
    void FileActionUtil.open(String(props.projectId ?? ''), localPathValue)
    return
  }
  const anchor = (event.target as Element | null)?.closest?.('a')
  if (anchor) {
    const href = anchor.getAttribute('href') ?? ''
    const path = FileActionUtil.localPath(href)
    if (path) {
      event.preventDefault()
      void FileActionUtil.open(String(props.projectId ?? ''), path)
      return
    }
    if (href && !href.startsWith('#')) {
      event.preventDefault()
      window.open(href, '_blank', 'noopener,noreferrer')
      return
    }
  }
  openPreview(event)
}

/** 键盘聚焦路径后按 Enter / 空格，与鼠标左键打开保持一致 */
function onKeydown(event: KeyboardEvent): void {
  const element = (event.target as Element | null)?.closest?.<HTMLElement>('[data-chat-path]')
  const path = element?.dataset.chatPath ?? ''
  if (!path || ('Enter' !== event.key && ' ' !== event.key)) return
  event.preventDefault()
  void FileActionUtil.open(String(props.projectId ?? ''), path)
}

/** 图片容器失败态会盖一张占位图，右键落点要映射回下面记录图片序号的真实 img */
function contextImage(target: Element | null): HTMLImageElement | null {
  const image = target?.closest?.('img') as HTMLImageElement | null
  if (!image) return null
  if (!image.classList.contains('chat-image-placeholder')) return image
  return (
    image.closest('.chat-image-frame')?.querySelector<HTMLImageElement>('.chat-image-real') ?? null
  )
}

/** 图片右键目标：本机图片复用文件动作；知识库与网页图片使用实际展示地址打开或复制 */
function imageContextTarget(image: HTMLImageElement): FileContextTarget | null {
  const index = Number(image.dataset.imageIndex)
  if (index >= 0) {
    const ref = imageRefs.value[index]
    if (!ref) return null
    if (ref.localPath) {
      return {
        kind: 'local',
        name: ref.name || pathName(ref.localPath),
        path: ref.localPath,
        image: true
      }
    }
    const url = ref.knowledgeId ? (urls.value[ref.knowledgeId] ?? '') : ref.href
    if (!/^https?:/i.test(url)) return null
    return {
      kind: 'remote',
      name: ref.name || pathName(url.split(/[?#]/)[0] || url) || '图片',
      url,
      image: true
    }
  }

  const source = image.dataset.imageSource || image.currentSrc || image.src
  if (!/^https?:/i.test(source)) return null
  return {
    kind: 'remote',
    name: imageDisplayName(image),
    url: source,
    image: true
  }
}

/** 链接末段做菜单标题；真实路径仍完整保留在 target.path 中 */
function pathName(path: string): string {
  const trimmed = String(path ?? '').replace(/[\\/]+$/, '')
  return trimmed.split(/[\\/]/).pop() || path
}

/** 右键坐标所在的文本节点与字符位置：用于识别没有包装成链接的普通路径文本 */
function textPointAt(x: number, y: number): { text: string; offset: number } | null {
  const caretDocument = document as Document & {
    caretRangeFromPoint?: (x: number, y: number) => Range | null
    caretPositionFromPoint?: (x: number, y: number) => { offsetNode: Node; offset: number } | null
  }
  const range = caretDocument.caretRangeFromPoint?.(x, y)
  if (range?.startContainer.nodeType === Node.TEXT_NODE) {
    return {
      text: range.startContainer.textContent ?? '',
      offset: range.startOffset
    }
  }
  const position = caretDocument.caretPositionFromPoint?.(x, y)
  if (position?.offsetNode.nodeType === Node.TEXT_NODE) {
    return {
      text: position.offsetNode.textContent ?? '',
      offset: position.offset
    }
  }
  return null
}

/**
 * 正文里的链接随 Vditor 重绘，不给每个 anchor 单独绑事件，统一在根节点代理右键。
 * Markdown 链接与正文里直接显示的绝对路径都给出文件动作；http(s) / mailto 等外部
 * 链接给出浏览器打开与复制链接。
 */
function onContextMenu(event: MouseEvent): void {
  const image = contextImage(event.target as Element | null)
  if (image) {
    const target = imageContextTarget(image)
    if (target) {
      fileContextMenuRef.value?.open(event, target, String(props.projectId ?? ''))
      return
    }
  }
  const anchor = (event.target as Element | null)?.closest?.('a')
  const pathElement = (event.target as Element | null)?.closest?.<HTMLElement>('[data-chat-path]')
  const href = anchor?.getAttribute('href') ?? ''
  const point = anchor || pathElement ? null : textPointAt(event.clientX, event.clientY)
  const path =
    pathElement?.dataset.chatPath ||
    (anchor
      ? href && !href.startsWith('#')
        ? FileActionUtil.localPath(href)
        : ''
      : point
        ? localPathAt(point.text, point.offset)
        : '')
  if (!path && (!anchor || !href || href.startsWith('#'))) return
  const target: FileContextTarget = path
    ? { kind: 'local', name: pathName(path), path }
    : { kind: 'remote', name: anchor?.textContent?.trim() || href, url: href }
  fileContextMenuRef.value?.open(event, target, String(props.projectId ?? ''))
}

function onCodeCopy(event: MouseEvent): boolean {
  const target = event.target as Element | null
  const button = target?.closest?.<HTMLElement>('[data-code-copy]')
  if (button) {
    const code =
      button.closest('.chat-markdown-code')?.querySelector('pre > code')?.textContent ?? ''
    const label = button.querySelector<HTMLElement>('.chat-markdown-code-copy-label')
    event.preventDefault()
    void navigator.clipboard
      .writeText(code.replace(/\n$/, ''))
      .then(() => {
        button.classList.add('is-copied')
        button.setAttribute('aria-label', '已复制代码')
        button.setAttribute('title', '已复制代码')
        if (label) label.textContent = '已复制'
        window.setTimeout(() => {
          if (!button.isConnected) return
          button.classList.remove('is-copied')
          button.setAttribute('aria-label', '复制代码')
          button.setAttribute('title', '复制代码')
          if (label) label.textContent = '复制'
        }, 1500)
      })
      .catch(() => {})
    return true
  }

  const legacyButton = target?.closest?.('.vditor-copy')
  if (!legacyButton) return false
  const code =
    legacyButton.closest('.chat-markdown-code')?.querySelector('pre > code')?.textContent ??
    legacyButton.closest('pre')?.querySelector(':scope > code')?.textContent ??
    ''
  event.preventDefault()
  void navigator.clipboard
    .writeText(code.replace(/\n$/, ''))
    .then(() => {
      legacyButton.querySelector('[aria-label]')?.setAttribute('aria-label', '已复制')
    })
    .catch(() => {})
  return true
}
</script>

<template>
  <div
    ref="rootRef"
    class="chat-markdown"
    :class="{
      'is-table-wrap': 'wrap' === chatView.tableMode,
      'is-code-wrap': 'wrap' === chatView.codeMode,
      'is-large': large
    }"
    :style="typographyStyle"
    @click="onClick"
    @contextmenu="onContextMenu"
    @keydown="onKeydown"
  >
    <div ref="renderRef" class="chat-markdown-render" />
    <FileContextMenu ref="fileContextMenuRef" />
    <el-image-viewer
      v-if="preview"
      :url-list="preview.list"
      :initial-index="preview.index"
      teleported
      @close="preview = null"
    />
  </div>
</template>

<style lang="scss" scoped>
/* Vditor 负责 Markdown 结构，气泡仍保持原有正文尺寸与紧凑间距 */
.chat-markdown {
  display: block;
  width: 100%;
  height: auto;
  min-width: 0;
  font-size: var(--chat-bubble-font-size, 13px);
  line-height: var(--chat-bubble-line-height, 1.7);
  word-break: break-word;
  color: var(--el-text-color-primary);

  .chat-markdown-render,
  :deep(.chat-markdown-text) {
    display: block;
    width: 100%;
    height: auto;
    min-height: 0;
    max-height: none;
    overflow: visible;
  }

  :deep(.chat-markdown-text) {
    overflow: visible;
    font-size: var(--chat-bubble-font-size, 13px);
    line-height: var(--chat-bubble-line-height, 1.7);
    color: var(--el-text-color-primary);

    > :first-child {
      margin-top: 0 !important;
    }

    > :last-child {
      margin-bottom: 0 !important;
    }

    p {
      margin: 0 0 8px;
    }

    h1,
    h2,
    h3,
    h4,
    h5,
    h6 {
      margin: 12px 0 6px;
      font-weight: 600;
      line-height: 1.4;
    }

    h1 {
      font-size: 1.23em;
    }

    h2 {
      font-size: 1.15em;
    }

    h3,
    h4,
    h5,
    h6 {
      font-size: 1.08em;
    }

    ul,
    ol {
      margin: 0 0 8px;
      padding-left: 20px;
    }

    li {
      margin: 2px 0;
    }

    blockquote {
      margin: 0 0 8px;
      padding: 2px 0 2px 10px;
      border-left: solid 3px var(--el-border-color);
      color: var(--el-text-color-secondary);
    }

    a {
      color: var(--el-color-primary);
      text-decoration: none;

      &:hover {
        text-decoration: underline;
      }
    }

    .chat-local-path {
      border-radius: 3px;
      transition:
        color 0.15s ease,
        background-color 0.15s ease;

      &:hover,
      &:focus-visible {
        outline: none;
        cursor: pointer;
        color: var(--el-color-primary-dark-2);
        background: var(--el-color-primary-light-9);
        text-decoration: underline solid currentColor;
        text-underline-offset: 2px;
      }
    }

    hr {
      margin: 10px 0;
      border: none;
      border-top: solid 1px var(--el-border-color-lighter);
    }

    img {
      max-width: 100%;
      height: auto;
      border-radius: 6px;
      cursor: zoom-in;
    }

    .chat-image-frame {
      position: relative;
      display: inline-block;
      width: min(100%, 320px);
      max-width: 100%;
      vertical-align: top;
      line-height: 0;

      &[data-image-state='ready'] {
        width: auto;
      }
    }

    .chat-image-placeholder {
      display: block;
      width: 100%;
      max-width: 100%;
      height: auto;
      cursor: default;
    }

    .chat-image-real {
      position: absolute;
      inset: 0;
      width: 100%;
      height: 100%;
      visibility: hidden;
      opacity: 0;
      pointer-events: none;
      object-fit: contain;
    }

    .chat-image-frame[data-image-state='ready'] {
      .chat-image-real {
        position: static;
        width: auto;
        max-width: 100%;
        height: auto;
        visibility: visible;
        opacity: 1;
        pointer-events: auto;
        cursor: zoom-in;
      }
    }

    .chat-image-frame[data-image-state='error'] .chat-image-real {
      display: none;
    }

    pre {
      border: solid 1px var(--el-border-color-lighter);
      border-radius: 8px;
      background: var(--el-fill-color-light);
    }

    table {
      display: table;
      width: max-content;
      min-width: 100%;
      margin: 0 0 8px;
      border-collapse: collapse;
      table-layout: auto;
    }

    th,
    td {
      padding: 4px 8px;
      border: solid 1px var(--el-border-color-lighter);
      font-size: 0.92em;
      text-align: left;
      word-break: break-word;
      white-space: nowrap;
    }

    th {
      font-weight: 600;
      background: var(--el-fill-color-light);
    }
  }

  :deep(.chat-markdown-error) {
    padding: 8px 10px;
    border: solid 1px var(--el-color-danger-light-5);
    border-radius: 8px;
    color: var(--el-color-danger);
    white-space: pre-wrap;
  }

  :deep(.fs-diagram-block) {
    margin: 14px 0 18px;
    padding: 12px;
    border: solid 1px var(--el-border-color-lighter);
    border-radius: 8px;
    overflow: auto;
    background: var(--el-fill-color-blank);

    &[data-state='pending'] {
      min-height: 72px;
    }

    &[data-state='error'] {
      border-color: var(--el-color-danger-light-5);
    }

    .fs-diagram-source {
      margin: 0;
      border: none;
      background: transparent;
      font-size: 12px;
    }

    svg {
      display: block;
      max-width: 100%;
      height: auto;
      margin: 0 auto;
    }
  }

  :deep(.fs-echarts-block) {
    &[data-state='ready'] {
      height: 440px;
      min-height: 380px;
      padding: 12px 12px 16px;
    }
  }

  :deep(.chat-markdown-table) {
    width: 100%;
    min-width: 0;
    max-width: 100%;
    margin: 0 0 8px;
  }

  :deep(.chat-markdown-scroll) {
    width: 100%;
    height: auto;

    .el-scrollbar__view {
      min-width: 100%;
    }
  }

  :deep(.chat-markdown-table-content) {
    width: max-content;
    min-width: 100%;

    table {
      width: max-content;
      min-width: 100%;
      margin: 0;
    }
  }

  :deep(.chat-markdown-code) {
    width: 100%;
    min-width: 0;
    max-width: 100%;
    margin: 0 0 8px;
  }

  :deep(.chat-markdown-code-shell) {
    position: relative;
    width: 100%;
    min-width: 0;
    overflow: hidden;
    border: 1px solid var(--el-border-color-lighter);
    border-radius: 8px;
    background: var(--el-fill-color-light);
  }

  :deep(.chat-markdown-code-header) {
    display: flex;
    min-height: 32px;
    align-items: center;
    justify-content: space-between;
    gap: 12px;
    padding: 0 8px 0 11px;
    border-bottom: 1px solid var(--el-border-color-lighter);
    background: var(--el-fill-color-light);
  }

  :deep(.chat-markdown-code-type) {
    display: inline-flex;
    min-width: 0;
    align-items: center;
    gap: 7px;
    overflow: hidden;
    color: var(--el-text-color-secondary);
    font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
    font-size: 11px;
    font-weight: 500;
    line-height: 1;
    white-space: nowrap;
    text-overflow: ellipsis;
  }

  :deep(.chat-markdown-code-dot) {
    flex: none;
    width: 6px;
    height: 6px;
    border-radius: 50%;
    background: var(--el-color-primary);
    box-shadow: 0 0 0 3px color-mix(in srgb, var(--el-color-primary) 11%, transparent);
  }

  :deep(.chat-markdown-code-copy-button) {
    display: inline-flex;
    flex: none;
    height: 24px;
    align-items: center;
    gap: 5px;
    padding: 0 7px;
    border: 0;
    border-radius: 5px;
    background: transparent;
    color: var(--el-text-color-secondary);
    font: inherit;
    font-size: 11.5px;
    line-height: 1;
    cursor: pointer;
    transition:
      color 0.16s,
      background-color 0.16s;

    &:hover,
    &:focus-visible,
    &.is-copied {
      background: color-mix(in srgb, var(--el-bg-color) 72%, transparent);
      color: var(--el-color-primary);
    }

    &:focus-visible {
      outline: 1px solid var(--el-color-primary-light-5);
      outline-offset: 0;
    }
  }

  :deep(.chat-markdown-code-scroll) {
    width: 100%;
    height: auto;
  }

  :deep(.chat-markdown-code-content) {
    width: max-content;
    min-width: 100%;

    pre {
      width: max-content;
      min-width: 100%;
      margin: 0;
      border: 0;
      border-radius: 0;
      background: transparent;

      > code {
        overflow: visible;
      }
    }
  }

  &.is-code-wrap {
    :deep(.chat-markdown-code-content) {
      width: 100%;
      min-width: 0;
      max-width: 100%;

      pre {
        width: 100%;
        min-width: 0;
        max-width: 100%;
      }

      pre > code {
        max-width: 100%;
        white-space: pre-wrap;
        word-break: break-word;
        overflow-wrap: anywhere;
      }
    }
  }

  &.is-table-wrap {
    :deep(.chat-markdown-text) {
      table {
        width: 100%;
        min-width: 100%;
        max-width: 100%;
        table-layout: auto;
      }

      th,
      td {
        min-width: 56px;
        white-space: normal;
        word-break: break-word;
        overflow-wrap: anywhere;
      }
    }

    :deep(.chat-markdown-table-content) {
      width: 100%;
      min-width: 0;
      max-width: 100%;

      table {
        width: 100%;
        min-width: 100%;
        max-width: 100%;
      }
    }
  }

  &.is-large {
    font-size: var(--chat-markdown-font-size, 15px);
    line-height: var(--chat-markdown-line-height, 1.8);

    :deep(.chat-markdown-text) {
      font-size: var(--chat-markdown-font-size, 15px);
      line-height: var(--chat-markdown-line-height, 1.8);

      p {
        margin-bottom: 0.74em;
      }

      h1 {
        margin: 1.45em 0 0.8em;
        font-size: 1.6em;
      }

      h2 {
        margin: 1.35em 0 0.66em;
        font-size: 1.33em;
      }

      h3,
      h4,
      h5,
      h6 {
        margin: 1.15em 0 0.54em;
        font-size: 1.13em;
      }

      th,
      td {
        padding: 7px 10px;
        font-size: 0.93em;
      }
    }
  }
}
</style>
