/** 客户端外观：跟随系统、始终浅色、始终深色 */
export const THEME_MODES = ['system', 'light', 'dark'] as const

export type ThemeMode = (typeof THEME_MODES)[number]
export type ResolvedTheme = Exclude<ThemeMode, 'system'>

export interface ThemeStatus {
  /** 用户选择并持久化的模式 */
  mode: ThemeMode
  /** 当前实际生效的外观 */
  resolved: ResolvedTheme
}

/** 未登记或损坏的取值统一回落到跟随系统 */
export function normalizeThemeMode(value: unknown): ThemeMode {
  return 'light' === value || 'dark' === value ? value : 'system'
}
