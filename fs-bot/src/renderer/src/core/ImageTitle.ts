/** 图片悬浮提示：正常只显示名称，异常时在名称后补具体原因 */
export function imageTitle(name: string, error = ''): string {
  const displayName = String(name ?? '').trim() || '图片'
  const detail = String(error ?? '').trim()
  return detail ? `${displayName}：${detail}` : displayName
}
