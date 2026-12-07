import { ref } from 'vue'
import { defineStore } from 'pinia'

/**
 * 对话主界面的本地显示偏好。
 *
 * 缩放、字号与行距只通过正文字号变量作用在消息气泡上；
 * 最大宽度同时控制消息列与输入框列，可以在受限和铺满可用空间之间切换；
 * 表格默认保持 Vditor 原本的不换行布局，靠横向滚动查看长列；
 * 代码块同样默认保留原始行宽，由用户决定是否跟随消息宽度折行。
 * 这是界面偏好，记在本机即可，切换会话后沿用上次选择。
 */
export type ContentDisplayMode = 'wrap' | 'nowrap'
export type TableDisplayMode = ContentDisplayMode
export type CodeDisplayMode = ContentDisplayMode

const TABLE_MODE_STORAGE_KEY = 'fs_chat_table_mode'
const CODE_MODE_STORAGE_KEY = 'fs_chat_code_mode'
const FONT_SIZE_STORAGE_KEY = 'fs_chat_font_size'
const LINE_HEIGHT_STORAGE_KEY = 'fs_chat_line_height'
const ZOOM_STORAGE_KEY = 'fs_chat_zoom'
const LIMIT_MAX_WIDTH_STORAGE_KEY = 'fs_chat_limit_max_width'
const MAX_WIDTH_STORAGE_KEY = 'fs_chat_max_width'

export const CHAT_MAX_WIDTH_MIN = 320
export const CHAT_MAX_WIDTH_MAX = 2400

export const CHAT_VIEW_DEFAULTS = {
  fontSize: 13,
  lineHeight: 1.7,
  zoom: 100,
  limitMaxWidth: true,
  maxWidth: 768
} as const

function boundedNumber(
  value: string | null,
  fallback: number,
  min: number,
  max: number,
  precision = 0
): number {
  if (null === value || '' === value.trim()) return fallback
  const number = Number(value)
  if (!Number.isFinite(number)) return fallback
  const bounded = Math.min(max, Math.max(min, number))
  return Number(bounded.toFixed(precision))
}

function restoreMode(key: string): ContentDisplayMode {
  return 'wrap' === localStorage.getItem(key) ? 'wrap' : 'nowrap'
}

function restoreBoolean(key: string, fallback: boolean): boolean {
  const value = localStorage.getItem(key)
  if ('true' === value) return true
  if ('false' === value) return false
  return fallback
}

export const useChatViewStore = defineStore('chatView', () => {
  const tableMode = ref<TableDisplayMode>(restoreMode(TABLE_MODE_STORAGE_KEY))
  const codeMode = ref<CodeDisplayMode>(restoreMode(CODE_MODE_STORAGE_KEY))
  const fontSize = ref(
    boundedNumber(localStorage.getItem(FONT_SIZE_STORAGE_KEY), CHAT_VIEW_DEFAULTS.fontSize, 13, 24)
  )
  const lineHeight = ref(
    boundedNumber(
      localStorage.getItem(LINE_HEIGHT_STORAGE_KEY),
      CHAT_VIEW_DEFAULTS.lineHeight,
      1.4,
      2.4,
      1
    )
  )
  const zoom = ref(
    boundedNumber(localStorage.getItem(ZOOM_STORAGE_KEY), CHAT_VIEW_DEFAULTS.zoom, 75, 200)
  )
  const limitMaxWidth = ref(
    restoreBoolean(LIMIT_MAX_WIDTH_STORAGE_KEY, CHAT_VIEW_DEFAULTS.limitMaxWidth)
  )
  const maxWidth = ref(
    boundedNumber(
      localStorage.getItem(MAX_WIDTH_STORAGE_KEY),
      CHAT_VIEW_DEFAULTS.maxWidth,
      CHAT_MAX_WIDTH_MIN,
      CHAT_MAX_WIDTH_MAX
    )
  )

  function setTableMode(value: string): void {
    const next: TableDisplayMode = 'wrap' === value ? 'wrap' : 'nowrap'
    if (next === tableMode.value) return
    tableMode.value = next
    localStorage.setItem(TABLE_MODE_STORAGE_KEY, next)
  }

  function setCodeMode(value: string): void {
    const next: CodeDisplayMode = 'wrap' === value ? 'wrap' : 'nowrap'
    if (next === codeMode.value) return
    codeMode.value = next
    localStorage.setItem(CODE_MODE_STORAGE_KEY, next)
  }

  function setFontSize(value: number): void {
    fontSize.value = boundedNumber(String(value), CHAT_VIEW_DEFAULTS.fontSize, 13, 24)
    localStorage.setItem(FONT_SIZE_STORAGE_KEY, String(fontSize.value))
  }

  function setLineHeight(value: number): void {
    lineHeight.value = boundedNumber(String(value), CHAT_VIEW_DEFAULTS.lineHeight, 1.4, 2.4, 1)
    localStorage.setItem(LINE_HEIGHT_STORAGE_KEY, String(lineHeight.value))
  }

  function setZoom(value: number): void {
    zoom.value = boundedNumber(String(value), CHAT_VIEW_DEFAULTS.zoom, 75, 200)
    localStorage.setItem(ZOOM_STORAGE_KEY, String(zoom.value))
  }

  function setLimitMaxWidth(value: boolean): void {
    limitMaxWidth.value = value
    localStorage.setItem(LIMIT_MAX_WIDTH_STORAGE_KEY, String(limitMaxWidth.value))
  }

  function setMaxWidth(value: number): void {
    maxWidth.value = boundedNumber(
      String(value),
      CHAT_VIEW_DEFAULTS.maxWidth,
      CHAT_MAX_WIDTH_MIN,
      CHAT_MAX_WIDTH_MAX
    )
    localStorage.setItem(MAX_WIDTH_STORAGE_KEY, String(maxWidth.value))
  }

  function resetContentDisplay(): void {
    tableMode.value = 'nowrap'
    codeMode.value = 'nowrap'
    fontSize.value = CHAT_VIEW_DEFAULTS.fontSize
    lineHeight.value = CHAT_VIEW_DEFAULTS.lineHeight
    zoom.value = CHAT_VIEW_DEFAULTS.zoom
    limitMaxWidth.value = CHAT_VIEW_DEFAULTS.limitMaxWidth
    maxWidth.value = CHAT_VIEW_DEFAULTS.maxWidth
    localStorage.setItem(TABLE_MODE_STORAGE_KEY, tableMode.value)
    localStorage.setItem(CODE_MODE_STORAGE_KEY, codeMode.value)
    localStorage.setItem(FONT_SIZE_STORAGE_KEY, String(fontSize.value))
    localStorage.setItem(LINE_HEIGHT_STORAGE_KEY, String(lineHeight.value))
    localStorage.setItem(ZOOM_STORAGE_KEY, String(zoom.value))
    localStorage.setItem(LIMIT_MAX_WIDTH_STORAGE_KEY, String(limitMaxWidth.value))
    localStorage.setItem(MAX_WIDTH_STORAGE_KEY, String(maxWidth.value))
  }

  return {
    tableMode,
    setTableMode,
    codeMode,
    setCodeMode,
    fontSize,
    setFontSize,
    lineHeight,
    setLineHeight,
    zoom,
    setZoom,
    limitMaxWidth,
    setLimitMaxWidth,
    maxWidth,
    setMaxWidth,
    resetContentDisplay
  }
})
