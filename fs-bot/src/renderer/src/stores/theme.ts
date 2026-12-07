import { ref } from 'vue'
import { defineStore } from 'pinia'
import {
  normalizeThemeMode,
  type ResolvedTheme,
  type ThemeMode,
  type ThemeStatus
} from '../../../shared/theme'

let transitionTimer: number | null = null

function applyDocumentTheme(resolved: ResolvedTheme, animate: boolean): void {
  const root = document.documentElement
  const changed = root.dataset.theme !== resolved
  if (changed && animate) {
    root.classList.add('theme-transition')
    if (transitionTimer !== null) window.clearTimeout(transitionTimer)
    transitionTimer = window.setTimeout(() => {
      root.classList.remove('theme-transition')
      transitionTimer = null
    }, 240)
  }
  root.classList.toggle('dark', 'dark' === resolved)
  root.dataset.theme = resolved
  root.style.colorScheme = resolved
}

export const useThemeStore = defineStore('theme', () => {
  const media = window.matchMedia('(prefers-color-scheme: dark)')
  const initialResolved: ResolvedTheme = media.matches ? 'dark' : 'light'
  const mode = ref<ThemeMode>('system')
  const resolved = ref<ResolvedTheme>(initialResolved)
  const ready = ref(false)
  const changing = ref(false)
  let startTask: Promise<void> | null = null

  // 主进程在窗口加载前已经设置 nativeTheme.themeSource；这里先同步首帧，再回读用户配置。
  applyDocumentTheme(initialResolved, false)

  function apply(status: ThemeStatus, animate = true): void {
    mode.value = normalizeThemeMode(status?.mode)
    resolved.value = 'dark' === status?.resolved ? 'dark' : 'light'
    applyDocumentTheme(resolved.value, animate)
  }

  async function start(): Promise<void> {
    const stopListening = window.ipc.theme.onChange(apply)
    media.addEventListener('change', () => {
      // 明确选择浅色 / 深色时由主进程决定，媒体查询变化只处理跟随系统模式。
      if ('system' === mode.value) {
        apply({
          mode: 'system',
          resolved: media.matches ? 'dark' : 'light'
        })
      }
    })
    try {
      apply(await window.ipc.theme.get(), false)
      ready.value = true
    } catch (error) {
      ready.value = false
      stopListening()
      throw error
    }
  }

  function initialize(): Promise<void> {
    startTask ??= start()
    return startTask
  }

  async function setMode(value: ThemeMode): Promise<void> {
    const next = normalizeThemeMode(value)
    if (changing.value) return
    changing.value = true
    try {
      apply(await window.ipc.theme.set(next))
    } finally {
      changing.value = false
    }
  }

  return {
    mode,
    resolved,
    ready,
    changing,
    initialize,
    setMode
  }
})
