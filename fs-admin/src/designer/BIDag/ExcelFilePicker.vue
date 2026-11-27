<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import LayoutIcon from '@/components/Layout/LayoutIcon.vue'
import DiagramApi from '@/api/bi/DiagramApi'
import ApiUtil from '@/utils/ApiUtil'
import ElementUtil from '@/utils/ElementUtil'

const options = defineModel<any>({ required: true })

const files = ref<any[]>([])
const total = ref(0)
const loading = ref(false)
const uploading = ref(false)
const deleting = ref(false)
const currentKeyword = ref('')
const searchQuery = ref('')
const initialized = ref(false)
let searchTimer: ReturnType<typeof setTimeout> | undefined
let loadSequence = 0

const storedSelection = computed(() => {
  if (!options.value?.fileId) return null
  return files.value.find((file: any) => file.fileId === options.value.fileId)
    ?? {
      id: options.value.fileId,
      fileId: options.value.fileId,
      name: options.value.fileName || options.value.fileId,
      size: Number(options.value.fileSize ?? 0),
      uploadedTime: Number(options.value.fileUploadedTime ?? 0),
    }
})

const fileOptions = computed(() => {
  if (searchQuery.value) return files.value
  const selected = storedSelection.value
  if (!selected || files.value.some((file: any) => file.fileId === selected.fileId)) {
    return files.value
  }
  return [selected, ...files.value]
})

const formatSize = (size: number) => {
  if (!size) return '0 B'
  if (size < 1024) return `${size} B`
  if (size < 1024 * 1024) return `${(size / 1024).toFixed(1)} KB`
  return `${(size / 1024 / 1024).toFixed(1)} MB`
}

const formatTime = (time: number) => time
  ? new Date(time).toLocaleString('zh-CN', { hour12: false })
  : ''

const fileLabel = (file: any) => [
  file.name || file.fileId,
  formatTime(file.uploadedTime),
  formatSize(file.size),
].filter(Boolean).join(' · ')

const loadFiles = async (keyword = '') => {
  const sequence = ++loadSequence
  loading.value = true
  try {
    const result: any = await DiagramApi.excelList({ keyword, pageSize: 30 })
    if (sequence !== loadSequence || keyword !== searchQuery.value) return
    const payload = ApiUtil.data(result) ?? {}
    // 兼容旧接口把分页结果再次包装在 data 中的响应
    const data = Array.isArray(payload.rows) ? payload : (payload.data ?? {})
    files.value = data.rows ?? []
    total.value = Number(data.total ?? files.value.length)
    currentKeyword.value = keyword
    initialized.value = true
  } finally {
    if (sequence === loadSequence) loading.value = false
  }
}

const searchFiles = (keyword: string) => {
  if (searchTimer) clearTimeout(searchTimer)
  const value = keyword.trim()
  searchQuery.value = value
  // 展开下拉时 Element Plus 会用空关键字触发一次远程查询，已有列表时直接复用。
  if (!value && initialized.value && !currentKeyword.value) return
  searchTimer = setTimeout(() => loadFiles(value).catch(() => {}), 250)
}

const refreshFiles = () => {
  searchQuery.value = ''
  return loadFiles()
}

const clearSelection = () => {
  delete options.value.fileId
  delete options.value.fileName
  delete options.value.fileSize
  delete options.value.fileUploadedTime
}

const chooseFile = (fileId: any) => {
  if (!fileId) return clearSelection()
  const file = files.value.find((item: any) => item.fileId === fileId)
    ?? (storedSelection.value?.fileId === fileId ? storedSelection.value : null)
  if (!file) return
  options.value.fileId = file.fileId
  options.value.fileName = file.name
  options.value.fileSize = file.size
  options.value.fileUploadedTime = file.uploadedTime
  options.value.path = ''
}

const deleteSelected = () => {
  const file = storedSelection.value
  if (!file || deleting.value) return
  ElementUtil.confirm(
    `确认删除 Excel“${file.name}”吗？已引用该文件的节点将无法继续运行。`,
  ).then(() => {
    deleting.value = true
    return DiagramApi.deleteExcel(file.fileId, { success: true })
  }).then(() => {
    files.value = files.value.filter((item: any) => item.fileId !== file.fileId)
    total.value = Math.max(0, total.value - 1)
    clearSelection()
  }).catch(() => {}).finally(() => {
    deleting.value = false
  })
}

const validateFile = (file: File) => {
  if (!/\.(xls|xlsx)$/i.test(file.name)) {
    ElMessage.warning('请选择 .xls 或 .xlsx 文件')
    return false
  }
  return true
}

const handleUpload = async (request: any) => {
  if (uploading.value) return
  uploading.value = true
  try {
    const result: any = await DiagramApi.uploadExcel(request.file, { success: true })
    const file = ApiUtil.data(result)
    if (file?.fileId) {
      files.value = [file, ...files.value.filter((item: any) => item.fileId !== file.fileId)]
      total.value++
      chooseFile(file.fileId)
      request.onSuccess?.(result)
    }
  } catch (error: any) {
    request.onError?.(error)
  } finally {
    uploading.value = false
  }
}

onMounted(() => loadFiles().catch(() => {}))

onBeforeUnmount(() => {
  if (searchTimer) clearTimeout(searchTimer)
  loadSequence++
})
</script>

<template>
  <div class="excel-file">
    <section class="excel-file__section">
      <div class="excel-file__heading">
        <span>上传文件</span>
        <small>.xls / .xlsx</small>
      </div>
      <el-upload
        class="excel-drop"
        drag
        accept=".xls,.xlsx"
        :multiple="false"
        :show-file-list="false"
        :http-request="handleUpload"
        :before-upload="validateFile"
        :disabled="uploading"
      >
        <div class="excel-drop__content">
          <span class="excel-drop__icon-wrap">
            <LayoutIcon name="UploadFilled" class="excel-drop__icon" />
          </span>
          <span class="excel-drop__text">
            <strong>{{ uploading ? '正在上传 Excel…' : '拖拽或点击上传' }}</strong>
            <small>{{ uploading ? '请稍候' : '上传后可在其他节点复用' }}</small>
          </span>
        </div>
      </el-upload>
    </section>

    <section class="excel-file__section">
      <div class="excel-file__heading">
        <span>历史文件</span>
        <span class="excel-file__heading-actions">
          <small v-if="total">共 {{ total }} 个</small>
          <el-button
            class="excel-refresh"
            text
            :loading="loading"
            title="刷新文件列表"
            @click="refreshFiles().catch(() => {})"
          >
            <LayoutIcon name="Refresh" />
          </el-button>
        </span>
      </div>
      <el-select
        class="excel-history-select"
        :model-value="options.fileId || ''"
        placement="bottom-start"
        popper-class="excel-history-popper"
        filterable
        remote
        :remote-method="searchFiles"
        :remote-show-suffix="true"
        :fit-input-width="false"
        :popper-options="{
          strategy: 'fixed',
          modifiers: [
            { name: 'flip', options: { fallbackPlacements: ['top-start'] } },
            { name: 'preventOverflow', options: { padding: 8 } },
          ],
        }"
        clearable
        placeholder="选择历史上传的 Excel 文件"
        :loading="loading"
        :no-data-text="loading ? '正在加载历史文件…' : '暂无历史文件'"
        @change="chooseFile"
      >
        <el-option
          v-for="file in fileOptions"
          :key="file.fileId"
          :value="file.fileId"
          :label="fileLabel(file)"
        >
          <div class="excel-history-option">
            <span>{{ file.name || file.fileId }}</span>
            <small>{{ formatSize(file.size) }}<template v-if="file.uploadedTime"> · {{ formatTime(file.uploadedTime) }}</template></small>
          </div>
        </el-option>
      </el-select>
    </section>

    <div v-if="storedSelection" class="excel-selected">
      <div class="excel-selected__head">
        <strong>已选择文件</strong>
        <span class="excel-selected__actions">
          <el-tag size="small" type="success" effect="plain">可运行</el-tag>
          <el-button
            class="excel-delete"
            link
            type="danger"
            size="small"
            :loading="deleting"
            @click="deleteSelected"
          >删除</el-button>
        </span>
      </div>
      <span class="excel-selected__name">{{ storedSelection.name }}</span>
      <small>
        {{ formatSize(storedSelection.size) }}
        <template v-if="storedSelection.uploadedTime"> · {{ formatTime(storedSelection.uploadedTime) }}</template>
      </small>
    </div>
  </div>
</template>

<style lang="scss" scoped>
.excel-file {
  display: flex;
  flex-direction: column;
  gap: 14px;
  width: 100%;
  min-width: 0;
}

.excel-file__section {
  display: flex;
  flex-direction: column;
  gap: 6px;
  width: 100%;
  min-width: 0;
}

.excel-file__heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  min-height: 20px;
  gap: 8px;
  color: var(--el-text-color-regular);
  font-size: 11px;
  line-height: 1.4;
  > span:first-child {
    font-weight: 500;
  }
  small {
    color: var(--el-text-color-placeholder);
    font-size: 10px;
  }
}

.excel-file__heading-actions {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  min-width: 0;
}

.excel-refresh {
  width: 22px;
  height: 22px;
  padding: 0;
  margin-left: 0;
}

.excel-drop {
  display: block;
  width: 100%;
  :deep(.el-upload) {
    width: 100%;
  }
  :deep(.el-upload-dragger) {
    --el-upload-dragger-padding-horizontal: 12px;
    --el-upload-dragger-padding-vertical: 10px;
    border-radius: 7px;
    background: var(--el-fill-color-extra-light);
    transition: border-color 0.18s ease, background-color 0.18s ease;
    &:hover {
      background: var(--el-fill-color-lighter);
    }
  }
}

.excel-drop__content {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 10px;
  min-height: 34px;
  color: var(--el-text-color-regular);
  line-height: 1.45;
  text-align: left;
}

.excel-drop__icon-wrap {
  display: flex;
  flex: none;
  align-items: center;
  justify-content: center;
  width: 28px;
  height: 28px;
  border-radius: 7px;
  color: var(--el-color-primary);
  background: var(--el-color-primary-light-9);
}

.excel-drop__text {
  display: flex;
  flex-direction: column;
  gap: 1px;
  min-width: 0;
  strong,
  small {
    display: block;
  }
  strong {
    color: var(--el-text-color-primary);
    font-size: 12px;
    font-weight: 500;
  }
  small {
    color: var(--el-text-color-secondary);
    font-size: 11px;
  }
}

.excel-drop__icon {
  flex: none;
  font-size: 17px;
}

.excel-history-select {
  width: 100%;
}

.excel-history-option {
  display: flex;
  flex-direction: column;
  gap: 1px;
  min-width: 0;
  line-height: 1.4;
  span {
    color: var(--el-text-color-primary);
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
  small {
    color: var(--el-text-color-secondary);
    font-size: 10px;
  }
}

:global(body .el-select__popper.excel-history-popper.el-popper) {
  width: 280px !important;
  max-width: calc(100vw - 24px);
  padding: 0 !important;
  box-sizing: border-box;
  border: 0 !important;
  background: transparent !important;
  box-shadow: none !important;
}

:global(body .excel-history-popper .el-popper__arrow) {
  display: none !important;
}

:global(body .excel-history-popper .el-select-dropdown) {
  width: 100% !important;
  overflow: hidden;
  border: 1px solid var(--el-border-color-light);
  border-radius: 7px;
  background: var(--el-bg-color, #fff) !important;
  box-shadow: var(--el-box-shadow-light);
}

:global(body .excel-history-popper .el-select-dropdown__wrap),
:global(body .excel-history-popper .el-select-dropdown__list),
:global(body .excel-history-popper .el-scrollbar__view) {
  background: transparent !important;
}

:global(body .excel-history-popper .el-select-dropdown__item) {
  height: auto;
  min-height: 40px;
  padding: 6px 10px;
  line-height: normal;
}

.excel-selected {
  display: flex;
  flex-direction: column;
  gap: 3px;
  padding: 9px 10px;
  border: 1px solid var(--el-color-success-light-8);
  border-radius: 7px;
  background: var(--el-color-success-light-9);
  line-height: 1.45;
  small {
    color: var(--el-text-color-secondary);
    font-size: 11px;
  }
}

.excel-selected__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 1px;
  strong {
    color: var(--el-text-color-regular);
    font-size: 11px;
    font-weight: 500;
  }
}

.excel-selected__actions {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}

.excel-delete {
  height: 20px;
  padding: 0 2px;
  margin-left: 0;
}

.excel-selected__name {
  color: var(--el-text-color-primary);
  font-size: 12px;
  overflow-wrap: anywhere;
}
</style>
