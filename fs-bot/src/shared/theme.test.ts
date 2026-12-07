import { describe, expect, it } from 'vitest'
import { normalizeThemeMode } from './theme'

describe('normalizeThemeMode', () => {
  it('keeps supported theme modes', () => {
    expect(normalizeThemeMode('system')).toBe('system')
    expect(normalizeThemeMode('light')).toBe('light')
    expect(normalizeThemeMode('dark')).toBe('dark')
  })

  it('falls back to following the system', () => {
    expect(normalizeThemeMode('')).toBe('system')
    expect(normalizeThemeMode('auto')).toBe('system')
    expect(normalizeThemeMode(null)).toBe('system')
    expect(normalizeThemeMode({ mode: 'dark' })).toBe('system')
  })
})
