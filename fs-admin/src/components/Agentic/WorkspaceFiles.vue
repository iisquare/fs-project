<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  Back,
  CopyDocument,
  Delete,
  Document,
  DocumentCopy,
  Download,
  EditPen,
  FolderAdd,
  FolderOpened,
  MoreFilled,
  Position,
  Refresh,
  Upload,
  View,
  WarningFilled,
} from '@element-plus/icons-vue'
import SandboxApi from '@/api/agent/SandboxApi'
import SharedSkillFileApi from '@/api/agent/SharedSkillFileApi'
import WorkspaceFilePreview from '@/components/Agentic/WorkspaceFilePreview.vue'
import ApiUtil from '@/utils/ApiUtil'
import DateUtil from '@/utils/DateUtil'

interface WorkspaceEntry {
  name: string
  path: string
  dir: boolean
  size: number
  modifiedAt: number
}

interface WorkspaceUsage {
  total: number
  free: number
  used: number
}

interface WorkspaceUploadFile {
  file: File
  relativePath: string
}

interface WorkspaceUploadPayload {
  files: WorkspaceUploadFile[]
  directories: string[]
}

interface WorkspaceFilePreviewExpose {
  open: (entry: WorkspaceEntry) => void
}

const props = withDefaults(defineProps<{
  running?: boolean
  mode?: 'workspace' | 'shared'
  spaceName?: string
  canWrite?: boolean
  canDelete?: boolean
}>(), {
  mode: 'workspace',
  spaceName: '',
  canWrite: true,
  canDelete: true
})
const sharedMode = computed(() => props.mode === 'shared')
const spaceLabel = computed(() => sharedMode.value ? '共享技能空间' : '个人空间')
const fileApi = computed(() => sharedMode.value ? SharedSkillFileApi : SandboxApi)
const currentPath = ref('')
const entries = ref<WorkspaceEntry[]>([])
const usage = ref<WorkspaceUsage | null>(null)
const loading = ref(true)
const uploading = ref(false)
const downloading = ref(false)
const downloadingPath = ref('')
const deleting = ref(false)
const selecting = ref(false)
const error = ref('')
const selectedPaths = ref<string[]>([])
const fileInput = ref<HTMLInputElement | null>(null)
const folderInput = ref<HTMLInputElement | null>(null)
const filePreviewRef = ref<WorkspaceFilePreviewExpose | null>(null)
const dragDepth = ref(0)
const uploadProgress = ref({ done: 0, total: 0, current: '' })
const moveVisible = ref(false)
const moveEntries = ref<WorkspaceEntry[]>([])
const moveEntry = ref<WorkspaceEntry | null>(null)
const movePath = ref('')
const moveLoading = ref(false)
const moving = ref(false)
const moveError = ref('')

function pathCrumbs(value: string) {
  const result = [{ label: spaceLabel.value, path: '' }]
  let current = ''
  for (const part of value.split('/').filter(Boolean)) {
    current = current ? `${current}/${part}` : part
    result.push({ label: part, path: current })
  }
  return result
}

const crumbs = computed(() => pathCrumbs(currentPath.value))
const moveCrumbs = computed(() => pathCrumbs(movePath.value))

function joinPath(parent: string, name: string): string {
  return parent ? `${parent}/${name}` : name
}

function parentPath(value: string): string {
  const parts = value.split('/').filter(Boolean)
  parts.pop()
  return parts.join('/')
}

function normalizeUploadPath(value: string): string {
  const parts = String(value ?? '').replace(/\\/g, '/').split('/').filter(Boolean)
  if (!parts.length || parts.some((part) => ['.', '..'].includes(part) || part.includes('\0'))) {
    throw new Error('文件名或目录名无效')
  }
  return parts.join('/')
}

function uploadRelativePath(file: File): string {
  const relativePath = (file as File & { webkitRelativePath?: string }).webkitRelativePath
  return normalizeUploadPath(relativePath || file.name)
}

function directoriesOf(path: string): string[] {
  const parts = path.split('/')
  parts.pop()
  const result: string[] = []
  let current = ''
  for (const part of parts) {
    current = joinPath(current, part)
    result.push(current)
  }
  return result
}

function formatSize(value: number): string {
  const size = Number(value) || 0
  if (size < 1024) return `${size} B`
  if (size < 1024 * 1024) return `${(size / 1024).toFixed(1)} KB`
  if (size < 1024 * 1024 * 1024) return `${(size / 1024 / 1024).toFixed(1)} MB`
  return `${(size / 1024 / 1024 / 1024).toFixed(1)} GB`
}

const usageText = computed(() => {
  if (!usage.value) return ''
  const used = formatSize(usage.value.used)
  if (usage.value.total <= 0) return usage.value.used > 0 ? `已用 ${used}` : ''
  return `${used} / ${formatSize(usage.value.total)}`
})

const usageTitle = computed(() => {
  if (!usage.value) return ''
  const used = formatSize(usage.value.used)
  if (usage.value.total <= 0) return `已用 ${used}`
  return `已用 ${used}，共 ${formatSize(usage.value.total)}`
})

const hasUsageQuota = computed(() => {
  return !!usage.value && usage.value.total > 0
})

const usagePercent = computed(() => {
  if (!usage.value || usage.value.total <= 0) return 0
  return Math.max(0, Math.min(100, (usage.value.used / usage.value.total) * 100))
})

const acceptsDrop = computed(() => props.canWrite && !uploading.value && !loading.value)
const dragActive = computed(() => acceptsDrop.value && dragDepth.value > 0)
const uploadStatus = computed(() => {
  if (!uploading.value) return ''
  if (!uploadProgress.value.total) return '正在准备上传…'
  return `上传 ${uploadProgress.value.done}/${uploadProgress.value.total}`
})
const selectedPathSet = computed(() => new Set(selectedPaths.value))
const selectedEntries = computed(() =>
  entries.value.filter((entry) => selectedPathSet.value.has(entry.path))
)
const selectedCount = computed(() => selectedEntries.value.length)
const allSelected = computed(
  () => entries.value.length > 0 && selectedCount.value === entries.value.length
)
const selectionIndeterminate = computed(
  () => selectedCount.value > 0 && selectedCount.value < entries.value.length
)

function isSelected(path: string): boolean {
  return selectedPathSet.value.has(path)
}

function startSelection(): void {
  if (!props.canDelete || !entries.value.length || loading.value || uploading.value) return
  selecting.value = true
}

function exitSelection(): void {
  if (deleting.value) return
  selecting.value = false
  clearSelection()
}

function toggleSelection(path: string): void {
  if (!selecting.value || deleting.value || uploading.value) return
  const index = selectedPaths.value.indexOf(path)
  if (index >= 0) selectedPaths.value.splice(index, 1)
  else selectedPaths.value.push(path)
}

function toggleSelectAll(checked: boolean | string | number): void {
  if (deleting.value || uploading.value) return
  selectedPaths.value = checked ? entries.value.map((entry) => entry.path) : []
}

function clearSelection(): void {
  selectedPaths.value = []
}

function retainCurrentSelection(): void {
  const paths = new Set(entries.value.map((entry) => entry.path))
  selectedPaths.value = selectedPaths.value.filter((path) => paths.has(path))
}

function formatModifiedAt(value: number): string {
  return value ? DateUtil.format(value, 'MM-dd HH:mm') : ''
}

function fileSuffix(name: string): string {
  const value = String(name ?? '').trim()
  const index = value.lastIndexOf('.')
  if (index <= 0 || index === value.length - 1) return '文件'
  return value.slice(index + 1).toUpperCase()
}

function entryMeta(entry: WorkspaceEntry): string {
  const modified = formatModifiedAt(entry.modifiedAt)
  const fileMeta = entry.dir ? ['文件夹'] : [formatSize(entry.size), fileSuffix(entry.name)]
  return [...fileMeta, modified].filter(Boolean).join(' · ')
}

async function load(path = currentPath.value): Promise<void> {
  const previousPath = currentPath.value
  loading.value = true
  error.value = ''
  try {
    const data: any = ApiUtil.data(await fileApi.value.list(path)) ?? {}
    const nextPath = String(data.path ?? path)
    if (nextPath !== previousPath) {
      selecting.value = false
      clearSelection()
    }
    currentPath.value = nextPath
    entries.value = Array.isArray(data.entries) ? data.entries : []
    retainCurrentSelection()
  } catch (problem: any) {
    error.value = ApiUtil.message(problem) || `读取${spaceLabel.value}失败`
    entries.value = []
    selecting.value = false
    clearSelection()
  } finally {
    loading.value = false
  }
}

async function loadUsage(): Promise<void> {
  try {
    usage.value = ApiUtil.data(await fileApi.value.usage()) as WorkspaceUsage
  } catch {
    usage.value = null
  }
}

async function refresh(): Promise<void> {
  await Promise.all([load(), loadUsage()])
}

function openEntry(entry: WorkspaceEntry): void {
  if (entry.dir) {
    void load(entry.path)
  } else {
    filePreviewRef.value?.open(entry)
  }
}

function handleEntryClick(entry: WorkspaceEntry): void {
  if (selecting.value) toggleSelection(entry.path)
  else openEntry(entry)
}

function loadPreview(path: string): Promise<{ blob: Blob; filename: string }> {
  return fileApi.value.download(path)
}

function saveDownload(blob: Blob, filename: string): void {
  const link = document.createElement('a')
  link.href = URL.createObjectURL(blob)
  link.download = filename
  link.click()
  setTimeout(() => URL.revokeObjectURL(link.href), 1000)
}

async function download(entry: WorkspaceEntry): Promise<void> {
  if (downloading.value) return
  downloading.value = true
  downloadingPath.value = entry.path
  try {
    const { blob, filename } = await fileApi.value.download(entry.path)
    saveDownload(blob, filename)
  } catch (problem: any) {
    ElMessage.error(ApiUtil.message(problem) || '下载失败')
  } finally {
    downloading.value = false
    downloadingPath.value = ''
  }
}

async function downloadDirectory(path = currentPath.value): Promise<void> {
  if (downloading.value) return
  downloading.value = true
  downloadingPath.value = path
  try {
    const { blob, filename } = await fileApi.value.downloadDirectory(path)
    saveDownload(blob, filename)
    ElMessage.success('目录已打包下载')
  } catch (problem: any) {
    ElMessage.error(ApiUtil.message(problem) || '目录下载失败')
  } finally {
    downloading.value = false
    downloadingPath.value = ''
  }
}

function chooseUpload(): void {
  fileInput.value?.click()
}

function chooseFolderUpload(): void {
  folderInput.value?.click()
}

function handleUploadCommand(command: 'file' | 'folder'): void {
  if ('folder' === command) chooseFolderUpload()
  else chooseUpload()
}

function selectedFilesPayload(files: File[]): WorkspaceUploadPayload {
  const payload: WorkspaceUploadPayload = { files: [], directories: [] }
  const directories = new Set<string>()
  for (const file of files) {
    const relativePath = uploadRelativePath(file)
    payload.files.push({ file, relativePath })
    for (const directory of directoriesOf(relativePath)) directories.add(directory)
  }
  payload.directories = Array.from(directories)
  return payload
}

async function readDirectoryEntries(
  directory: FileSystemDirectoryEntry
): Promise<FileSystemEntry[]> {
  const reader = directory.createReader()
  const result: FileSystemEntry[] = []
  while (true) {
    const batch = await new Promise<FileSystemEntry[]>((resolve, reject) => {
      reader.readEntries(resolve, reject)
    })
    if (!batch.length) return result
    result.push(...batch)
  }
}

async function collectDroppedEntry(
  entry: FileSystemEntry,
  parent: string,
  payload: WorkspaceUploadPayload
): Promise<void> {
  const relativePath = normalizeUploadPath(joinPath(parent, entry.name))
  if (entry.isFile) {
    const file = await new Promise<File>((resolve, reject) => {
      ;(entry as FileSystemFileEntry).file(resolve, reject)
    })
    payload.files.push({ file, relativePath })
    return
  }
  if (!entry.isDirectory) return
  payload.directories.push(relativePath)
  const children = await readDirectoryEntries(entry as FileSystemDirectoryEntry)
  for (const child of children) await collectDroppedEntry(child, relativePath, payload)
}

async function droppedPayload(transfer: DataTransfer): Promise<WorkspaceUploadPayload> {
  // 条目必须在 drop 事件同步阶段取出，事件结束后 DataTransfer 就不能再读。
  const entries: FileSystemEntry[] = []
  for (const item of Array.from(transfer.items ?? [])) {
    if ('file' !== item.kind) continue
    const entry = item.webkitGetAsEntry?.()
    if (entry) entries.push(entry)
  }
  if (!entries.length) return selectedFilesPayload(Array.from(transfer.files ?? []))

  const payload: WorkspaceUploadPayload = { files: [], directories: [] }
  for (const entry of entries) await collectDroppedEntry(entry, '', payload)
  return payload
}

async function uploadPayload(payload: WorkspaceUploadPayload): Promise<void> {
  if (!props.canWrite || uploading.value) return
  const files = new Map<string, File>()
  for (const item of payload.files) files.set(item.relativePath, item.file)
  const directories = new Set(payload.directories)
  if (!files.size && !directories.size) {
    ElMessage.warning('没有可上传的文件或目录')
    return
  }

  const fileDirectories = new Set<string>()
  for (const relativePath of files.keys()) {
    for (const directory of directoriesOf(relativePath)) {
      directories.add(directory)
      fileDirectories.add(directory)
    }
  }
  // 上传文件时会自动创建父目录，只需补传空目录叶子；mkdir 会一并创建其父目录。
  const emptyLeafDirectories = Array.from(directories).filter((directory) => {
    const hasChildDirectory = Array.from(directories).some((other) =>
      other.startsWith(`${directory}/`)
    )
    return !hasChildDirectory && !fileDirectories.has(directory)
  })

  uploading.value = true
  uploadProgress.value = { done: 0, total: files.size, current: '' }
  const basePath = currentPath.value
  let createdDirectories = 0
  let uploadedFiles = 0
  let activePath = ''
  try {
    for (const directory of emptyLeafDirectories) {
      activePath = directory
      await fileApi.value.mkdir(joinPath(basePath, directory))
      createdDirectories++
    }
    for (const [relativePath, file] of files) {
      activePath = relativePath
      uploadProgress.value.current = relativePath
      try {
        await fileApi.value.upload(joinPath(basePath, relativePath), file)
      } catch (problem: any) {
        throw { uploadPath: relativePath, problem }
      }
      uploadedFiles++
      uploadProgress.value.done = uploadedFiles
    }
    await refresh()
    const details = [
      uploadedFiles ? `${uploadedFiles} 个文件` : '',
      createdDirectories ? `${createdDirectories} 个目录` : ''
    ].filter(Boolean)
    ElMessage.success(`已上传：${details.join('，')}`)
  } catch (problem: any) {
    const failedPath = String(problem?.uploadPath ?? activePath)
    const reason = ApiUtil.message(problem?.problem ?? problem) || '上传失败'
    ElMessage.error(`${failedPath ? `${failedPath}：` : ''}${reason}`)
  } finally {
    uploading.value = false
    uploadProgress.value = { done: 0, total: 0, current: '' }
  }
}

async function handleUpload(event: Event): Promise<void> {
  const input = event.target as HTMLInputElement
  const files = Array.from(input.files ?? [])
  input.value = ''
  if (!files.length) return
  await uploadPayload(selectedFilesPayload(files))
}

async function handleFolderUpload(event: Event): Promise<void> {
  const input = event.target as HTMLInputElement
  const files = Array.from(input.files ?? [])
  input.value = ''
  if (!files.length) return
  await uploadPayload(selectedFilesPayload(files))
}

function carriesFiles(event: DragEvent): boolean {
  const types = event.dataTransfer?.types
  return !!types && Array.from(types).includes('Files')
}

function onDragEnter(event: DragEvent): void {
  if (!acceptsDrop.value || !carriesFiles(event)) return
  event.preventDefault()
  dragDepth.value++
}

function onDragOver(event: DragEvent): void {
  if (!props.canWrite || !carriesFiles(event)) return
  event.preventDefault()
  if (event.dataTransfer) event.dataTransfer.dropEffect = acceptsDrop.value ? 'copy' : 'none'
}

function onDragLeave(event: DragEvent): void {
  if (!dragDepth.value) return
  const box = (event.currentTarget as HTMLElement | null)?.getBoundingClientRect()
  const known = 0 !== event.clientX || 0 !== event.clientY
  const inside =
    !known ||
    (!!box &&
      event.clientX >= box.left &&
      event.clientX <= box.right &&
      event.clientY >= box.top &&
      event.clientY <= box.bottom)
  dragDepth.value = inside ? Math.max(0, dragDepth.value - 1) : 0
}

async function onDrop(event: DragEvent): Promise<void> {
  if (!carriesFiles(event)) return
  event.preventDefault()
  dragDepth.value = 0
  if (!acceptsDrop.value || !event.dataTransfer) return
  try {
    await uploadPayload(await droppedPayload(event.dataTransfer))
  } catch (problem: any) {
    ElMessage.error(ApiUtil.message(problem) || '读取拖入内容失败')
  }
}

async function createFolder(): Promise<void> {
  try {
    const { value } = await ElMessageBox.prompt('请输入目录名称', '新建目录', {
      inputPattern: /^[^/\\\0]{1,128}$/,
      inputErrorMessage: '名称不能包含路径分隔符'
    })
    await fileApi.value.mkdir(joinPath(currentPath.value, value.trim()))
    refresh()
  } catch (problem: any) {
    if ('cancel' === problem) return
    ElMessage.error(ApiUtil.message(problem) || '新建目录失败')
  }
}

async function rename(entry: WorkspaceEntry): Promise<void> {
  try {
    const { value } = await ElMessageBox.prompt('请输入新名称', '重命名', {
      inputValue: entry.name,
      inputPattern: /^[^/\\\0]{1,128}$/,
      inputErrorMessage: '名称不能包含路径分隔符'
    })
    await fileApi.value.move(entry.path, joinPath(parentPath(entry.path), value.trim()), false)
    refresh()
  } catch (problem: any) {
    if ('cancel' === problem) return
    ElMessage.error(ApiUtil.message(problem) || '重命名失败')
  }
}

async function copy(entry: WorkspaceEntry): Promise<void> {
  try {
    const { value } = await ElMessageBox.prompt('请输入副本路径', '复制', {
      inputValue: joinPath(currentPath.value, `${entry.name}-copy`)
    })
    await fileApi.value.copy(entry.path, value.trim(), false)
    refresh()
  } catch (problem: any) {
    if ('cancel' === problem) return
    ElMessage.error(ApiUtil.message(problem) || '复制失败')
  }
}

async function copyName(entry: WorkspaceEntry): Promise<void> {
  try {
    if (navigator.clipboard?.writeText) {
      await navigator.clipboard.writeText(entry.name)
    } else {
      const input = document.createElement('textarea')
      input.value = entry.name
      input.style.position = 'fixed'
      input.style.opacity = '0'
      document.body.appendChild(input)
      try {
        input.select()
        if (!document.execCommand('copy')) throw new Error('copy failed')
      } finally {
        input.remove()
      }
    }
    ElMessage.success(`已复制名称「${entry.name}」`)
  } catch {
    ElMessage.error('复制名称失败')
  }
}

async function loadMoveDirectory(path: string): Promise<void> {
  moveLoading.value = true
  moveError.value = ''
  try {
    const data: any = ApiUtil.data(await fileApi.value.list(path)) ?? {}
    movePath.value = String(data.path ?? path)
    moveEntries.value = Array.isArray(data.entries)
      ? data.entries.filter((entry: WorkspaceEntry) => entry.dir)
      : []
  } catch (problem: any) {
    moveError.value = ApiUtil.message(problem) || '读取目标目录失败'
    moveEntries.value = []
  } finally {
    moveLoading.value = false
  }
}

function openMove(entry: WorkspaceEntry): void {
  moveEntry.value = entry
  movePath.value = currentPath.value
  moveEntries.value = []
  moveError.value = ''
  moveVisible.value = true
  void loadMoveDirectory(movePath.value)
}

function moveTarget(): string {
  if (!moveEntry.value) return ''
  return joinPath(movePath.value, moveEntry.value.name)
}

function moveBlocked(): boolean {
  const entry = moveEntry.value
  if (!entry) return true
  const target = moveTarget()
  if (target === entry.path) return true
  return entry.dir && (movePath.value === entry.path || movePath.value.startsWith(`${entry.path}/`))
}

async function submitMove(): Promise<void> {
  const entry = moveEntry.value
  if (!entry || moving.value) return
  if (moveBlocked()) {
    ElMessage.warning(
      moveTarget() === entry.path ? '文件或目录已在这个位置' : '不能把目录移动到自身或其子目录'
    )
    return
  }
  moving.value = true
  try {
    await fileApi.value.move(entry.path, moveTarget(), false)
    ElMessage.success(`已将「${entry.name}」移动到 ${movePath.value || spaceLabel.value}`)
    moveVisible.value = false
    refresh()
  } catch (problem: any) {
    ElMessage.error(ApiUtil.message(problem) || '移动失败')
  } finally {
    moving.value = false
  }
}

async function remove(entry: WorkspaceEntry): Promise<void> {
  try {
    await ElMessageBox.confirm(
      entry.dir
        ? `确定删除「${entry.name}」及其中的全部内容吗？`
        : `确定删除「${entry.name}」吗？`,
      '删除',
      { type: 'warning' }
    )
    await fileApi.value.remove(entry.path)
    await refresh()
  } catch (problem: any) {
    if ('cancel' === problem) return
    ElMessage.error(ApiUtil.message(problem) || '删除失败')
  }
}

async function removeSelected(): Promise<void> {
  const targets = [...selectedEntries.value]
  if (!props.canDelete || deleting.value || uploading.value || !targets.length) return
  const hasDirectory = targets.some((entry) => entry.dir)
  const suffix = hasDirectory ? '文件夹中的内容也会一并删除，且无法恢复。' : '删除后无法恢复。'
  try {
    await ElMessageBox.confirm(
      targets.length === 1
        ? `确定删除「${targets[0].name}」吗？${suffix}`
        : `确定删除选中的 ${targets.length} 项吗？${suffix}`,
      `删除 ${targets.length} 项`,
      {
        type: 'warning',
        confirmButtonText: '删除',
        cancelButtonText: '取消'
      }
    )
  } catch {
    return
  }

  deleting.value = true
  const failed: Array<{ entry: WorkspaceEntry; reason: string }> = []
  let deleted = 0
  try {
    for (const entry of targets) {
      try {
        await fileApi.value.remove(entry.path, {
          success: false,
          warning: false,
          error: false
        })
        deleted++
      } catch (problem: any) {
        failed.push({
          entry,
          reason: ApiUtil.message(problem) || '删除失败'
        })
      }
    }
    selectedPaths.value = failed.map((item) => item.entry.path)
    await refresh()
    if (!failed.length) {
      selecting.value = false
      ElMessage.success(`已删除 ${deleted} 项`)
      return
    }
    const first = failed[0]
    const failedLabel =
      failed.length > 1 ? `${first.entry.name} 等 ${failed.length} 项` : first.entry.name
    const detail = `${failedLabel}：${first.reason}`
    if (!deleted) {
      ElMessage.error(`删除失败，${detail}`)
    } else {
      ElMessage.warning(`已删除 ${deleted} 项，${failed.length} 项失败。${detail}`)
    }
  } finally {
    deleting.value = false
  }
}

type WorkspaceCommand =
  | 'preview'
  | 'download'
  | 'download-directory'
  | 'copy-name'
  | 'rename'
  | 'copy'
  | 'move'
  | 'delete'

function handleEntryCommand(entry: WorkspaceEntry, command: WorkspaceCommand): void {
  if (['move', 'rename', 'copy'].includes(command) && !props.canWrite) return
  if ('delete' === command && !props.canDelete) return
  if ('preview' === command) {
    if (!entry.dir) filePreviewRef.value?.open(entry)
  } else if ('download' === command) {
    if (!entry.dir) void download(entry)
  } else if ('download-directory' === command) {
    if (entry.dir) void downloadDirectory(entry.path)
  } else if ('copy-name' === command) {
    void copyName(entry)
  } else if ('rename' === command) {
    void rename(entry)
  } else if ('copy' === command) {
    void copy(entry)
  } else if ('move' === command) {
    openMove(entry)
  } else if ('delete' === command) {
    void remove(entry)
  }
}

watch(
  () => !!props.running,
  (value, previous) => {
    if (previous && !value) refresh()
  }
)

onMounted(refresh)
defineExpose({ refresh })
</script>

<template>
  <section
    class="workspace-files"
    @dragenter="onDragEnter"
    @dragover="onDragOver"
    @dragleave="onDragLeave"
    @drop="onDrop">
    <header class="workspace-toolbar">
      <div class="workspace-toolbar-main">
        <el-tooltip v-if="currentPath" content="返回上一级" placement="top">
          <el-button
            class="workspace-icon-button"
            circle
            text
            :icon="Back"
            aria-label="返回上一级"
            @click="load(parentPath(currentPath))" />
        </el-tooltip>
        <span v-else-if="spaceName" class="workspace-space-name">{{ spaceName }}</span>
        <div class="workspace-toolbar-actions">
          <el-dropdown
            v-if="canWrite"
            class="workspace-upload-dropdown"
            trigger="click"
            :disabled="!canWrite || loading || uploading || deleting"
            @command="handleUploadCommand">
            <el-button
              class="workspace-primary-action"
              size="small"
              type="primary"
              :icon="Upload"
              :loading="uploading"
              :disabled="loading || deleting">
              上传
            </el-button>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item command="file" :icon="Document">上传文件</el-dropdown-item>
                <el-dropdown-item command="folder" :icon="FolderOpened">上传文件夹</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
          <el-tooltip content="在当前目录新建文件夹" placement="top">
            <el-button
              v-if="canWrite"
              class="workspace-secondary-action"
              size="small"
              :icon="FolderAdd"
              :disabled="loading || deleting"
              @click="createFolder">
              新建目录
            </el-button>
          </el-tooltip>
        </div>
        <input ref="fileInput" class="workspace-file-input" type="file" multiple @change="handleUpload" />
        <input
          ref="folderInput"
          class="workspace-file-input"
          type="file"
          multiple
          webkitdirectory
          @change="handleFolderUpload" />
      </div>
      <span class="workspace-toolbar-divider" aria-hidden="true" />
      <el-tooltip
        v-if="currentPath || !sharedMode"
        :content="currentPath ? '下载当前目录（含子目录）' : `下载整个${spaceLabel}`"
        placement="top">
        <el-button
          class="workspace-icon-button"
          circle
          text
          :icon="Download"
          :loading="downloading"
          :disabled="loading || deleting"
          aria-label="下载当前目录"
          @click="downloadDirectory()" />
      </el-tooltip>
      <el-tooltip content="刷新" placement="top">
        <el-button
          class="workspace-icon-button"
          circle
          text
          :icon="Refresh"
          :loading="loading"
          :disabled="deleting"
          aria-label="刷新"
          @click="refresh" />
      </el-tooltip>
    </header>

    <div v-if="currentPath" class="workspace-path">
      <div class="workspace-crumbs">
        <template v-for="(crumb, index) in crumbs" :key="crumb.path">
          <span v-if="index" class="workspace-crumb-separator" aria-hidden="true">›</span>
          <button
            type="button"
            :disabled="index === crumbs.length - 1"
            @click="load(crumb.path)">
            {{ crumb.label }}
          </button>
        </template>
      </div>
    </div>

    <el-scrollbar class="workspace-list" v-loading="loading">
      <div v-if="error" class="workspace-feedback" role="alert">
        <el-icon class="workspace-feedback-icon"><WarningFilled /></el-icon>
        <span>{{ error }}</span>
        <el-button link type="primary" @click="refresh">重新读取</el-button>
      </div>
      <el-empty
        v-else-if="!entries.length && !loading"
        class="workspace-empty-state"
        description="当前目录为空"
        :image-size="56">
        <el-button
          v-if="canWrite"
          size="small"
          type="primary"
          plain
          :icon="Upload"
          @click="chooseUpload">
          上传文件
        </el-button>
      </el-empty>
      <div v-else-if="entries.length" class="workspace-table">
        <div
          v-for="entry in entries"
          :key="entry.path"
          class="workspace-row"
          :class="{ 'is-selected': selecting && isSelected(entry.path) }">
          <el-checkbox
            v-if="selecting"
            class="workspace-selector"
            :model-value="isSelected(entry.path)"
            :disabled="deleting || uploading || loading"
            :aria-label="`选择 ${entry.name}`"
            @change="toggleSelection(entry.path)" />
          <button
            type="button"
            class="workspace-name"
            :title="entry.path"
            @click="handleEntryClick(entry)">
            <span class="workspace-entry-icon" :class="{ 'is-folder': entry.dir }">
              <el-icon><FolderOpened v-if="entry.dir" /><Document v-else /></el-icon>
            </span>
            <span class="workspace-entry-main">
              <span class="workspace-entry-name">{{ entry.name }}</span>
              <span class="workspace-entry-meta">{{ entryMeta(entry) }}</span>
            </span>
          </button>
          <div v-if="!selecting" class="workspace-actions">
            <el-dropdown
              trigger="click"
              :disabled="loading || deleting || downloading"
              @command="(command: WorkspaceCommand) => handleEntryCommand(entry, command)">
              <el-button
                class="workspace-action-button"
                circle
                text
                :icon="MoreFilled"
                :loading="downloadingPath === entry.path"
                :aria-label="downloadingPath === entry.path ? '正在下载' : '更多操作'" />
              <template #dropdown>
                <el-dropdown-menu>
                  <el-dropdown-item v-if="!entry.dir" command="preview" :icon="View">预览</el-dropdown-item>
                  <el-dropdown-item v-if="!entry.dir" command="download" :icon="Download">下载</el-dropdown-item>
                  <el-dropdown-item
                    v-else
                    command="download-directory"
                    :icon="Download">
                    下载目录
                  </el-dropdown-item>
                  <el-dropdown-item v-if="canWrite" command="move" :icon="Position">移动到</el-dropdown-item>
                  <el-dropdown-item v-if="canWrite" command="rename" :icon="EditPen">重命名</el-dropdown-item>
                  <el-dropdown-item v-if="canWrite" command="copy" :icon="CopyDocument">复制</el-dropdown-item>
                  <el-dropdown-item command="copy-name" :icon="DocumentCopy">复制名称</el-dropdown-item>
                  <el-dropdown-item v-if="canDelete" command="delete" :icon="Delete" divided>删除</el-dropdown-item>
                </el-dropdown-menu>
              </template>
            </el-dropdown>
          </div>
        </div>
      </div>
    </el-scrollbar>

    <footer class="workspace-footer">
      <div class="workspace-footer-main">
        <el-checkbox
          v-if="selecting && entries.length"
          class="workspace-select-all"
          :model-value="allSelected"
          :indeterminate="selectionIndeterminate"
          :disabled="loading || deleting || uploading"
          @change="toggleSelectAll">
          全选
        </el-checkbox>
        <span
          v-if="uploading"
          class="workspace-footer-state"
          :title="uploadProgress.current">
          {{ uploadStatus }}
        </span>
        <span v-else-if="selecting" class="workspace-selection-count">
          已选 {{ selectedCount }} 项
        </span>
        <span v-else>{{ entries.length }} 项</span>
        <el-button
          v-if="selecting"
          class="workspace-selection-clear"
          link
          size="small"
          :disabled="deleting"
          @click="selectedCount ? clearSelection() : exitSelection()">
          {{ selectedCount ? '清空' : '取消' }}
        </el-button>
        <el-button
          v-else-if="canDelete && entries.length"
          class="workspace-selection-clear"
          link
          size="small"
          :disabled="loading || uploading"
          @click="startSelection">
          批量选择
        </el-button>
      </div>
      <el-button
        v-if="selecting"
        class="workspace-batch-delete"
        size="small"
        type="danger"
        text
        :icon="Delete"
        :loading="deleting"
        :disabled="!selectedCount || loading || uploading"
        @click="removeSelected">
        删除所选
      </el-button>
      <span v-else-if="usageText" class="workspace-usage" :title="usageTitle">
        <span v-if="hasUsageQuota" class="workspace-usage-bar" aria-hidden="true">
          <span class="workspace-usage-value" :style="{ width: usagePercent + '%' }" />
        </span>
        {{ usageText }}
      </span>
    </footer>

    <WorkspaceFilePreview ref="filePreviewRef" :loader="loadPreview" />

    <el-dialog
      v-model="moveVisible"
      title="移动到"
      width="420px"
      class="workspace-move-dialog"
      :close-on-click-modal="!moving"
      :close-on-press-escape="!moving"
      :show-close="!moving">
      <div v-if="moveEntry" class="workspace-move-source">
        <span class="workspace-entry-icon" :class="{ 'is-folder': moveEntry.dir }">
          <el-icon><FolderOpened v-if="moveEntry.dir" /><Document v-else /></el-icon>
        </span>
        <span class="workspace-move-source-main">
          <strong>{{ moveEntry.name }}</strong>
          <span>{{ moveEntry.path }}</span>
        </span>
      </div>

      <div class="workspace-move-browser" v-loading="moveLoading">
        <div class="workspace-move-crumbs">
          <template v-for="(crumb, index) in moveCrumbs" :key="crumb.path">
            <span v-if="index" class="workspace-crumb-separator" aria-hidden="true">›</span>
            <button
              type="button"
              :disabled="index === moveCrumbs.length - 1 || moving"
              @click="loadMoveDirectory(crumb.path)">
              {{ crumb.label }}
            </button>
          </template>
        </div>
        <el-scrollbar class="workspace-move-list" max-height="240px">
          <div v-if="moveError" class="workspace-move-empty is-error">{{ moveError }}</div>
          <div v-else-if="!moveEntries.length && !moveLoading" class="workspace-move-empty">
            {{ movePath ? '当前目录没有子目录' : `${spaceLabel}没有子目录` }}
          </div>
          <button
            v-for="entry in moveEntries"
            :key="entry.path"
            type="button"
            class="workspace-move-entry"
            :disabled="moving"
            @click="loadMoveDirectory(entry.path)">
            <el-icon><FolderOpened /></el-icon>
            <span>{{ entry.name }}</span>
          </button>
        </el-scrollbar>
      </div>

      <template #footer>
        <el-button :disabled="moving" @click="moveVisible = false">取消</el-button>
        <el-button type="primary" :loading="moving" :disabled="moveBlocked()" @click="submitMove">
          移动到此处
        </el-button>
      </template>
    </el-dialog>

    <div v-if="dragActive" class="workspace-drop-mask" aria-hidden="true">
      <el-icon class="workspace-drop-icon"><Upload /></el-icon>
      <strong>释放以上传</strong>
      <span>支持文件、文件夹及多选内容</span>
    </div>
  </section>
</template>

<style scoped>
.workspace-files {
  position: relative;
  display: flex;
  width: 100%;
  min-height: 0;
  flex: 1;
  flex-direction: column;
  background: var(--el-bg-color);
}

.workspace-toolbar {
  display: flex;
  flex: none;
  align-items: center;
  gap: 8px;
  box-sizing: border-box;
  height: 46px;
  min-width: 0;
  padding: 0 14px;
  border-bottom: 1px solid var(--el-border-color-lighter);
}

.workspace-toolbar-main {
  display: flex;
  flex: 1;
  min-width: 0;
  align-items: center;
  gap: 8px;
}

.workspace-space-name {
  max-width: 86px;
  flex: none;
  overflow: hidden;
  padding: 0 4px;
  color: var(--el-color-primary);
  font-size: 13px;
  font-weight: 600;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.workspace-toolbar-actions {
  display: flex;
  min-width: 0;
  align-items: center;
  gap: 6px;
}

.workspace-upload-dropdown {
  flex: none;
}

.workspace-toolbar :deep(.el-button + .el-button) {
  margin-left: 0;
}

.workspace-primary-action,
.workspace-secondary-action {
  height: 28px;
  padding: 0 10px;
  border-radius: 7px;
  white-space: nowrap;
  transition:
    color 0.18s,
    border-color 0.18s,
    background-color 0.18s,
    box-shadow 0.18s;
}

.workspace-primary-action {
  font-weight: 500;
  box-shadow: 0 2px 5px var(--el-color-primary-light-7);
}

.workspace-primary-action:hover:not(.is-disabled) {
  box-shadow: 0 3px 8px var(--el-color-primary-light-5);
}

.workspace-secondary-action {
  border-color: var(--el-border-color-lighter);
  background: var(--el-fill-color-lighter);
  color: var(--el-text-color-regular);
}

.workspace-secondary-action:hover:not(.is-disabled) {
  border-color: var(--el-color-primary-light-7);
  background: var(--el-color-primary-light-9);
  color: var(--el-color-primary);
}

.workspace-icon-button {
  width: 30px;
  height: 30px;
  padding: 0;
  flex: none;
  border-radius: 7px;
  transition:
    color 0.18s,
    background-color 0.18s;
}

.workspace-icon-button:hover:not(.is-disabled) {
  background: var(--el-fill-color-light);
  color: var(--el-color-primary);
}

.workspace-toolbar-divider {
  flex: none;
  width: 1px;
  height: 18px;
  background: var(--el-border-color-lighter);
}

.workspace-path {
  flex: none;
  min-width: 0;
  padding: 6px 14px;
}

.workspace-crumbs {
  display: flex;
  align-items: center;
  min-width: 0;
  overflow-x: auto;
  white-space: nowrap;
  scrollbar-width: none;
}

.workspace-crumbs::-webkit-scrollbar {
  display: none;
}

.workspace-crumbs button {
  flex: none;
  border: 0;
  border-radius: 4px;
  background: transparent;
  color: var(--el-text-color-secondary);
  padding: 2px 4px;
  font: inherit;
  font-size: 12px;
  cursor: pointer;
}

.workspace-crumbs button:hover:not(:disabled) {
  background: var(--el-fill-color);
  color: var(--el-color-primary);
}

.workspace-crumbs button:disabled {
  cursor: default;
  color: var(--el-text-color-primary);
  font-weight: 500;
}

.workspace-crumb-separator {
  flex: none;
  color: var(--el-text-color-placeholder);
  font-size: 13px;
}

.workspace-usage {
  display: flex;
  height: 24px;
  flex: none;
  align-self: center;
  align-items: center;
  gap: 6px;
  margin-left: auto;
  color: var(--el-text-color-placeholder);
  font-size: 10px;
  white-space: nowrap;
}

.workspace-usage-bar {
  display: block;
  width: 36px;
  height: 4px;
  overflow: hidden;
  border-radius: 999px;
  background: var(--el-fill-color-dark);
}

.workspace-usage-value {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: var(--el-color-primary);
}

.workspace-list {
  position: relative;
  width: 100%;
  min-height: 0;
  flex: 1;
}

.workspace-list :deep(.el-scrollbar__view) {
  min-height: 100%;
}

.workspace-footer {
  display: flex;
  flex: none;
  height: 32px;
  min-height: 32px;
  box-sizing: border-box;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 0 14px;
  border-top: 1px solid var(--el-border-color-lighter);
  background: var(--el-fill-color-lighter);
  color: var(--el-text-color-placeholder);
  font-size: 11px;
  line-height: 24px;
}

.workspace-footer-main {
  display: flex;
  height: 100%;
  min-width: 0;
  flex: 1;
  align-items: center;
  gap: 7px;
}

.workspace-footer-main > span {
  display: inline-flex;
  height: 24px;
  align-items: center;
  line-height: 24px;
}

.workspace-footer-main :deep(.el-checkbox) {
  height: 24px;
  margin-right: 0;
  align-items: center;
  line-height: 24px;
}

.workspace-footer-main :deep(.el-checkbox__label) {
  padding-left: 4px;
  color: var(--el-text-color-secondary);
  font-size: 11px;
  line-height: 24px;
}

.workspace-selection-count {
  min-width: 0;
  overflow: hidden;
  color: var(--el-color-primary);
  text-overflow: ellipsis;
  white-space: nowrap;
}

.workspace-selection-clear {
  display: inline-flex;
  height: 24px;
  flex: none;
  align-items: center;
  justify-content: center;
  margin: 0;
  padding: 0 2px;
  font-size: 11px;
  line-height: 24px;
}

.workspace-batch-delete {
  display: inline-flex;
  height: 24px;
  flex: none;
  align-self: center;
  align-items: center;
  justify-content: center;
  margin-left: 8px;
  padding: 0 8px;
  font-size: 11px;
  line-height: 24px;
}

.workspace-footer-state {
  min-width: 0;
  overflow: hidden;
  line-height: 24px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.workspace-move-source {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 9px;
  background: var(--el-fill-color-lighter);
}

.workspace-move-source-main {
  display: flex;
  min-width: 0;
  flex-direction: column;
  gap: 2px;
}

.workspace-move-source-main strong,
.workspace-move-source-main span {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.workspace-move-source-main strong {
  color: var(--el-text-color-primary);
  font-size: 13px;
  font-weight: 500;
}

.workspace-move-source-main span {
  color: var(--el-text-color-placeholder);
  font-size: 11px;
}

.workspace-move-browser {
  min-height: 120px;
  margin-top: 12px;
  overflow: hidden;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 9px;
}

.workspace-move-crumbs {
  display: flex;
  min-width: 0;
  align-items: center;
  overflow-x: auto;
  padding: 6px 9px;
  border-bottom: 1px solid var(--el-border-color-lighter);
  background: var(--el-fill-color-lighter);
  white-space: nowrap;
  scrollbar-width: none;
}

.workspace-move-crumbs::-webkit-scrollbar {
  display: none;
}

.workspace-move-crumbs button {
  flex: none;
  border: 0;
  border-radius: 4px;
  background: transparent;
  color: var(--el-text-color-secondary);
  padding: 2px 4px;
  font: inherit;
  font-size: 11px;
  cursor: pointer;
}

.workspace-move-crumbs button:hover:not(:disabled) {
  background: var(--el-fill-color);
  color: var(--el-color-primary);
}

.workspace-move-crumbs button:disabled {
  color: var(--el-text-color-primary);
  cursor: default;
}

.workspace-move-list {
  min-height: 120px;
}

.workspace-move-list :deep(.el-scrollbar__view) {
  padding: 5px;
}

.workspace-move-entry {
  display: flex;
  width: 100%;
  align-items: center;
  gap: 9px;
  border: 0;
  border-radius: 7px;
  background: transparent;
  color: var(--el-text-color-regular);
  padding: 8px 9px;
  font: inherit;
  font-size: 12px;
  text-align: left;
  cursor: pointer;
}

.workspace-move-entry:hover:not(:disabled) {
  background: var(--el-color-primary-light-9);
  color: var(--el-color-primary);
}

.workspace-move-entry .el-icon {
  flex: none;
  color: var(--el-color-warning-dark-2);
  font-size: 17px;
}

.workspace-move-empty {
  display: flex;
  min-height: 108px;
  align-items: center;
  justify-content: center;
  color: var(--el-text-color-placeholder);
  font-size: 12px;
}

.workspace-move-empty.is-error {
  color: var(--el-color-danger);
}

.workspace-table {
  width: 100%;
  background: var(--el-bg-color);
}

.workspace-row {
  display: flex;
  align-items: center;
  gap: 4px;
  padding: 8px 14px;
  border-bottom: 1px solid var(--el-border-color-lighter);
  transition: background-color 0.18s;
}

.workspace-row:last-child {
  border-bottom: 0;
}

.workspace-row:hover {
  background: var(--el-fill-color-lighter);
}

.workspace-row.is-selected,
.workspace-row.is-selected:hover {
  background: var(--el-color-primary-light-9);
}

.workspace-selector {
  flex: none;
  margin-right: 0;
}

.workspace-selector :deep(.el-checkbox__label) {
  display: none;
}

.workspace-name {
  display: flex;
  min-width: 0;
  flex: 1;
  align-items: center;
  gap: 9px;
  border: 0;
  background: transparent;
  color: var(--el-text-color-primary);
  padding: 5px 2px;
  text-align: left;
  cursor: pointer;
}

.workspace-entry-icon {
  display: inline-flex;
  flex: none;
  align-items: center;
  justify-content: center;
  width: 32px;
  height: 32px;
  border-radius: 9px;
  background: var(--el-color-primary-light-9);
  color: var(--el-color-primary);
}

.workspace-entry-icon.is-folder {
  background: var(--el-color-warning-light-9);
  color: var(--el-color-warning-dark-2);
}

.workspace-entry-icon :deep(.el-icon) {
  font-size: 17px;
}

.workspace-entry-main {
  display: flex;
  flex: 1;
  min-width: 0;
  flex-direction: column;
  gap: 2px;
}

.workspace-entry-name,
.workspace-entry-meta {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.workspace-entry-name {
  color: var(--el-text-color-regular);
  font-size: 13px;
  font-weight: 500;
  line-height: 1.4;
}

.workspace-entry-meta {
  color: var(--el-text-color-placeholder);
  font-size: 11px;
  line-height: 1.4;
}

.workspace-actions {
  display: flex;
  flex: none;
  align-items: center;
  gap: 1px;
  opacity: 0.72;
  transition: opacity 0.18s;
}

.workspace-row:hover .workspace-actions,
.workspace-actions:focus-within {
  opacity: 1;
}

.workspace-action-button {
  width: 26px;
  height: 26px;
  margin: 0;
  padding: 0;
  color: var(--el-text-color-placeholder);
}

.workspace-action-button:hover {
  color: var(--el-color-primary);
  background: var(--el-fill-color);
}

.workspace-feedback {
  display: flex;
  min-height: 160px;
  align-items: center;
  justify-content: center;
  flex-direction: column;
  gap: 8px;
  padding: 24px 12px;
  color: var(--el-color-danger);
  font-size: 12px;
  line-height: 1.6;
  text-align: center;
}

.workspace-feedback-icon {
  color: var(--el-color-danger);
  font-size: 24px;
}

.workspace-empty-state {
  padding: 40px 14px;
}

.workspace-empty-state :deep(.el-empty__description p) {
  color: var(--el-text-color-placeholder);
  font-size: 12px;
}

.workspace-file-input {
  display: none;
}

.workspace-drop-mask {
  position: absolute;
  z-index: 20;
  inset: 6px;
  display: flex;
  align-items: center;
  justify-content: center;
  flex-direction: column;
  gap: 5px;
  border: 1.5px dashed var(--el-color-primary);
  border-radius: 10px;
  background: var(--el-color-primary-light-9);
  color: var(--el-color-primary);
  pointer-events: none;
  backdrop-filter: blur(2px);
}

.workspace-drop-mask strong {
  font-size: 14px;
  font-weight: 600;
}

.workspace-drop-mask span {
  color: var(--el-text-color-secondary);
  font-size: 12px;
}

.workspace-drop-icon {
  font-size: 26px;
}
</style>
