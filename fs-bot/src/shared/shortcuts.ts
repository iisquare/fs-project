/** 平台无关的客户端快捷键：Mod 在 macOS 表示 Command，在 Windows / Linux 表示 Ctrl。 */
export const DEFAULT_MESSAGE_SEARCH_SHORTCUT = 'Mod+F'

const MODIFIER_ORDER = ['Mod', 'Ctrl', 'Alt', 'Shift', 'Meta'] as const
const RESERVED_SHORTCUTS = new Set([
  'Mod+A',
  'Mod+C',
  'Mod+V',
  'Mod+X',
  'Mod+Z',
  'Mod+Y',
  'Mod+W',
  'Mod+Q',
  'Mod+R',
  'Mod+Tab',
  'Mod+Alt+Shift+K',
  'Mod+Shift+C',
  'Mod+Shift+I',
  'Mod+Shift+J',
  'Alt+F4'
])

export interface ShortcutInputEvent {
  code?: string
  key: string
  ctrlKey: boolean
  altKey: boolean
  shiftKey: boolean
  metaKey: boolean
}

export interface ShortcutCapture {
  valid: boolean
  binding: string
  reason: string
}

function keyFromCode(code: string): string {
  const letter = /^Key([A-Z])$/.exec(code)
  if (letter) return letter[1]
  const digit = /^Digit([0-9])$/.exec(code)
  if (digit) return digit[1]
  const functionKey = /^F([1-9]|1[0-9]|2[0-4])$/.exec(code)
  if (functionKey) return `F${functionKey[1]}`
  if ('Space' === code) return 'Space'
  return ''
}

function keyFromValue(key: string): string {
  if (/^[a-z]$/i.test(key)) return key.toUpperCase()
  if (/^[0-9]$/.test(key)) return key
  if (/^f(?:[1-9]|1[0-9]|2[0-4])$/i.test(key)) return key.toUpperCase()
  if (' ' === key || 'Spacebar' === key) return 'Space'
  return ''
}

/** 录入时优先用物理键位，避免中文输入法或键盘布局改写 event.key 后无法稳定匹配。 */
export function shortcutKeyFromEvent(event: ShortcutInputEvent): string {
  return keyFromCode(String(event.code ?? '')) || keyFromValue(String(event.key ?? ''))
}

function canonicalModifier(value: string): string {
  const text = value.trim().toLowerCase()
  if ('mod' === text || 'cmd' === text || 'command' === text) return 'Mod'
  if ('ctrl' === text || 'control' === text) return 'Ctrl'
  if ('alt' === text || 'option' === text) return 'Alt'
  if ('shift' === text) return 'Shift'
  if ('meta' === text || 'win' === text || 'super' === text) return 'Meta'
  return ''
}

export function parseShortcut(value: unknown): { binding: string; valid: boolean } {
  const text = String(value ?? '').trim()
  if (!text) return { binding: '', valid: true }
  const parts = text
    .split('+')
    .map((item) => item.trim())
    .filter(Boolean)
  if (!parts.length) return { binding: '', valid: false }

  const modifiers = new Set<string>()
  let key = ''
  for (const part of parts) {
    const modifier = canonicalModifier(part)
    if (modifier) {
      modifiers.add(modifier)
      continue
    }
    const normalizedKey = /^[a-z]$/i.test(part)
      ? part.toUpperCase()
      : /^[0-9]$/.test(part) ||
          /^f(?:[1-9]|1[0-9]|2[0-4])$/i.test(part) ||
          'space' === part.toLowerCase()
        ? part.toUpperCase()
        : ''
    if (!normalizedKey || key) return { binding: '', valid: false }
    key = normalizedKey
  }

  if (!key) return { binding: '', valid: false }
  const ordered = MODIFIER_ORDER.filter((item) => modifiers.has(item))
  return { binding: [...ordered, key].join('+'), valid: true }
}

export function normalizeShortcut(value: unknown): string {
  if (value === undefined || value === null) return DEFAULT_MESSAGE_SEARCH_SHORTCUT
  const parsed = parseShortcut(value)
  if (!parsed.valid || RESERVED_SHORTCUTS.has(parsed.binding))
    return DEFAULT_MESSAGE_SEARCH_SHORTCUT
  return parsed.binding
}

export function captureShortcut(event: ShortcutInputEvent, platform: string): ShortcutCapture {
  const key = shortcutKeyFromEvent(event)
  if (!key) {
    return {
      valid: false,
      binding: '',
      reason: '请继续按下字母、数字、空格或 F1-F12'
    }
  }

  const modifiers = new Set<string>()
  if ('darwin' === platform ? event.metaKey : event.ctrlKey) modifiers.add('Mod')
  if ('darwin' === platform && event.ctrlKey) modifiers.add('Ctrl')
  if (!('darwin' === platform) && event.metaKey) modifiers.add('Meta')
  if (event.altKey) modifiers.add('Alt')
  if (event.shiftKey) modifiers.add('Shift')

  if (!modifiers.has('Mod') && !modifiers.has('Ctrl') && !modifiers.has('Alt')) {
    return {
      valid: false,
      binding: '',
      reason: '组合键需要包含 Ctrl / Cmd 或 Alt'
    }
  }

  const binding = [...MODIFIER_ORDER.filter((item) => modifiers.has(item)), key].join('+')
  if (RESERVED_SHORTCUTS.has(binding)) {
    return {
      valid: false,
      binding,
      reason: '这个组合会与常用编辑、关闭窗口或紧急停止冲突'
    }
  }
  return { valid: true, binding, reason: '' }
}

export function shortcutLabel(value: unknown, platform: string): string {
  const parsed = parseShortcut(value)
  if (!parsed.valid) return '无效快捷键'
  if (!parsed.binding) return '未设置'
  const parts = parsed.binding.split('+')
  const key = parts.pop() ?? ''
  if ('darwin' === platform) {
    const symbols: Record<string, string> = {
      Mod: '⌘',
      Ctrl: '⌃',
      Alt: '⌥',
      Shift: '⇧',
      Meta: '⌘'
    }
    return `${parts.map((item) => symbols[item] ?? item).join('')}${key}`
  }
  const labels: Record<string, string> = {
    Mod: 'Ctrl',
    Ctrl: 'Ctrl',
    Alt: 'Alt',
    Shift: 'Shift',
    Meta: 'Win'
  }
  return [...parts.map((item) => labels[item] ?? item), key].join(' + ')
}

export function matchesShortcut(
  event: ShortcutInputEvent,
  value: unknown,
  platform: string
): boolean {
  const parsed = parseShortcut(value)
  if (!parsed.valid || !parsed.binding) return false
  const parts = parsed.binding.split('+')
  const key = parts.pop()
  if (!key || shortcutKeyFromEvent(event) !== key) return false

  const modifiers = new Set(parts)
  const expectsCtrl = modifiers.has('Ctrl') || (!('darwin' === platform) && modifiers.has('Mod'))
  const expectsMeta = modifiers.has('Meta') || ('darwin' === platform && modifiers.has('Mod'))
  const expectsAlt = modifiers.has('Alt')
  const expectsShift = modifiers.has('Shift')
  return (
    event.ctrlKey === expectsCtrl &&
    event.metaKey === expectsMeta &&
    event.altKey === expectsAlt &&
    event.shiftKey === expectsShift
  )
}
