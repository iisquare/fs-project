import { beforeEach, describe, expect, it, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import { useChatViewStore } from './chatView'

const values = new Map<string, string>()

beforeEach(() => {
  values.clear()
  vi.stubGlobal('localStorage', {
    getItem: (key: string) => values.get(key) ?? null,
    setItem: (key: string, value: string) => values.set(key, value)
  })
  setActivePinia(createPinia())
})

describe('chat view display modes', () => {
  it('defaults tables and code blocks to the existing nowrap layout', () => {
    const store = useChatViewStore()
    expect(store.tableMode).toBe('nowrap')
    expect(store.codeMode).toBe('nowrap')
    expect(store.fontSize).toBe(13)
    expect(store.lineHeight).toBe(1.7)
    expect(store.zoom).toBe(100)
  })

  it('persists the selected table and code layouts', () => {
    const store = useChatViewStore()
    store.setTableMode('wrap')
    store.setCodeMode('wrap')

    expect(store.tableMode).toBe('wrap')
    expect(store.codeMode).toBe('wrap')
    expect(values.get('fs_chat_table_mode')).toBe('wrap')
    expect(values.get('fs_chat_code_mode')).toBe('wrap')

    setActivePinia(createPinia())
    const restored = useChatViewStore()
    expect(restored.tableMode).toBe('wrap')
    expect(restored.codeMode).toBe('wrap')
  })

  it('falls back to nowrap for unknown values', () => {
    values.set('fs_chat_table_mode', 'wrap')
    values.set('fs_chat_code_mode', 'wrap')
    setActivePinia(createPinia())
    const store = useChatViewStore()
    expect(store.tableMode).toBe('wrap')
    expect(store.codeMode).toBe('wrap')

    store.setTableMode('unknown')
    store.setCodeMode('unknown')

    expect(store.tableMode).toBe('nowrap')
    expect(store.codeMode).toBe('nowrap')
    expect(values.get('fs_chat_table_mode')).toBe('nowrap')
    expect(values.get('fs_chat_code_mode')).toBe('nowrap')
  })

  it('persists and bounds bubble typography settings', () => {
    const store = useChatViewStore()
    store.setFontSize(18)
    store.setLineHeight(2.1)
    store.setZoom(125)

    expect(store.fontSize).toBe(18)
    expect(store.lineHeight).toBe(2.1)
    expect(store.zoom).toBe(125)
    expect(values.get('fs_chat_font_size')).toBe('18')
    expect(values.get('fs_chat_line_height')).toBe('2.1')
    expect(values.get('fs_chat_zoom')).toBe('125')

    store.setFontSize(100)
    store.setLineHeight(0)
    store.setZoom(300)
    expect(store.fontSize).toBe(24)
    expect(store.lineHeight).toBe(1.4)
    expect(store.zoom).toBe(200)
  })

  it('resets bubble display preferences together', () => {
    const store = useChatViewStore()
    store.setTableMode('wrap')
    store.setCodeMode('wrap')
    store.setFontSize(18)
    store.setLineHeight(2.1)
    store.setZoom(125)

    store.resetContentDisplay()

    expect(store.tableMode).toBe('nowrap')
    expect(store.codeMode).toBe('nowrap')
    expect(store.fontSize).toBe(13)
    expect(store.lineHeight).toBe(1.7)
    expect(store.zoom).toBe(100)
  })
})
