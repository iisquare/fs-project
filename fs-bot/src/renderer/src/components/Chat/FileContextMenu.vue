<script setup lang="ts">
/**
 * 文件 / 链接的通用右键菜单：右侧文件区、正文链接与 @ 引用共用。
 *
 * 本机路径的打开与定位都交给主进程（FileActionUtil），工作区外的路径也由用户这次
 * 明确点击决定；外部链接仍交给系统浏览器。菜单 Teleport 到 body，避免被聊天滚动区裁切。
 */
import { computed, nextTick, onBeforeUnmount, ref } from 'vue'
import { ElMessage } from 'element-plus'
import type { FileContextMenuHandle, FileContextTarget } from '@renderer/core/FileContext'
import FileActionUtil from '@renderer/utils/FileActionUtil'
import LayoutIcon from '@renderer/components/Layout/LayoutIcon.vue'

type FileContextAction = 'open' | 'reveal' | 'copy-path' | 'copy-name' | 'copy-file' | 'copy-image'

interface FileContextMenuState {
  visible: boolean
  x: number
  y: number
  projectId: string
  target: FileContextTarget | null
}

const menuRef = ref<HTMLElement | null>(null)
const state = ref<FileContextMenuState>({
  visible: false,
  x: 0,
  y: 0,
  projectId: '',
  target: null
})

const imageTarget = computed(() => {
  const target = state.value.target
  if (!target) return false
  if (target.image) return true
  if ('local' === target.kind) {
    return /\.(?:avif|bmp|gif|jpe?g|png|webp)$/i.test(target.path)
  }
  const source = `${target.name} ${target.url.split(/[?#]/, 1)[0]}`
  return /\.(?:avif|bmp|gif|jpe?g|png|webp)(?:\s|$)/i.test(source)
})

const headerIcon = computed(() => {
  const target = state.value.target
  if (imageTarget.value) return 'chat.file'
  if ('remote' === target?.kind) return 'chat.link'
  return target?.dir ? 'chat.folder' : 'chat.file'
})

const openIcon = computed(() => {
  const target = state.value.target
  if ('remote' === target?.kind) return 'chat.external'
  return target?.dir ? 'chat.folder' : 'chat.file'
})

const copyIcon = computed(() => ('remote' === state.value.target?.kind ? 'chat.link' : 'chat.copy'))

const kindLabel = computed(() => {
  const target = state.value.target
  if (imageTarget.value) return '图片'
  if ('remote' === target?.kind) return '外部链接'
  if (target?.dir === true) return '文件夹'
  if (target?.dir === false) return '文件'
  return '本机路径'
})

const openLabel = computed(() => {
  const target = state.value.target
  if ('remote' === target?.kind) return '在浏览器中打开'
  if (target?.image) return '打开图片'
  if (target?.dir === true) return '打开文件夹'
  if (target?.dir === false) return '打开文件'
  return '打开路径'
})

const revealLabel = computed(() => {
  const target = state.value.target
  if (target?.kind !== 'local') return ''
  if (target.image) return '打开图片位置'
  if (target.dir === true) return '打开文件夹位置'
  if (target.dir === false) return '打开文件位置'
  return '打开所在位置'
})

const copyLabel = computed(() => {
  const target = state.value.target
  if ('remote' === target?.kind) return '复制链接'
  if (target?.image) return '复制图片路径'
  if (target?.dir === true) return '复制文件夹路径'
  if (target?.dir === false) return '复制文件路径'
  return '复制路径'
})

const targetValue = computed(() => {
  const target = state.value.target
  if (!target) return ''
  return 'remote' === target.kind ? target.url : target.path
})

function onPointerDown(event: PointerEvent): void {
  if (menuRef.value?.contains(event.target as Node)) return
  close()
}

function onKeydown(event: KeyboardEvent): void {
  if ('Escape' !== event.key || !state.value.visible) return
  event.preventDefault()
  close()
}

function onViewportChange(): void {
  if (state.value.visible) close()
}

let listening = false

function listen(): void {
  if (listening) return
  listening = true
  window.addEventListener('pointerdown', onPointerDown, true)
  window.addEventListener('keydown', onKeydown)
  window.addEventListener('blur', onViewportChange)
  window.addEventListener('resize', onViewportChange)
  document.addEventListener('scroll', onViewportChange, true)
}

function unlisten(): void {
  if (!listening) return
  listening = false
  window.removeEventListener('pointerdown', onPointerDown, true)
  window.removeEventListener('keydown', onKeydown)
  window.removeEventListener('blur', onViewportChange)
  window.removeEventListener('resize', onViewportChange)
  document.removeEventListener('scroll', onViewportChange, true)
}

function close(): void {
  unlisten()
  state.value = {
    visible: false,
    x: 0,
    y: 0,
    projectId: '',
    target: null
  }
}

function open(event: MouseEvent, target: FileContextTarget, projectId = ''): void {
  event.preventDefault()
  event.stopPropagation()
  close()
  const gap = 8
  const width = 224
  const height = 'remote' === target.kind ? 226 : 276
  state.value = {
    visible: true,
    x: Math.max(gap, Math.min(event.clientX, window.innerWidth - width - gap)),
    y: Math.max(gap, Math.min(event.clientY, window.innerHeight - height - gap)),
    projectId: String(projectId ?? ''),
    target
  }
  listen()
  void nextTick(() => {
    const panel = menuRef.value
    if (!panel) return
    const rect = panel.getBoundingClientRect()
    state.value.x = Math.max(gap, Math.min(state.value.x, window.innerWidth - rect.width - gap))
    state.value.y = Math.max(gap, Math.min(state.value.y, window.innerHeight - rect.height - gap))
    panel.querySelector<HTMLButtonElement>('[role="menuitem"]')?.focus()
  })
}

async function copyText(value: string, label: string): Promise<void> {
  try {
    await navigator.clipboard.writeText(value)
    ElMessage.success(`已复制${label}`)
  } catch {
    ElMessage.error(`复制${label}失败`)
  }
}

function run(action: FileContextAction): void {
  const target = state.value.target
  if (!target) return
  const projectId = state.value.projectId
  close()
  if ('remote' === target.kind) {
    if ('open' === action) {
      window.open(target.url, '_blank', 'noopener,noreferrer')
    } else if ('copy-image' === action) {
      void FileActionUtil.copyImage(projectId, { url: target.url })
    } else if ('copy-path' === action) {
      void copyText(target.url, '链接')
    } else if ('copy-name' === action) {
      void copyText(target.name, '名称')
    }
    return
  }
  if ('open' === action) {
    void FileActionUtil.open(projectId, target.path)
  } else if ('reveal' === action) {
    void FileActionUtil.reveal(projectId, target.path)
  } else if ('copy-file' === action) {
    void FileActionUtil.copyFile(projectId, target.path, target.dir ? '文件夹' : '文件')
  } else if ('copy-image' === action) {
    void FileActionUtil.copyImage(projectId, { path: target.path })
  } else if ('copy-path' === action) {
    void copyText(target.path, target.dir === true ? '文件夹路径' : '路径')
  } else if ('copy-name' === action) {
    void copyText(target.name, '名称')
  }
}

onBeforeUnmount(unlisten)

defineExpose<FileContextMenuHandle>({ open, close })
</script>

<template>
  <Teleport to="body">
    <div
      v-if="state.visible && state.target"
      ref="menuRef"
      class="file-context-menu"
      role="menu"
      :aria-label="`${state.target.name} ${imageTarget ? '图片' : '文件'}操作`"
      :style="{ left: `${state.x}px`, top: `${state.y}px` }"
      @contextmenu.prevent
    >
      <div class="file-context-head">
        <span class="file-context-icon" aria-hidden="true">
          <LayoutIcon class="context-file-icon" :name="headerIcon" />
        </span>
        <span class="file-context-copy">
          <strong :title="state.target.name">{{ state.target.name }}</strong>
          <small :title="targetValue">{{ kindLabel }}</small>
        </span>
      </div>

      <button type="button" role="menuitem" class="file-context-item" @click="run('open')">
        <LayoutIcon class="context-file-icon" :name="openIcon" />
        <span>{{ openLabel }}</span>
      </button>
      <button
        v-if="'local' === state.target.kind"
        type="button"
        role="menuitem"
        class="file-context-item"
        @click="run('reveal')"
      >
        <LayoutIcon class="context-file-icon" name="chat.location" />
        <span>{{ revealLabel }}</span>
      </button>
      <div class="file-context-divider" role="separator" />
      <button
        v-if="imageTarget"
        type="button"
        role="menuitem"
        class="file-context-item"
        @click="run('copy-image')"
      >
        <LayoutIcon class="context-file-icon" name="chat.copy" />
        <span>复制图片</span>
      </button>
      <button
        v-if="'local' === state.target.kind"
        type="button"
        role="menuitem"
        class="file-context-item"
        @click="run('copy-file')"
      >
        <LayoutIcon class="context-file-icon" name="chat.copy" />
        <span>{{ state.target.dir ? '复制文件夹' : '复制文件' }}</span>
      </button>
      <button type="button" role="menuitem" class="file-context-item" @click="run('copy-name')">
        <LayoutIcon class="context-file-icon" name="chat.label" />
        <span>复制名称</span>
      </button>
      <button type="button" role="menuitem" class="file-context-item" @click="run('copy-path')">
        <LayoutIcon class="context-file-icon" :name="copyIcon" />
        <span>{{ copyLabel }}</span>
      </button>
    </div>
  </Teleport>
</template>

<style lang="scss" scoped>
.file-context-menu {
  position: fixed;
  z-index: 3000;
  width: 224px;
  padding: 5px;
  border: 1px solid var(--el-border-color-light);
  border-radius: 8px;
  background: var(--el-bg-color-overlay);
  box-shadow: 0 10px 30px rgb(0 0 0 / 16%);
}

.file-context-head {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 6px 8px 7px;
  margin-bottom: 4px;
  border-bottom: 1px solid var(--el-border-color-lighter);
  color: var(--el-text-color-placeholder);
}

.file-context-icon {
  display: inline-flex;
  flex: none;
  align-items: center;
  justify-content: center;
  width: 24px;
  height: 24px;
  border-radius: 5px;
  background: var(--el-fill-color-light);
}

.context-file-icon {
  flex: none;
  font-size: 14px;
}

.file-context-copy {
  display: flex;
  flex: 1;
  flex-direction: column;
  min-width: 0;

  strong,
  small {
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  strong {
    color: var(--el-text-color-primary);
    font-size: 12px;
    font-weight: 500;
    line-height: 1.4;
  }

  small {
    color: var(--el-text-color-placeholder);
    font-size: 10px;
    line-height: 1.5;
  }
}

.file-context-item {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  height: 30px;
  padding: 0 8px;
  border: none;
  border-radius: 5px;
  background: transparent;
  color: var(--el-text-color-regular);
  font-family: inherit;
  font-size: 12px;
  text-align: left;
  cursor: pointer;

  svg {
    flex: none;
    color: var(--el-text-color-placeholder);
  }

  &:hover,
  &:focus-visible {
    outline: none;
    background: var(--el-fill-color-light);
    color: var(--el-color-primary);

    svg {
      color: var(--el-color-primary);
    }
  }
}

.file-context-divider {
  height: 1px;
  margin: 4px 6px;
  background: var(--el-border-color-lighter);
}
</style>
