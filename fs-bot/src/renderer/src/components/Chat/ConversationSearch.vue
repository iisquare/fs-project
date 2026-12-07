<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'

interface SearchMatch {
  range: Range
  message: HTMLElement
  messageId: string
}

interface TextPosition {
  node: Text
  start: number
  end: number
}

const props = defineProps<{
  open: boolean
  target: HTMLElement | null
  conversationId?: string
}>()

const emit = defineEmits<{
  close: []
  targetMessage: [messageId: string | null]
}>()

const inputRef = ref<HTMLInputElement | null>(null)
const query = ref('')
const matchCount = ref(0)
const activeIndex = ref(-1)
const truncated = ref(false)

const keyword = computed(() => query.value.trim())
const positionText = computed(() => {
  if (!keyword.value) return '当前对话'
  if (!matchCount.value) return '无结果'
  return `${activeIndex.value + 1} / ${matchCount.value}${truncated.value ? '+' : ''}`
})

const ALL_HIGHLIGHT = 'conversation-search-match'
const ACTIVE_HIGHLIGHT = 'conversation-search-current'
const BLOCK_SELECTOR = '.chat-content, .chat-markdown-text, .chat-reasoning-text, .chat-error'
const MAX_MATCHES = 1000

let matches: SearchMatch[] = []
let observer: MutationObserver | null = null
let refreshTimer = 0
let lastTargetId = ''

function highlightRegistry(): {
  set: (name: string, value: Highlight) => void
  delete: (name: string) => void
} | null {
  if ('undefined' === typeof CSS || !CSS.highlights) return null
  return CSS.highlights as unknown as {
    set: (name: string, value: Highlight) => void
    delete: (name: string) => void
  }
}

function clearHighlights(): void {
  const registry = highlightRegistry()
  registry?.delete(ALL_HIGHLIGHT)
  registry?.delete(ACTIVE_HIGHLIGHT)
}

function renderHighlights(): void {
  clearHighlights()
  const registry = highlightRegistry()
  if (!registry || !props.open || !matches.length) return
  const all = new Highlight(...matches.map((item) => item.range))
  all.priority = 1
  registry.set(ALL_HIGHLIGHT, all)
  const active = matches[activeIndex.value]
  if (active) {
    const current = new Highlight(active.range)
    current.priority = 2
    registry.set(ACTIVE_HIGHLIGHT, current)
  }
}

function setTarget(messageId: string): void {
  if (lastTargetId === messageId) return
  lastTargetId = messageId
  emit('targetMessage', messageId || null)
}

function escapeRegExp(value: string): string {
  return value.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
}

function searchableTextNodes(block: HTMLElement): Text[] {
  const nodes: Text[] = []
  const walker = document.createTreeWalker(block, NodeFilter.SHOW_TEXT)
  let current = walker.nextNode()
  while (current) {
    const parent = current.parentElement
    const text = current.textContent ?? ''
    if (
      parent &&
      text &&
      !parent.closest(
        'button, [aria-hidden="true"], .chat-markdown-code-header, .chat-content-toggle'
      )
    ) {
      nodes.push(current as Text)
    }
    current = walker.nextNode()
  }
  return nodes
}

function blockRanges(block: HTMLElement, pattern: RegExp): Range[] {
  if (!block.getClientRects().length) return []
  const nodes = searchableTextNodes(block)
  if (!nodes.length) return []

  const positions: TextPosition[] = []
  let text = ''
  for (const node of nodes) {
    const start = text.length
    text += node.data
    positions.push({ node, start, end: text.length })
  }

  const ranges: Range[] = []
  pattern.lastIndex = 0
  let match = pattern.exec(text)
  while (match && ranges.length < MAX_MATCHES) {
    const startOffset = match.index
    const endOffset = startOffset + match[0].length
    const start = positionAt(positions, startOffset)
    const end = positionAt(positions, endOffset)
    if (start && end) {
      const range = document.createRange()
      range.setStart(start.node, start.offset)
      range.setEnd(end.node, end.offset)
      ranges.push(range)
    }
    match = pattern.exec(text)
  }
  return ranges
}

function positionAt(
  positions: TextPosition[],
  offset: number
): { node: Text; offset: number } | null {
  for (const item of positions) {
    if (offset <= item.end) {
      return {
        node: item.node,
        offset: Math.max(0, Math.min(item.node.data.length, offset - item.start))
      }
    }
  }
  const last = positions[positions.length - 1]
  return last ? { node: last.node, offset: last.node.data.length } : null
}

function findMatches(): SearchMatch[] {
  const target = props.target
  const value = keyword.value
  if (!target || !value) return []
  const pattern = new RegExp(escapeRegExp(value), 'giu')
  const found: SearchMatch[] = []

  for (const message of target.querySelectorAll<HTMLElement>('.chat-message')) {
    const messageId = message.dataset.messageId ?? ''
    if (!messageId) continue
    for (const block of message.querySelectorAll<HTMLElement>(BLOCK_SELECTOR)) {
      if (block.classList.contains('placeholder')) continue
      for (const range of blockRanges(block, pattern)) {
        found.push({ range, message, messageId })
        if (found.length >= MAX_MATCHES) {
          truncated.value = true
          return found
        }
      }
    }
  }
  return found
}

function scrollToActive(smooth: boolean): void {
  const target = props.target
  const match = matches[activeIndex.value]
  if (!target || !match) return
  const targetRect = target.getBoundingClientRect()
  const rangeRect = match.range.getBoundingClientRect()
  const messageRect = match.message.getBoundingClientRect()
  const top = rangeRect.height ? rangeRect.top : messageRect.top
  const height = rangeRect.height ? rangeRect.height : Math.min(messageRect.height, 120)
  const nextTop = target.scrollTop + top - targetRect.top - target.clientHeight / 2 + height / 2
  target.scrollTo({ top: Math.max(0, nextTop), behavior: smooth ? 'smooth' : 'auto' })
}

function selectMatch(index: number, smooth = true): void {
  if (!matches.length) {
    activeIndex.value = -1
    setTarget('')
    renderHighlights()
    return
  }
  activeIndex.value = ((index % matches.length) + matches.length) % matches.length
  const match = matches[activeIndex.value]
  setTarget(match.messageId)
  renderHighlights()
  scrollToActive(smooth)
}

function refresh(reset = false, scroll = false, smooth = false): void {
  const previousIndex = activeIndex.value
  truncated.value = false
  matches = findMatches()
  matchCount.value = matches.length
  if (!matches.length) {
    activeIndex.value = -1
    setTarget('')
    renderHighlights()
    return
  }
  activeIndex.value = reset ? 0 : Math.min(Math.max(0, previousIndex), matches.length - 1)
  setTarget(matches[activeIndex.value].messageId)
  renderHighlights()
  if (scroll) scrollToActive(smooth)
}

function next(): void {
  selectMatch(activeIndex.value + 1)
}

function previous(): void {
  selectMatch(activeIndex.value - 1)
}

function focus(selectAll = false): void {
  const input = inputRef.value
  if (!input) return
  input.focus()
  if (selectAll) input.select()
  else input.setSelectionRange(input.value.length, input.value.length)
}

function close(): void {
  emit('close')
}

function clearQuery(): void {
  query.value = ''
  focus()
}

function onInputKeydown(event: KeyboardEvent): void {
  if (event.isComposing || 229 === event.keyCode) return
  if ('Escape' === event.key) {
    event.preventDefault()
    event.stopPropagation()
    close()
    return
  }
  if ('Enter' !== event.key) return
  event.preventDefault()
  if (event.shiftKey) previous()
  else next()
}

function connectObserver(): void {
  observer?.disconnect()
  observer = null
  if (!props.open || !props.target) return
  observer = new MutationObserver(() => {
    if (!props.open || !keyword.value) return
    window.clearTimeout(refreshTimer)
    refreshTimer = window.setTimeout(() => refresh(false, false), 180)
  })
  observer.observe(props.target, {
    childList: true,
    characterData: true,
    subtree: true
  })
}

function stop(): void {
  window.clearTimeout(refreshTimer)
  observer?.disconnect()
  observer = null
  matches = []
  matchCount.value = 0
  activeIndex.value = -1
  truncated.value = false
  clearHighlights()
  setTarget('')
}

watch(keyword, () => {
  activeIndex.value = -1
  refresh(true, true)
})

watch(
  () => props.conversationId,
  () => {
    query.value = ''
    stop()
  }
)

watch(
  () => [props.open, props.target] as const,
  async ([open]) => {
    if (!open) {
      stop()
      return
    }
    await nextTick()
    connectObserver()
    refresh(true, true)
    focus()
  },
  { immediate: true, flush: 'post' }
)

onBeforeUnmount(stop)

defineExpose({ focus })
</script>

<template>
  <div
    v-if="open"
    class="conversation-search"
    role="search"
    aria-label="在当前对话中查找消息"
    @keydown.esc.stop.prevent="close"
  >
    <div class="conversation-search__bar">
      <svg
        class="conversation-search__icon"
        viewBox="0 0 16 16"
        width="14"
        height="14"
        aria-hidden="true"
      >
        <circle cx="7" cy="7" r="4.5" fill="none" stroke="currentColor" stroke-width="1.3" />
        <path
          d="m10.5 10.5 3 3"
          fill="none"
          stroke="currentColor"
          stroke-width="1.3"
          stroke-linecap="round"
        />
      </svg>
      <input
        ref="inputRef"
        v-model="query"
        class="conversation-search__input"
        type="text"
        placeholder="在当前对话中查找..."
        aria-label="查找关键词"
        @keydown="onInputKeydown"
      />
      <span class="conversation-search__position" aria-live="polite">{{ positionText }}</span>
      <button
        v-if="query"
        type="button"
        class="conversation-search__clear"
        title="清除关键词"
        aria-label="清除关键词"
        @click="clearQuery"
      >
        <svg viewBox="0 0 16 16" width="11" height="11" aria-hidden="true">
          <path
            d="m4 4 8 8M12 4l-8 8"
            fill="none"
            stroke="currentColor"
            stroke-width="1.4"
            stroke-linecap="round"
          />
        </svg>
      </button>
      <span class="conversation-search__divider" aria-hidden="true" />
      <button
        type="button"
        class="conversation-search__step"
        title="上一个结果（Shift + Enter）"
        aria-label="上一个结果"
        :disabled="!matchCount"
        @click="previous"
      >
        <svg viewBox="0 0 16 16" width="12" height="12" aria-hidden="true">
          <path
            d="m3.5 10 4.5-4 4.5 4"
            fill="none"
            stroke="currentColor"
            stroke-width="1.4"
            stroke-linecap="round"
            stroke-linejoin="round"
          />
        </svg>
      </button>
      <button
        type="button"
        class="conversation-search__step"
        title="下一个结果（Enter）"
        aria-label="下一个结果"
        :disabled="!matchCount"
        @click="next"
      >
        <svg viewBox="0 0 16 16" width="12" height="12" aria-hidden="true">
          <path
            d="m3.5 6 4.5 4 4.5-4"
            fill="none"
            stroke="currentColor"
            stroke-width="1.4"
            stroke-linecap="round"
            stroke-linejoin="round"
          />
        </svg>
      </button>
      <button
        type="button"
        class="conversation-search__close"
        title="关闭查找（Esc）"
        aria-label="关闭查找"
        @click="close"
      >
        <svg viewBox="0 0 16 16" width="12" height="12" aria-hidden="true">
          <path
            d="m4 4 8 8M12 4l-8 8"
            fill="none"
            stroke="currentColor"
            stroke-width="1.4"
            stroke-linecap="round"
          />
        </svg>
      </button>
    </div>
    <div class="conversation-search__hint">
      <span>Enter 下一个</span>
      <span>Shift + Enter 上一个</span>
      <span>Esc 关闭</span>
    </div>
  </div>
</template>

<style lang="scss" scoped>
.conversation-search {
  position: absolute;
  top: calc(100% + 4px);
  right: 16px;
  z-index: 35;
  width: min(440px, calc(100% - 32px));
  padding: 7px 8px 5px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 10px;
  background: var(--el-bg-color-overlay);
  box-shadow:
    0 14px 38px color-mix(in srgb, var(--el-text-color-primary) 14%, transparent),
    0 3px 10px color-mix(in srgb, var(--el-text-color-primary) 7%, transparent);
  animation: conversation-search-in 0.14s ease-out;
}

.conversation-search__bar {
  display: flex;
  min-width: 0;
  align-items: center;
  gap: 5px;
}

.conversation-search__icon {
  flex: none;
  margin: 0 3px 0 2px;
  color: var(--el-text-color-placeholder);
}

.conversation-search__input {
  flex: 1;
  min-width: 80px;
  height: 26px;
  padding: 0;
  border: 0;
  outline: 0;
  background: transparent;
  color: var(--el-text-color-primary);
  font: inherit;
  font-size: 13px;
}

.conversation-search__input::placeholder {
  color: var(--el-text-color-placeholder);
}

.conversation-search__position {
  flex: none;
  min-width: 54px;
  color: var(--el-text-color-secondary);
  font-size: 11px;
  text-align: right;
  white-space: nowrap;
}

.conversation-search__divider {
  flex: none;
  width: 1px;
  height: 16px;
  margin: 0 1px;
  background: var(--el-border-color-lighter);
}

.conversation-search__clear,
.conversation-search__step,
.conversation-search__close {
  flex: none;
  display: inline-flex;
  width: 24px;
  height: 24px;
  align-items: center;
  justify-content: center;
  padding: 0;
  border: 0;
  border-radius: 5px;
  background: transparent;
  color: var(--el-text-color-placeholder);
  cursor: pointer;

  &:hover:not(:disabled),
  &:focus-visible {
    background: var(--el-fill-color-light);
    color: var(--el-color-primary);
    outline: none;
  }

  &:disabled {
    cursor: default;
    opacity: 0.35;
  }
}

.conversation-search__hint {
  display: flex;
  gap: 12px;
  padding: 2px 2px 0 24px;
  color: var(--el-text-color-placeholder);
  font-size: 10.5px;
  line-height: 1.4;
}

@keyframes conversation-search-in {
  from {
    opacity: 0;
    transform: translateY(-4px);
  }

  to {
    opacity: 1;
    transform: translateY(0);
  }
}

@media (max-width: 640px) {
  .conversation-search__hint {
    display: none;
  }
}
</style>

<style lang="scss">
::highlight(conversation-search-match) {
  color: inherit;
  background-color: color-mix(in srgb, var(--el-color-warning) 24%, transparent);
}

::highlight(conversation-search-current) {
  color: inherit;
  background-color: color-mix(in srgb, var(--el-color-warning) 52%, transparent);
}
</style>
