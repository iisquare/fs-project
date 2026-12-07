/** 文件 / 链接右键菜单的目标；dir 未知时按通用路径文案展示 */
export type FileContextTarget =
  | { kind: 'local'; name: string; path: string; dir?: boolean; image?: boolean }
  | { kind: 'remote'; name: string; url: string; image?: boolean }

export interface FileContextMenuHandle {
  open(event: MouseEvent, target: FileContextTarget, projectId?: string): void
  close(): void
}
