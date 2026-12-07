import { BrowserWindow, nativeTheme } from 'electron'
import { ConfigStore } from './config'
import {
  normalizeThemeMode,
  type ResolvedTheme,
  type ThemeMode,
  type ThemeStatus
} from '../shared/theme'

const WINDOW_BACKGROUND_COLORS: Record<ResolvedTheme, string> = {
  light: '#f2f3f5',
  dark: '#0a0a0a'
}

let listening = false

function currentMode(): ThemeMode {
  return normalizeThemeMode(ConfigStore.getInstance().getSettings()['theme'])
}

function currentStatus(mode = currentMode()): ThemeStatus {
  return {
    mode,
    resolved: nativeTheme.shouldUseDarkColors ? 'dark' : 'light'
  }
}

function syncWindows(): void {
  const status = currentStatus()
  const backgroundColor = WINDOW_BACKGROUND_COLORS[status.resolved]
  for (const window of BrowserWindow.getAllWindows()) {
    if (window.isDestroyed()) continue
    window.setBackgroundColor(backgroundColor)
    if (!window.webContents.isDestroyed()) {
      window.webContents.send('theme:changed', status)
    }
  }
}

/**
 * 在创建任何窗口之前应用持久化主题。
 * Electron 会把 themeSource 同步到原生窗口与 prefers-color-scheme，首帧因此不会先闪浅色再变深色。
 */
export function initTheme(): void {
  nativeTheme.themeSource = currentMode()
  if (!listening) {
    nativeTheme.on('updated', syncWindows)
    listening = true
  }
  syncWindows()
}

export function getThemeStatus(): ThemeStatus {
  return currentStatus()
}

export function setThemeMode(value: unknown): ThemeStatus {
  const mode = normalizeThemeMode(value)
  ConfigStore.getInstance().updateSetting('theme', mode)
  nativeTheme.themeSource = mode
  syncWindows()
  return currentStatus(mode)
}

/** 原生窗口在页面提交前使用同色填充，避免切换尺寸或主题时露出白色 / 黑色边缘 */
export function windowBackgroundColor(): string {
  return WINDOW_BACKGROUND_COLORS[currentStatus().resolved]
}
