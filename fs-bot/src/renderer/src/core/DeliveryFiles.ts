import { shallowRef, watch } from 'vue'
import type { DeliveredEntry } from './FileRefs'

export interface DeliveryPathKind {
  path: string
  dir: boolean
}

/** 只保留文件：既排除消息里已标记的目录，也排除主进程按当前磁盘类型判定出的目录 */
export function withoutDirectories(
  files: DeliveredEntry[],
  kinds: DeliveryPathKind[]
): DeliveredEntry[] {
  const directories = new Set(
    kinds.filter((item) => item.dir).map((item) => String(item.path ?? ''))
  )
  return files.filter((file) => !file.dir && (!file.path || !directories.has(String(file.path))))
}

/**
 * 交付清单的显示值：旧消息只保存路径，没有可靠的目录标记；每次清单变化时请主进程
 * 按当前磁盘类型重新判断。判定完成前先不展示本机项，避免目录在历史消息里闪一下。
 */
export function useDeliveryFiles(source: () => DeliveredEntry[], projectId: () => string) {
  const visible = shallowRef<DeliveredEntry[]>([])
  let generation = 0

  watch(
    () => {
      const files = source()
      return `${projectId()}\n${files
        .map((file) => [file.url, file.path, file.dir, file.final].join('\u0001'))
        .join('\u0000')}`
    },
    async () => {
      const current = ++generation
      const files = source()
      const paths = [
        ...new Set(
          files.filter((file) => !!file.path && !file.dir).map((file) => String(file.path))
        )
      ]
      if (!paths.length) {
        visible.value = withoutDirectories(files, [])
        return
      }
      try {
        const kinds = await window.ipc.workspace.classify(projectId(), paths)
        if (current !== generation) return
        visible.value = withoutDirectories(files, kinds ?? [])
      } catch {
        if (current !== generation) return
        visible.value = withoutDirectories(files, [])
      }
    },
    { immediate: true }
  )

  return visible
}
