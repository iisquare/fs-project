<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'
import Vditor from 'vditor'
import 'vditor/dist/index.css'
import ChatMarkdown from '@renderer/components/Chat/ChatMarkdown.vue'
import ChatDisplayMenu from '@renderer/components/Chat/ChatDisplayMenu.vue'
import LayoutIcon from '@renderer/components/Layout/LayoutIcon.vue'
import { vditorCdn } from '@renderer/core/VditorMarkdown'
import { useThemeStore } from '@renderer/stores/theme'
import type { MessageExportFormat, MessagePreviewPayload } from '../../../../shared/message-export'

interface ChatMarkdownHandle {
  buildExportHtml: () => Promise<string>
  buildPlainText: () => Promise<string>
}

interface ScrollbarHandle {
  setScrollTop: (value: number) => void
  setScrollLeft: (value: number) => void
}

const route = useRoute()
const theme = useThemeStore()
const windowId = String(route.query.windowId ?? '').trim()
const payload = ref<MessagePreviewPayload | null>(null)
const loading = ref(true)
const exporting = ref(false)
const printing = ref(false)
const copied = ref(false)
const markdownRef = ref<ChatMarkdownHandle | null>(null)
const markdownDraft = ref('')
const editorHostRef = ref<HTMLElement | null>(null)
const sourceScrollRef = ref<ScrollbarHandle | null>(null)
const editingMode = ref(false)
let markdownEditor: Vditor | null = null
const DISPLAY_SETTINGS_KEY = 'fs_message_preview_display'
const EDITOR_SPLIT_KEY = 'fs_message_editor_split'
const DEFAULT_DISPLAY_SETTINGS = {
  zoom: 100,
  fontSize: 15,
  lineHeight: 1.8
}

interface DisplaySettings {
  zoom: number
  fontSize: number
  lineHeight: number
}

function boundedNumber(value: unknown, fallback: number, min: number, max: number): number {
  const number = Number(value)
  return Number.isFinite(number) ? Math.min(max, Math.max(min, number)) : fallback
}

function restoreDisplaySettings(): DisplaySettings {
  try {
    const saved = JSON.parse(localStorage.getItem(DISPLAY_SETTINGS_KEY) ?? '{}') as Partial<
      Record<keyof DisplaySettings, unknown>
    >
    return {
      zoom: boundedNumber(saved.zoom, DEFAULT_DISPLAY_SETTINGS.zoom, 75, 200),
      fontSize: boundedNumber(saved.fontSize, DEFAULT_DISPLAY_SETTINGS.fontSize, 13, 24),
      lineHeight: boundedNumber(saved.lineHeight, DEFAULT_DISPLAY_SETTINGS.lineHeight, 1.4, 2.4)
    }
  } catch {
    return { ...DEFAULT_DISPLAY_SETTINGS }
  }
}

const display = reactive<DisplaySettings>(restoreDisplaySettings())
const zoomContentRef = ref<HTMLElement | null>(null)
const zoomContentHeight = ref(0)
const zoomScale = computed(() => display.zoom / 100)
const zoomViewportStyle = computed(() => ({
  height: `${zoomContentHeight.value * zoomScale.value}px`
}))
const zoomContentStyle = computed(() => ({
  width: `${100 / zoomScale.value}%`,
  transform: `scale(${zoomScale.value})`
}))
let zoomResizeObserver: ResizeObserver | null = null

function syncZoomHeight(): void {
  zoomContentHeight.value = zoomContentRef.value?.offsetHeight ?? 0
}

function observeZoomContent(): void {
  zoomResizeObserver?.disconnect()
  zoomResizeObserver = null
  const content = zoomContentRef.value
  if (!content) return
  zoomResizeObserver = new ResizeObserver(syncZoomHeight)
  zoomResizeObserver.observe(content)
  syncZoomHeight()
}

watch(
  display,
  () => {
    localStorage.setItem(DISPLAY_SETTINGS_KEY, JSON.stringify(display))
  },
  { deep: true }
)

watch(
  () => theme.resolved,
  (resolved) => {
    markdownEditor?.setTheme(
      'dark' === resolved ? 'dark' : 'classic',
      'dark' === resolved ? 'dark' : 'light',
      'dark' === resolved ? 'github-dark' : 'github'
    )
  }
)

watch(
  payload,
  async () => {
    await nextTick()
    observeZoomContent()
  },
  { flush: 'post' }
)

const title = computed(() => payload.value?.title || '模型回复')
const currentContent = computed(() => markdownDraft.value)
const draftDirty = computed(
  () => Boolean(payload.value) && markdownDraft.value !== payload.value?.content
)
const draftLineCount = computed(() => markdownDraft.value.split(/\r\n|\r|\n/).length)
const draftCharCount = computed(() => markdownDraft.value.length)
const editorSplitSize = ref(restoreEditorSplit())

watch(
  [title, draftDirty],
  ([nextTitle, dirty]) => {
    document.title = dirty ? `${nextTitle} · 临时修改 - fs-bot` : `${nextTitle} - fs-bot`
  },
  { immediate: true }
)

function restoreEditorSplit(): string {
  const ratio = Number(localStorage.getItem(EDITOR_SPLIT_KEY))
  return `${Number.isFinite(ratio) ? Math.min(70, Math.max(30, ratio)) : 46}%`
}

function saveEditorSplit(_index: number, sizes: number[]): void {
  const total = sizes.reduce((sum, size) => sum + size, 0)
  if (!total) return
  const ratio = Math.round((sizes[0] / total) * 100)
  editorSplitSize.value = `${ratio}%`
  localStorage.setItem(EDITOR_SPLIT_KEY, String(ratio))
}

function errorText(error: unknown): string {
  return error instanceof Error ? error.message : String(error)
}

function filenameStem(): string {
  const now = new Date()
  const part = (value: number): string => String(value).padStart(2, '0')
  return `模型回复-${now.getFullYear()}${part(now.getMonth() + 1)}${part(now.getDate())}-${part(now.getHours())}${part(now.getMinutes())}${part(now.getSeconds())}`
}

async function copyContent(): Promise<void> {
  const content = currentContent.value
  if (!content) return
  try {
    await navigator.clipboard.writeText(content)
    copied.value = true
    window.setTimeout(() => (copied.value = false), 1500)
    ElMessage.success('已复制 Markdown')
  } catch {
    ElMessage.error('复制失败')
  }
}

async function printPreview(): Promise<void> {
  if (!payload.value || !markdownRef.value || printing.value) return
  printing.value = true
  try {
    const html = await markdownRef.value.buildExportHtml()
    const result = await window.ipc.messageExport.print({
      title: title.value,
      html
    })
    if (result.printed) ElMessage.success('已提交打印任务')
  } catch (error) {
    ElMessage.error(`打印失败：${errorText(error)}`)
  } finally {
    printing.value = false
  }
}

function resetDisplaySettings(): void {
  Object.assign(display, DEFAULT_DISPLAY_SETTINGS)
}

function stepDisplaySetting(
  key: keyof DisplaySettings,
  delta: number,
  min: number,
  max: number,
  precision = 0
): void {
  const next = Math.min(max, Math.max(min, Number(display[key]) + delta))
  display[key] = Number(next.toFixed(precision))
}

/** Ctrl + 滚轮：向上放大、向下缩小；普通滚轮仍保持页面滚动。 */
function zoomByWheel(event: WheelEvent): void {
  if (editingMode.value || !event.ctrlKey || !event.deltaY || !payload.value) return
  event.preventDefault()
  stepDisplaySetting('zoom', event.deltaY < 0 ? 5 : -5, 75, 200)
}

function mountMarkdownEditor(): void {
  const host = editorHostRef.value
  if (!host || markdownEditor) return
  markdownEditor = new Vditor(host, {
    mode: 'sv',
    value: markdownDraft.value,
    lang: 'zh_CN',
    cdn: vditorCdn(),
    height: 'auto',
    minHeight: 0,
    width: '100%',
    icon: 'material',
    theme: 'dark' === theme.resolved ? 'dark' : 'classic',
    tab: '  ',
    toolbar: [],
    toolbarConfig: { hide: true, pin: false },
    counter: { enable: false },
    cache: { enable: false, id: 'fs-bot-message-editor' },
    resize: { enable: false },
    outline: { enable: false, position: 'left' },
    preview: {
      mode: 'editor',
      delay: 0,
      actions: []
    },
    link: { isOpen: false },
    image: { isPreview: false },
    input: (value) => {
      markdownDraft.value = value
    },
    after: () => {
      requestAnimationFrame(() => {
        markdownEditor?.focus()
        sourceScrollRef.value?.setScrollLeft(0)
        sourceScrollRef.value?.setScrollTop(0)
        requestAnimationFrame(() => {
          sourceScrollRef.value?.setScrollLeft(0)
          sourceScrollRef.value?.setScrollTop(0)
        })
      })
    }
  })
}

function destroyMarkdownEditor(): void {
  markdownEditor?.destroy()
  markdownEditor = null
}

function startMarkdownEdit(): void {
  if (!payload.value) return
  editingMode.value = true
  void nextTick(mountMarkdownEditor)
}

function exitMarkdownEdit(): void {
  destroyMarkdownEditor()
  editingMode.value = false
  void nextTick(observeZoomContent)
}

function restoreDraft(): void {
  if (!payload.value) return
  markdownDraft.value = payload.value.content
  markdownEditor?.setValue(markdownDraft.value, true)
  void nextTick(() => markdownEditor?.focus())
}

function onMoreAction(command: string | number | object): void {
  const action = String(command)
  if ('copy' === action) {
    void copyContent()
    return
  }
  if ('edit' === action) {
    startMarkdownEdit()
    return
  }
  if ('restore' === action) {
    restoreDraft()
    return
  }
  if ('print' === action) {
    void printPreview()
    return
  }
  if (['pdf', 'docx', 'txt', 'markdown'].includes(action)) void download(action)
}

async function download(format: string | number | object): Promise<void> {
  if (exporting.value || !payload.value || !markdownRef.value) return
  const kind: MessageExportFormat = ['pdf', 'markdown', 'txt'].includes(String(format))
    ? (String(format) as MessageExportFormat)
    : 'docx'
  exporting.value = true
  try {
    const isDocument = 'docx' === kind || 'pdf' === kind
    const content =
      'markdown' === kind
        ? currentContent.value
        : 'txt' === kind
          ? await markdownRef.value.buildPlainText()
          : ''
    const html = isDocument ? await markdownRef.value.buildExportHtml() : ''
    const result = await window.ipc.messageExport.save(
      isDocument
        ? {
            format: kind,
            filename: filenameStem(),
            title: title.value,
            html
          }
        : {
            format: kind,
            filename: filenameStem(),
            title: title.value,
            content
          }
    )
    if (result.path) ElMessage.success(`已导出到 ${result.path}`)
  } catch (error) {
    ElMessage.error(`导出失败：${errorText(error)}`)
  } finally {
    exporting.value = false
  }
}

onMounted(async () => {
  try {
    payload.value = windowId ? await window.ipc.messageWindow.load(windowId) : null
    if (!payload.value) throw new Error('预览内容不存在或窗口已失效')
    markdownDraft.value = payload.value.content
    await nextTick()
  } catch (error) {
    ElMessage.error(errorText(error))
  } finally {
    loading.value = false
  }
})

onBeforeUnmount(() => {
  zoomResizeObserver?.disconnect()
  zoomResizeObserver = null
  destroyMarkdownEditor()
})
</script>

<template>
  <div
    class="message-preview-window"
    :class="{ 'is-markdown-editor': editingMode }"
    @wheel.ctrl="zoomByWheel"
  >
    <header v-if="!editingMode" class="preview-toolbar">
      <div class="preview-heading">
        <span class="preview-mark" aria-hidden="true">
          <LayoutIcon name="chat.document" />
        </span>
        <span class="preview-title">
          <span class="preview-eyebrow">模型回复预览</span>
          <strong>{{ title }}</strong>
        </span>
        <span v-if="draftDirty" class="preview-dirty-badge">
          <span aria-hidden="true" />
          临时修改
        </span>
      </div>

      <div class="preview-formatbar" role="toolbar" aria-label="显示调整">
        <div class="format-stepper" title="缩放，Ctrl + 滚轮可快速调整">
          <span class="format-stepper__label">缩放</span>
          <button
            type="button"
            class="format-step"
            :disabled="display.zoom <= 75"
            aria-label="缩小内容"
            @click="stepDisplaySetting('zoom', -5, 75, 200)"
          >
            <LayoutIcon name="chat.minus" class="control-icon" aria-hidden="true" />
          </button>
          <output>{{ display.zoom }}%</output>
          <button
            type="button"
            class="format-step"
            :disabled="display.zoom >= 200"
            aria-label="放大内容"
            @click="stepDisplaySetting('zoom', 5, 75, 200)"
          >
            <LayoutIcon name="chat.plus" class="control-icon" aria-hidden="true" />
          </button>
        </div>
        <div class="format-stepper">
          <span class="format-stepper__label">字号</span>
          <button
            type="button"
            class="format-step"
            :disabled="display.fontSize <= 13"
            aria-label="减小字号"
            @click="stepDisplaySetting('fontSize', -1, 13, 24)"
          >
            <LayoutIcon name="chat.minus" class="control-icon" aria-hidden="true" />
          </button>
          <output>{{ display.fontSize }} px</output>
          <button
            type="button"
            class="format-step"
            :disabled="display.fontSize >= 24"
            aria-label="增大字号"
            @click="stepDisplaySetting('fontSize', 1, 13, 24)"
          >
            <LayoutIcon name="chat.plus" class="control-icon" aria-hidden="true" />
          </button>
        </div>
        <div class="format-stepper">
          <span class="format-stepper__label">行距</span>
          <button
            type="button"
            class="format-step"
            :disabled="display.lineHeight <= 1.4"
            aria-label="减小行距"
            @click="stepDisplaySetting('lineHeight', -0.1, 1.4, 2.4, 1)"
          >
            <LayoutIcon name="chat.minus" class="control-icon" aria-hidden="true" />
          </button>
          <output>{{ display.lineHeight.toFixed(1) }}</output>
          <button
            type="button"
            class="format-step"
            :disabled="display.lineHeight >= 2.4"
            aria-label="增大行距"
            @click="stepDisplaySetting('lineHeight', 0.1, 1.4, 2.4, 1)"
          >
            <LayoutIcon name="chat.plus" class="control-icon" aria-hidden="true" />
          </button>
        </div>
        <ChatDisplayMenu
          placement="bottom-end"
          label="正文格式设置"
          trigger-label="设置"
          show-reset
          reset-label="恢复默认显示与换行设置"
          @reset="resetDisplaySettings"
        >
          <template #trigger="{ visible, label, shortLabel }">
            <button
              type="button"
              class="preview-control format-select-button"
              :class="{ 'is-active': visible }"
              :title="label"
              :aria-label="label"
              aria-haspopup="menu"
              :aria-expanded="visible"
            >
              <LayoutIcon name="chat.settings" class="control-icon" aria-hidden="true" />
              <span>{{ shortLabel }}</span>
              <LayoutIcon name="chat.chevronDown" class="control-caret" aria-hidden="true" />
            </button>
          </template>
        </ChatDisplayMenu>
      </div>

      <div class="preview-actions" role="toolbar" aria-label="更多预览操作">
        <el-dropdown trigger="click" :disabled="!payload" @command="onMoreAction">
          <el-button class="preview-more" title="更多操作">
            <LayoutIcon name="chat.more" class="control-icon" aria-hidden="true" />
            <span>更多</span>
            <LayoutIcon name="chat.chevronDown" class="control-caret" aria-hidden="true" />
          </el-button>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item command="copy">
                <template #icon>
                  <LayoutIcon name="chat.copy" />
                </template>
                复制 Markdown
              </el-dropdown-item>
              <el-dropdown-item command="edit">
                <template #icon>
                  <LayoutIcon name="chat.edit" />
                </template>
                临时编辑
              </el-dropdown-item>
              <el-dropdown-item v-if="draftDirty" command="restore">
                <template #icon>
                  <LayoutIcon name="chat.restore" />
                </template>
                还原原文
              </el-dropdown-item>
              <el-dropdown-item command="print" :disabled="printing">
                <template #icon>
                  <LayoutIcon name="chat.print" />
                </template>
                {{ printing ? '打印中…' : '打印' }}
              </el-dropdown-item>
              <el-dropdown-item command="pdf" divided :disabled="exporting">
                <template #icon>
                  <LayoutIcon name="menu.pdf" />
                </template>
                导出 PDF
              </el-dropdown-item>
              <el-dropdown-item command="docx" :disabled="exporting">
                <template #icon>
                  <LayoutIcon name="menu.word" />
                </template>
                导出 Word
              </el-dropdown-item>
              <el-dropdown-item command="txt" :disabled="exporting">
                <template #icon>
                  <LayoutIcon name="menu.txt" />
                </template>
                导出纯文本
              </el-dropdown-item>
              <el-dropdown-item command="markdown" :disabled="exporting">
                <template #icon>
                  <LayoutIcon name="menu.markdown" />
                </template>
                导出 Markdown
              </el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
      </div>
    </header>

    <header v-else class="editor-toolbar">
      <div class="editor-heading">
        <span class="editor-mark" aria-hidden="true">
          <LayoutIcon name="chat.edit" />
        </span>
        <span class="editor-title">
          <span class="editor-eyebrow">模型回复</span>
          <strong>Markdown 临时编辑</strong>
        </span>
        <span class="editor-temp-notice" :class="{ 'is-dirty': draftDirty }">
          <span class="editor-temp-dot" aria-hidden="true" />
          {{ draftDirty ? '有临时修改 · 不写回对话' : '临时草稿 · 不写回对话' }}
        </span>
      </div>
      <div class="preview-actions" role="toolbar" aria-label="Markdown 临时编辑操作">
        <el-button class="preview-control" title="完成编辑并保留临时预览" @click="exitMarkdownEdit">
          <LayoutIcon name="chat.back" class="control-icon" aria-hidden="true" />
          <span class="control-label">完成编辑</span>
        </el-button>
        <el-button
          class="preview-control"
          :disabled="!payload || !draftDirty"
          title="恢复为原回复内容"
          @click="restoreDraft"
        >
          <LayoutIcon name="chat.restore" class="control-icon" aria-hidden="true" />
          <span class="control-label">还原原文</span>
        </el-button>
        <el-button class="preview-control" :disabled="!payload" @click="copyContent">
          <LayoutIcon
            :name="copied ? 'chat.check' : 'chat.copy'"
            class="control-icon"
            aria-hidden="true"
          />
          <span class="control-label">{{ copied ? '已复制' : '复制 Markdown' }}</span>
        </el-button>
      </div>
    </header>

    <el-scrollbar v-if="!editingMode" class="preview-scroll">
      <main class="preview-stage">
        <article v-if="payload" class="preview-paper">
          <div class="preview-scale-viewport" :style="zoomViewportStyle">
            <div ref="zoomContentRef" class="preview-scale-content" :style="zoomContentStyle">
              <ChatMarkdown
                v-if="currentContent.trim()"
                ref="markdownRef"
                :content="currentContent"
                :project-id="payload.projectId"
                :conversation-id="payload.conversationId"
                :complete="true"
                :font-size="display.fontSize"
                :line-height="display.lineHeight"
                large
              />
              <div v-else class="preview-edited-empty">临时编辑内容为空</div>
            </div>
          </div>
        </article>
        <div v-else-if="loading" class="preview-loading" aria-label="正在加载回复">
          <span class="skeleton-line skeleton-title" />
          <span class="skeleton-line" />
          <span class="skeleton-line skeleton-medium" />
          <span class="skeleton-block" />
        </div>
        <div v-else class="preview-empty">
          <span class="preview-empty__icon" aria-hidden="true">!</span>
          <strong>无法加载这条回复</strong>
          <p>预览内容可能已失效，请返回对话重新打开。</p>
        </div>
      </main>
    </el-scrollbar>

    <el-splitter
      v-else-if="payload"
      class="markdown-editor-workspace"
      @resize-end="saveEditorSplit"
    >
      <el-splitter-panel :size="editorSplitSize" :min="320">
        <section class="editor-pane">
          <header class="editor-pane__header">
            <span class="editor-pane__kicker">SOURCE</span>
            <strong>Markdown 源码</strong>
            <span class="editor-pane__meta">
              {{ draftLineCount }} 行 · {{ draftCharCount }} 字符
            </span>
          </header>
          <el-scrollbar ref="sourceScrollRef" class="editor-source-scroll">
            <div class="editor-source-document">
              <div class="editor-line-numbers" aria-hidden="true">
                <span v-for="line in draftLineCount" :key="line">{{ line }}</span>
              </div>
              <div
                ref="editorHostRef"
                class="markdown-vditor"
                role="textbox"
                aria-multiline="true"
                aria-label="Markdown 源码编辑器"
              />
            </div>
          </el-scrollbar>
          <footer class="editor-source-footer">
            <span>Tab 插入缩进</span>
            <span>预览实时更新 · 关闭窗口即丢弃草稿</span>
          </footer>
        </section>
      </el-splitter-panel>

      <el-splitter-panel :min="320">
        <section class="editor-pane">
          <header class="editor-pane__header">
            <span class="editor-pane__kicker">PREVIEW</span>
            <strong>渲染效果</strong>
            <span class="editor-live-badge">
              <span aria-hidden="true" />
              实时
            </span>
          </header>
          <el-scrollbar class="editor-preview-scroll">
            <article class="editor-preview-paper">
              <ChatMarkdown
                v-if="markdownDraft.trim()"
                :content="markdownDraft"
                :project-id="payload.projectId"
                :conversation-id="payload.conversationId"
                :streaming="true"
                :complete="false"
                :font-size="display.fontSize"
                :line-height="display.lineHeight"
                large
              />
              <div v-else class="editor-preview-empty">
                <strong>这里显示 Markdown 渲染效果</strong>
                <span>在左侧输入内容后会立即更新</span>
              </div>
            </article>
          </el-scrollbar>
        </section>
      </el-splitter-panel>
    </el-splitter>
  </div>
</template>

<style lang="scss" scoped>
.message-preview-window {
  --preview-toolbar-height: 54px;
  display: flex;
  flex-direction: column;
  width: 100vw;
  height: 100vh;
  overflow: hidden;
  color: var(--el-text-color-primary);
  background:
    radial-gradient(circle at 12% -8%, rgb(64 158 255 / 10%), transparent 30%),
    var(--el-bg-color-page);

  &.is-markdown-editor {
    --preview-toolbar-height: 54px;
    background: var(--el-fill-color-light);
  }
}

.editor-toolbar {
  z-index: 2;
  display: flex;
  flex: none;
  min-width: 0;
  min-height: var(--preview-toolbar-height);
  align-items: center;
  justify-content: space-between;
  gap: 18px;
  padding: 7px clamp(16px, 2vw, 24px);
  border-bottom: 1px solid var(--el-border-color);
  background: color-mix(in srgb, var(--el-bg-color) 97%, transparent);
  box-shadow: 0 1px 5px rgb(31 35 41 / 5%);
  backdrop-filter: blur(18px);
}

.editor-heading {
  display: flex;
  min-width: 0;
  align-items: center;
  gap: 10px;
}

.editor-mark {
  display: grid;
  flex: none;
  width: 32px;
  height: 32px;
  place-items: center;
  border: 1px solid var(--el-color-primary-light-7);
  border-radius: 8px;
  color: var(--el-color-primary);
  background: var(--el-color-primary-light-9);

  :deep(svg) {
    width: 18px;
    height: 18px;
  }
}

.editor-title {
  display: flex;
  min-width: 0;
  flex-direction: column;
  gap: 1px;

  .editor-eyebrow {
    font-size: 10.5px;
    line-height: 1.25;
    letter-spacing: 0.04em;
    color: var(--el-text-color-placeholder);
  }

  strong {
    overflow: hidden;
    font-size: 14px;
    font-weight: 650;
    line-height: 1.3;
    white-space: nowrap;
    text-overflow: ellipsis;
    color: var(--el-text-color-primary);
  }
}

.editor-temp-notice {
  display: inline-flex;
  flex: none;
  height: 24px;
  align-items: center;
  gap: 6px;
  margin-left: 6px;
  padding: 0 9px;
  border: 1px solid var(--el-color-warning-light-7);
  border-radius: 999px;
  color: var(--el-color-warning-dark-2);
  background: var(--el-color-warning-light-9);
  font-size: 11px;
  line-height: 1;

  &.is-dirty {
    border-color: var(--el-color-warning-light-5);
    background: var(--el-color-warning-light-8);
  }

  .editor-temp-dot {
    width: 5px;
    height: 5px;
    border-radius: 50%;
    background: var(--el-color-warning);
  }
}

.markdown-editor-workspace {
  box-sizing: border-box;
  flex: 1 1 auto;
  width: 100%;
  min-width: 0;
  min-height: 0;
  padding: 12px;
  overflow: hidden;
  background: var(--el-fill-color-light);

  :deep(.el-splitter-panel) {
    min-width: 0;
    min-height: 0;
    overflow: hidden;
  }

  :deep(.el-splitter-bar) {
    flex: 0 0 12px;
    background: transparent;
  }

  :deep(.el-splitter-bar__dragger-horizontal:before) {
    width: 3px;
    height: 56px;
    border-radius: 999px;
    background: var(--el-border-color-dark);
    opacity: 0.6;
  }

  :deep(.el-splitter-bar__dragger-horizontal:hover:before) {
    height: 72px;
    background: var(--el-color-primary-light-3);
    opacity: 1;
  }
}

.editor-pane {
  display: flex;
  height: 100%;
  min-width: 0;
  min-height: 0;
  flex-direction: column;
  overflow: hidden;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 11px;
  background: var(--el-bg-color);
  box-shadow: 0 2px 10px rgb(31 35 41 / 3%);
}

.editor-pane__header {
  display: flex;
  flex: none;
  height: 44px;
  align-items: center;
  gap: 8px;
  padding: 0 16px;
  border: 0;
  background: color-mix(in srgb, var(--el-bg-color) 86%, var(--el-fill-color-light));

  strong {
    font-size: 12.5px;
    font-weight: 600;
    color: var(--el-text-color-regular);
  }
}

.editor-pane__kicker {
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 9.5px;
  font-weight: 700;
  line-height: 1;
  letter-spacing: 0.08em;
  color: var(--el-color-primary);
}

.editor-pane__meta {
  margin-left: auto;
  font-size: 11px;
  font-variant-numeric: tabular-nums;
  color: var(--el-text-color-placeholder);
}

.editor-live-badge {
  display: inline-flex;
  height: 20px;
  align-items: center;
  gap: 5px;
  margin-left: auto;
  padding: 0 7px;
  border-radius: 999px;
  color: var(--el-color-success-dark-2);
  background: var(--el-color-success-light-9);
  font-size: 10.5px;
  line-height: 1;

  > span {
    width: 5px;
    height: 5px;
    border-radius: 50%;
    background: var(--el-color-success);
  }
}

.editor-source-scroll {
  flex: 1 1 auto;
  min-height: 0;
  background: var(--el-bg-color);

  :deep(.el-scrollbar__wrap) {
    overscroll-behavior: contain;
  }

  :deep(.el-scrollbar__view) {
    min-width: max-content;
    min-height: 100%;
  }
}

.editor-source-document {
  display: flex;
  box-sizing: border-box;
  min-width: 100%;
  min-height: 100%;
  align-items: stretch;
}

.editor-line-numbers {
  position: sticky;
  left: 0;
  z-index: 3;
  flex: none;
  box-sizing: border-box;
  width: 52px;
  min-height: 100%;
  padding: 18px 12px 42px 0;
  color: var(--el-text-color-placeholder);
  background: linear-gradient(
    90deg,
    var(--el-bg-color) 0%,
    var(--el-fill-color-lighter) 78%,
    color-mix(in srgb, var(--el-fill-color-lighter) 70%, transparent) 100%
  );
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, 'Liberation Mono', monospace;
  font-size: 11px;
  line-height: 24px;
  text-align: right;
  user-select: none;

  span {
    display: block;
    height: 24px;
  }
}

.markdown-vditor {
  flex: 1 0 auto;
  box-sizing: border-box;
  min-width: calc(100% - 52px);
  min-height: 100%;

  :deep(.vditor-toolbar),
  :deep(.vditor-resize),
  :deep(.vditor-panel) {
    display: none !important;
  }

  :deep(.vditor-content) {
    display: block;
    height: auto !important;
    min-height: 100%;
    overflow: visible;
  }

  :deep(.vditor-sv) {
    --editor-bottom: 0px;
    display: block;
    box-sizing: border-box;
    flex: none;
    width: max-content;
    min-width: 100%;
    height: auto !important;
    min-height: 100%;
    margin: 0;
    padding: 18px 24px 42px 14px;
    overflow: visible;
    color: var(--el-text-color-primary);
    background: var(--el-bg-color);
    font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, 'Liberation Mono', monospace;
    font-size: 13px;
    line-height: 24px;
    tab-size: 2;
    white-space: pre;
    word-break: normal;
    overflow-wrap: normal;

    .h1,
    .h2,
    .h3,
    .h4,
    .h5,
    .h6 {
      font-size: inherit;
      line-height: inherit;
    }
  }
}

/* Vditor 会把 vditor 类加到挂载节点本身，必须用全局复合选择器覆盖。 */
:global(.markdown-vditor.vditor) {
  width: auto !important;
  height: auto !important;
  min-height: 100%;
  border: 0 !important;
  border-radius: 0 !important;
  outline: 0 !important;
  box-shadow: none !important;
  background: transparent;
}

.editor-source-footer {
  display: flex;
  flex: none;
  min-height: 34px;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 0 16px;
  color: var(--el-text-color-placeholder);
  background: color-mix(in srgb, var(--el-bg-color) 88%, var(--el-fill-color-light));
  font-size: 10.5px;
  line-height: 1.35;
}

.editor-preview-scroll {
  flex: 1 1 auto;
  min-height: 0;
  background: var(--el-fill-color-lighter);
}

.editor-preview-paper {
  box-sizing: border-box;
  width: min(100%, 900px);
  min-height: 100%;
  margin: 0 auto;
  padding: 34px clamp(28px, 3vw, 48px) 64px;
  background: var(--el-bg-color);
}

.editor-preview-empty {
  display: flex;
  min-height: 260px;
  align-items: center;
  justify-content: center;
  flex-direction: column;
  gap: 6px;
  color: var(--el-text-color-placeholder);
  text-align: center;

  strong {
    font-size: 13px;
    font-weight: 500;
    color: var(--el-text-color-secondary);
  }

  span {
    font-size: 11.5px;
  }
}

.preview-toolbar {
  z-index: 2;
  display: grid;
  grid-template-columns: minmax(0, 1fr) max-content minmax(0, 1fr);
  flex: none;
  align-items: center;
  gap: 12px;
  min-height: var(--preview-toolbar-height);
  padding: 7px clamp(16px, 2vw, 24px);
  border-bottom: 1px solid var(--el-border-color-lighter);
  background: color-mix(in srgb, var(--el-bg-color) 96%, transparent);
  box-shadow: 0 1px 4px rgb(31 35 41 / 4%);
  backdrop-filter: blur(18px);
}

.preview-heading {
  display: flex;
  flex: none;
  align-items: center;
  min-width: 0;
  order: 1;
  gap: 7px;
  justify-self: start;
}

.preview-mark {
  display: grid;
  flex: none;
  width: 30px;
  height: 30px;
  place-items: center;
  color: var(--el-color-primary);
  background: transparent;

  :deep(svg) {
    width: 17px;
    height: 17px;
  }
}

.preview-title {
  display: flex;
  min-width: 0;
  flex-direction: column;
  gap: 0;

  .preview-eyebrow {
    display: none;
  }

  strong {
    overflow: hidden;
    max-width: min(34vw, 320px);
    font-size: 13px;
    font-weight: 600;
    line-height: 1.4;
    white-space: nowrap;
    text-overflow: ellipsis;
    color: var(--el-text-color-primary);
  }
}

.preview-dirty-badge {
  display: inline-flex;
  flex: none;
  height: 24px;
  align-items: center;
  gap: 6px;
  padding: 0 8px;
  border: 1px solid var(--el-color-warning-light-7);
  border-radius: 999px;
  color: var(--el-color-warning-dark-2);
  background: var(--el-color-warning-light-9);
  font-size: 11px;
  font-weight: 550;
  line-height: 1;

  > span {
    width: 5px;
    height: 5px;
    border-radius: 50%;
    background: var(--el-color-warning);
  }
}

.preview-actions {
  display: flex;
  flex: none;
  align-items: center;
  justify-content: flex-end;
  order: 3;
  gap: 4px;
  min-width: 0;
  justify-self: end;

  :deep(.el-dropdown),
  :deep(.el-button) {
    margin-left: 0;
  }

  :deep(.el-button) {
    display: inline-flex;
    height: 32px;
    gap: 5px;
    align-items: center;
    justify-content: center;
    padding: 0 10px;
    border-radius: 7px;
    border-color: transparent;
    background-color: transparent;
    font-size: 12.5px;
    font-weight: 500;
    line-height: 1;
  }

  :deep(.el-button > span) {
    display: inline-flex;
    height: 16px;
    align-items: center;
    justify-content: center;
    gap: 6px;
    line-height: 16px;
    white-space: nowrap;
  }

  :deep(.el-button:not(.is-disabled):not(.el-button--primary):hover) {
    border-color: var(--el-color-primary-light-5);
    color: var(--el-color-primary);
    background: var(--el-color-primary-light-9);
  }

  :deep(.preview-more.el-button) {
    border-color: var(--el-border-color-lighter);
    color: var(--el-text-color-secondary);
    background: color-mix(in srgb, var(--el-bg-color) 80%, var(--el-fill-color-light));
  }
}

:deep(.chat-display-menu) {
  display: inline-flex;
  flex: none;
}

.control-icon {
  display: inline-flex;
  flex: none;
  width: 14px;
  height: 14px;
  align-self: center;
  align-items: center;
  justify-content: center;
  color: inherit;

  :deep(svg) {
    display: block;
    width: 100%;
    height: 100%;
  }
}

.control-caret {
  display: inline-flex;
  flex: none;
  width: 11px;
  height: 11px;
  margin-left: -1px;
  align-self: center;
  opacity: 0.7;

  :deep(svg) {
    display: block;
    width: 100%;
    height: 100%;
  }
}

.control-label {
  display: inline-flex;
  height: 16px;
  align-items: center;
  line-height: 16px;
}

.preview-formatbar {
  display: flex;
  flex: 0 0 auto;
  align-items: center;
  order: 2;
  min-width: max-content;
  gap: 3px;
  justify-self: center;

  > * {
    flex: none;
  }
}

.format-stepper {
  display: inline-flex;
  height: 30px;
  align-items: center;
  overflow: hidden;
  border-radius: 6px;
  background: transparent;

  output {
    display: inline-flex;
    min-width: 42px;
    height: 100%;
    align-items: center;
    justify-content: center;
    color: var(--el-text-color-primary);
    font-size: 11px;
    font-variant-numeric: tabular-nums;
    line-height: 14px;
  }
}

.format-stepper__label {
  display: inline-flex;
  height: 100%;
  align-items: center;
  padding: 0 5px;
  color: var(--el-text-color-secondary);
  font-size: 11px;
  line-height: 14px;
}

.format-step {
  display: grid;
  width: 24px;
  height: 100%;
  padding: 0;
  place-items: center;
  border: 0;
  color: var(--el-text-color-secondary);
  background: transparent;
  cursor: pointer;
  transition:
    color 0.15s,
    background-color 0.15s;

  .control-icon {
    width: 12px;
    height: 12px;
  }

  &:hover:not(:disabled),
  &:focus-visible {
    color: var(--el-color-primary);
    background: var(--el-color-primary-light-9);
    outline: none;
  }

  &:disabled {
    color: var(--el-text-color-disabled);
    cursor: default;
  }
}

.format-select-button {
  display: inline-flex;
  height: 32px;
  align-items: center;
  gap: 5px;
  padding: 0 10px;
  border: 1px solid transparent;
  border-radius: 7px;
  color: var(--el-text-color-secondary);
  background: transparent;
  font: inherit;
  font-size: 12.5px;
  line-height: 14px;
  white-space: nowrap;
  cursor: pointer;
  transition:
    color 0.15s,
    border-color 0.15s,
    background-color 0.15s;

  &:hover,
  &:focus-visible,
  &.is-active {
    border-color: var(--el-color-primary-light-5);
    color: var(--el-color-primary);
    background: var(--el-color-primary-light-9);
  }

  &:focus-visible {
    outline: 1px solid var(--el-color-primary);
    outline-offset: 1px;
  }
}

.preview-scroll {
  flex: 1 1 auto;
  min-height: 0;
  background: transparent;
}

.preview-stage {
  box-sizing: border-box;
  width: 100%;
  min-height: 100%;
  padding: 24px clamp(18px, 2.5vw, 32px) 40px;
}

.preview-scale-viewport {
  position: relative;
  width: 100%;
  min-height: 1px;
}

.preview-scale-content {
  transform-origin: top left;
  will-change: transform;
}

.preview-edited-empty {
  display: flex;
  min-height: 180px;
  align-items: center;
  justify-content: center;
  color: var(--el-text-color-placeholder);
  font-size: 13px;
}

.preview-paper {
  box-sizing: border-box;
  width: 100%;
  max-width: none;
  min-height: calc(100vh - var(--preview-toolbar-height) - 64px);
  margin: 0;
  padding: clamp(30px, 3.4vw, 50px) clamp(28px, 4vw, 58px) 72px;
  border: 1px solid color-mix(in srgb, var(--el-border-color) 38%, transparent);
  border-radius: 16px;
  background: var(--el-bg-color);
  box-shadow:
    0 1px 0 rgb(255 255 255 / 70%),
    0 14px 44px rgb(31 35 41 / 7%);
}

.preview-loading {
  box-sizing: border-box;
  width: 100%;
  max-width: none;
  min-height: calc(100vh - var(--preview-toolbar-height) - 64px);
  margin: 0;
  padding: 48px clamp(28px, 4.2vw, 64px);
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 16px;
  background: var(--el-bg-color);
}

.skeleton-line,
.skeleton-block {
  display: block;
  border-radius: 6px;
  background: linear-gradient(
    90deg,
    var(--el-fill-color-light) 20%,
    var(--el-fill-color-lighter) 38%,
    var(--el-fill-color-light) 56%
  );
  background-size: 220% 100%;
  animation: preview-loading 1.5s ease-in-out infinite;
}

.skeleton-line {
  width: 100%;
  height: 12px;
  margin-bottom: 13px;
}

.skeleton-title {
  width: min(320px, 46%);
  height: 22px;
  margin-bottom: 28px;
}

.skeleton-medium {
  width: 72%;
}

.skeleton-block {
  width: 100%;
  height: 180px;
  margin-top: 30px;
  border-radius: 10px;
}

.preview-empty {
  display: flex;
  align-items: center;
  justify-content: center;
  flex-direction: column;
  box-sizing: border-box;
  width: 100%;
  max-width: none;
  margin: 0;
  min-height: 52vh;
  padding: 48px 24px;
  border: 1px dashed var(--el-border-color);
  border-radius: 16px;
  text-align: center;
  background: color-mix(in srgb, var(--el-bg-color) 84%, transparent);

  .preview-empty__icon {
    display: grid;
    width: 42px;
    height: 42px;
    margin-bottom: 14px;
    place-items: center;
    border: 1px solid var(--el-border-color);
    border-radius: 50%;
    color: var(--el-text-color-secondary);
    background: var(--el-fill-color-light);
    font-size: 18px;
    font-weight: 600;
  }

  strong {
    font-size: 15px;
    font-weight: 600;
    color: var(--el-text-color-regular);
  }

  p {
    margin-top: 6px;
    font-size: 13px;
    color: var(--el-text-color-placeholder);
  }
}

@keyframes preview-loading {
  0% {
    background-position: 100% 0;
  }

  100% {
    background-position: -120% 0;
  }
}

@media (max-width: 900px) {
  .preview-title strong {
    max-width: 220px;
  }

  .preview-toolbar {
    flex-wrap: wrap;
    gap: 7px 10px;
  }

  .preview-heading {
    flex: 1 1 100%;
  }

  .preview-formatbar {
    flex: 1 1 auto;
    max-width: 100%;
    justify-content: flex-start;
    overflow-x: auto;
    scrollbar-width: none;

    &::-webkit-scrollbar {
      display: none;
    }
  }

  .preview-actions {
    flex: 0 0 auto;
    flex-wrap: nowrap;
    justify-content: flex-end;
  }

  .editor-toolbar {
    flex-wrap: wrap;
    gap: 6px 12px;
  }

  .editor-heading {
    flex: 1 1 auto;
  }

  .editor-temp-notice {
    display: none;
  }

  .markdown-editor-workspace {
    padding: 10px;
  }

  .editor-preview-paper {
    padding-right: 28px;
    padding-left: 28px;
  }

  .preview-stage {
    padding: 18px 16px 30px;
  }

  .preview-paper,
  .preview-loading {
    min-height: calc(100vh - 132px);
    padding-right: 30px;
    padding-left: 30px;
    border-radius: 14px;
  }

  .preview-empty {
    min-height: calc(52vh - 50px);
    border-radius: 14px;
  }
}

@media (max-width: 720px) {
  .preview-toolbar {
    padding: 7px 12px;
  }

  .editor-toolbar {
    padding: 7px 12px;
  }

  .editor-mark {
    width: 29px;
    height: 29px;
  }

  .markdown-editor-workspace {
    padding: 8px;
  }

  .editor-pane {
    border-radius: 9px;
  }

  .editor-source-footer {
    span:first-child {
      display: none;
    }
  }

  .preview-title strong {
    max-width: 180px;
  }

  .preview-mark {
    width: 28px;
    height: 28px;
  }

  .preview-stage {
    padding: 12px 10px 24px;
  }

  .preview-paper {
    padding: 26px 20px 48px;
    border-radius: 12px;
  }

  .preview-loading {
    padding: 32px 20px;
    border-radius: 12px;
  }
}

@media (prefers-reduced-motion: reduce) {
  .skeleton-line,
  .skeleton-block {
    animation: none;
  }
}

@media print {
  :global(html),
  :global(body),
  :global(#app),
  :global(.app-content) {
    width: auto !important;
    height: auto !important;
    overflow: visible !important;
    background: #fff !important;
  }

  @page {
    size: A4;
    margin: 16mm 18mm 18mm;
  }

  .message-preview-window {
    display: block !important;
    width: auto !important;
    height: auto !important;
    overflow: visible !important;
    color: #303133 !important;
    background: #fff !important;
  }

  .preview-toolbar {
    display: none !important;
  }

  .preview-scroll {
    height: auto !important;
    overflow: visible !important;
  }

  :deep(.el-scrollbar__wrap) {
    height: auto !important;
    overflow: visible !important;
  }

  :deep(.el-scrollbar__view) {
    display: block !important;
  }

  .preview-stage {
    width: auto !important;
    min-height: 0 !important;
    padding: 0 !important;
  }

  .preview-paper {
    width: 100% !important;
    max-width: none !important;
    min-height: 0 !important;
    margin: 0 !important;
    padding: 0 !important;
    border: 0 !important;
    border-radius: 0 !important;
    box-shadow: none !important;
    background: #fff !important;
  }

  .preview-scale-viewport {
    height: auto !important;
  }

  .preview-scale-content {
    width: 100% !important;
    transform: none !important;
  }
}
</style>
