import { describe, expect, it } from 'vitest'
import {
  captureShortcut,
  matchesShortcut,
  normalizeShortcut,
  shortcutLabel,
  type ShortcutInputEvent
} from './shortcuts'

function keyEvent(overrides: Partial<ShortcutInputEvent> = {}): ShortcutInputEvent {
  return {
    code: 'KeyK',
    key: 'k',
    ctrlKey: false,
    altKey: false,
    shiftKey: false,
    metaKey: false,
    ...overrides
  }
}

describe('shortcut utilities', () => {
  it('normalizes modifier order and common aliases', () => {
    expect(normalizeShortcut('shift+cmd+k')).toBe('Mod+Shift+K')
    expect(normalizeShortcut('')).toBe('')
    expect(normalizeShortcut(undefined)).toBe('Mod+F')
    expect(normalizeShortcut('invalid')).toBe('Mod+F')
  })

  it('records the platform primary modifier as Mod', () => {
    expect(captureShortcut(keyEvent({ ctrlKey: true }), 'win32').binding).toBe('Mod+K')
    expect(captureShortcut(keyEvent({ metaKey: true }), 'darwin').binding).toBe('Mod+K')
    expect(captureShortcut(keyEvent({ ctrlKey: true, shiftKey: true }), 'win32').binding).toBe(
      'Mod+Shift+K'
    )
    expect(captureShortcut(keyEvent({ code: '', key: 'k', ctrlKey: true }), 'win32').binding).toBe(
      'Mod+K'
    )
  })

  it('rejects modifier-only intent and reserved combinations', () => {
    expect(captureShortcut(keyEvent(), 'win32').valid).toBe(false)
    expect(
      captureShortcut(keyEvent({ code: 'KeyA', key: 'a', ctrlKey: true }), 'win32').valid
    ).toBe(false)
    expect(
      captureShortcut(keyEvent({ ctrlKey: true, altKey: true, shiftKey: true }), 'win32').valid
    ).toBe(false)
  })

  it('matches modifiers exactly', () => {
    expect(matchesShortcut(keyEvent({ ctrlKey: true }), 'Mod+K', 'win32')).toBe(true)
    expect(matchesShortcut(keyEvent({ ctrlKey: true, shiftKey: true }), 'Mod+K', 'win32')).toBe(
      false
    )
    expect(matchesShortcut(keyEvent({ metaKey: true }), 'Mod+K', 'darwin')).toBe(true)
    expect(matchesShortcut(keyEvent({ ctrlKey: true }), '', 'win32')).toBe(false)
  })

  it('renders platform-specific labels', () => {
    expect(shortcutLabel('Mod+Shift+K', 'win32')).toBe('Ctrl + Shift + K')
    expect(shortcutLabel('Mod+Shift+K', 'darwin')).toBe('⌘⇧K')
    expect(shortcutLabel('', 'win32')).toBe('未设置')
  })
})
