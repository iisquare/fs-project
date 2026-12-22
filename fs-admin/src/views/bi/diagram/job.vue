<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import type { FormInstance, TableInstance } from 'element-plus'
import { ArrowDown, ArrowUp, Bottom, Delete, Download, Refresh, Search } from '@element-plus/icons-vue'
import { useRoute, useRouter } from 'vue-router'
import RouteUtil from '@/utils/RouteUtil'
import JobApi from '@/api/bi/JobApi'
import DiagramApi from '@/api/bi/DiagramApi'
import ApiUtil from '@/utils/ApiUtil'
import DateUtil from '@/utils/DateUtil'
import ElementUtil from '@/utils/ElementUtil'
import ButtonCopy from '@/components/Button/ButtonCopy.vue'
import JsonTreeView from '@/views/bi/components/JsonTreeView.vue'

const route = useRoute()
const router = useRouter()
const tableRef = ref<TableInstance>()
const filterRef = ref<FormInstance>()
const loading = ref(false)
const refreshPending = ref(false)
const syncPending = ref(false)
const controlLoading = ref(false)
const controlPending = ref(false)
const searchable = ref(true)
const controlSearchable = ref(true)
const autoRefresh = ref(true)
const activeTab = ref<'control' | 'history'>('history')
const lastLoadedAt = ref(0)
const lastSyncedAt = ref(0)
const syncError = ref('')
const actioning = ref<Record<number, string>>({})
const SYNC_INTERVAL = 5000
let refreshTimer: number | undefined

const columns = ref([
  { prop: 'id', label: 'ID', width: 76 },
  { prop: 'name', label: '作业名称', slot: 'name', minWidth: 190 },
  { prop: 'stateText', label: '运行状态', slot: 'stateText', width: 122 },
  { prop: 'healthText', label: '健康度', slot: 'healthText', width: 110 },
  { prop: 'messageText', label: '运行摘要', slot: 'messageText', minWidth: 240 },
  {
    prop: 'engineText',
    label: '执行配置',
    minWidth: 170,
    formatter: (row: any) => `${row.engineText || row.engine || '—'} · ${row.modelText || row.model || '—'}`,
  },
  { prop: 'triggerTypeText', label: '触发方式', width: 112 },
  { prop: 'attemptNo', label: 'Attempt', width: 86, formatter: (row: any) => row.attemptNo || '—' },
  { prop: 'durationMs', label: '运行耗时', slot: 'durationMs', width: 126 },
  { prop: 'retry', label: '自动恢复', width: 92, formatter: (row: any) => `${Number(row.retry) || 0} 次` },
  { prop: 'startTime', label: '开始时间', minWidth: 166, formatter: DateUtil.render },
  { prop: 'endTime', label: '结束时间', hide: true, formatter: DateUtil.render },
  { prop: 'clusterId', label: '集群标识', hide: true },
  { prop: 'deploymentId', label: '部署标识', hide: true },
  { prop: 'parentJobId', label: '恢复来源', hide: true },
  { prop: 'jobId', label: '远程标识', hide: true },
  { prop: 'alarm', label: '原始告警', hide: true },
])

const config: any = ref({
  ready: false,
  states: {},
  triggers: {},
  engines: {},
  models: {},
})
const summary = ref<any>({
  total: 0,
  submitting: 0,
  running: 0,
  active: 0,
  finished: 0,
  failed: 0,
  cancelled: 0,
})
const deploymentOverview = ref<any>({
  rows: [],
  page: 1,
  pageSize: 15,
  total: 0,
  summary: {
    total: 0,
    healthy: 0,
    attention: 0,
    failed: 0,
    lost: 0,
    stale: 0,
  },
})
const rows = ref<any[]>([])
const normalizeStates = (value: any): string[] => {
  const values = Array.isArray(value) ? value : (value ? [value] : [])
  return Array.from(new Set(values
    .map((item: any) => String(item || '').trim())
    .filter(Boolean)))
}
const initialFilters = RouteUtil.query2filter(route, {
  advanced: false,
  diagramId: undefined,
  state: [],
  engine: undefined,
  triggerType: undefined,
})
initialFilters.state = normalizeStates(initialFilters.state)
const filters = ref(initialFilters)
const pagination = ref(RouteUtil.pagination(filters.value))
const selection = ref<any[]>([])
const controlFilters = ref<any>({
  page: 1,
  pageSize: 15,
  name: '',
  engine: '',
})
const controlPagination = ref(RouteUtil.pagination(controlFilters.value))

const activeRows = computed(() => rows.value.filter(row => isActive(row.state)))
const controlActiveRows = computed(() => (deploymentOverview.value.rows || [])
  .filter((row: any) => isActive(row.activeState)))
const hasActiveRows = computed(() => activeRows.value.length > 0 || controlActiveRows.value.length > 0)
const refreshing = computed(() => loading.value || refreshPending.value || syncPending.value)
const controlRefreshing = computed(() =>
  controlLoading.value || controlPending.value || syncPending.value)

const controlSummaryCards = computed(() => {
  const deployments = deploymentOverview.value.summary || {}
  return [
    {
      key: 'deployments',
      label: '管控流任务',
      value: deployments.total || 0,
      hint: '当前处于管控列表',
      tone: 'neutral',
    },
    {
      key: 'healthy',
      label: '本页健康',
      value: deployments.healthy || 0,
      hint: '远程状态与同步均正常',
      tone: 'success',
    },
    {
      key: 'attention',
      label: '本页待关注',
      value: deployments.attention || 0,
      hint: '失败、丢失、暂停或待同步',
      tone: 'danger',
    },
  ]
})
const historySummaryCards = computed(() => [
  { key: 'total', label: '运行历史', value: summary.value.total || 0, hint: '可追溯的运行实例', tone: 'neutral', filter: undefined },
  { key: 'active', label: '活动作业', value: summary.value.active || 0, hint: '提交、运行、暂停或恢复中', tone: 'primary', filter: 'ACTIVE' },
  { key: 'finished', label: '已完成', value: summary.value.finished || 0, hint: '执行成功', tone: 'success', filter: 'FINISHED' },
  { key: 'failed', label: '已失败', value: summary.value.failed || 0, hint: '可查看诊断并按快照恢复', tone: 'danger', filter: 'FAILED' },
  { key: 'cancelled', label: '已取消', value: summary.value.cancelled || 0, hint: '人工取消的运行记录', tone: 'muted', filter: 'CANCELLED' },
])

const syncStatusText = computed(() => {
  if (syncPending.value) return '正在同步运行状态'
  if (syncError.value) return `同步异常：${syncError.value}`
  if (hasActiveRows.value) {
    return lastSyncedAt.value
      ? `实时同步中 · ${DateUtil.format(lastSyncedAt.value, 'HH:mm:ss')}`
      : '实时同步中 · 等待首次同步'
  }
  return lastLoadedAt.value
    ? `当前页无活动作业 · ${DateUtil.format(lastLoadedAt.value, 'HH:mm:ss')}`
    : '等待加载作业状态'
})

const syncStatusType = computed(() => {
  if (syncError.value) return 'danger'
  if (syncPending.value) return 'warning'
  if (hasActiveRows.value) return 'primary'
  return 'info'
})

const infoVisible = ref(false)
const detailLoading = ref(false)
const detailError = ref('')
const detailTab = ref('overview')
const detail = ref<any>({})
const detailAlarm = computed(() => parseStructured(detail.value.alarm))
const detailAlertTitle = computed(() => {
  switch (detail.value.alarmStage) {
    case 'STATUS_SYNC_FAILED': return '状态同步异常'
    case 'SUBMIT_TIMEOUT': return '提交超时'
    case 'JOB_FAILED': return '运行失败'
    case 'JOB_LOST': return '远程实例丢失'
    case 'JOB_EXITED': return '流任务异常退出'
    case 'JOB_RECOVER_EXHAUSTED': return '自动恢复已停止'
    default: break
  }
  switch (detail.value.state) {
    case 'SUBMITTING': return '正在提交'
    case 'RUNNING': return '作业运行中'
    case 'PAUSED': return '作业已暂停'
    case 'RECOVERING': return '作业恢复中'
    case 'FINISHED': return '作业已完成'
    case 'FAILED': return '作业运行失败'
    case 'CANCELLED': return '作业已取消'
    case 'LOST': return '远程实例已丢失'
    case 'UNKNOWN': return '状态待确认'
    default: return '作业状态'
  }
})
const detailAlertDescription = computed(() => {
  return detail.value.alarmText || '暂无状态说明'
})
const localWebUrl = computed(() => {
  const result = detail.value.result
  if (!result || typeof result !== 'object') return ''
  return String(result.webUrl || result.webUI || '').trim()
})
const detailHasOutputs = computed(() => hasValue(detail.value.outputs))
const detailHasResult = computed(() => hasValue(detail.value.result))
const detailCanLog = computed(() => ['spark', 'flink'].includes(detail.value.engine)
  && !!detail.value.jobId && Number(detail.value.clusterId) > 0)
const logType = ref('stdout')
const logLoading = ref(false)
const logError = ref('')
const logContent = ref('')
const logInfo = ref('')
const logUrl = ref('')
const logJobUrl = ref('')
const logSources = ref<any[]>([])
const logPanelRef = ref<HTMLElement>()
const logWrap = ref(true)
const logFollow = ref(true)
const logSearch = ref('')
const logSearchIndex = ref(0)
const logLoadedAt = ref(0)
const logOptions = computed(() => detail.value.engine === 'flink'
  ? [
      { value: 'all', label: '全部日志' },
      { value: 'jobmanager', label: 'JobManager' },
      { value: 'taskmanager', label: 'TaskManager' },
      { value: 'stdout', label: '控制台输出' },
    ]
  : [
      { value: 'stdout', label: 'stdout' },
      { value: 'stderr', label: 'stderr' },
    ])
const logTypeLabel = computed(() => logOptions.value.find(option => option.value === logType.value)?.label || '日志')
const logHeading = computed(() => {
  if (detail.value.engine !== 'flink') return 'Spark Driver 日志'
  return logType.value === 'stdout' ? 'Flink 控制台输出' : 'Flink 运行日志'
})
const logDescription = computed(() => detail.value.engine === 'flink'
  ? (logType.value === 'stdout'
      ? '读取 JobManager 与作业实际 TaskManager 的 stdout；控制台输出节点的数据会出现在这里，最多返回最后 100 KB。'
      : '按需汇总 JobManager 与作业所在 TaskManager 的日志，最多返回最后 100 KB，日志不会写入作业记录。')
  : '按需读取 Worker 当前保留的最后 100 KB 内容，日志不会写入作业记录。')
const logLinkText = computed(() => {
  if (detail.value.engine !== 'flink') return '打开 Worker 日志页'
  if (logType.value === 'stdout') return '打开控制台输出页'
  if (logType.value === 'taskmanager') return '打开 TaskManager 日志页'
  return '打开 Flink 日志页'
})
const logLines = computed(() => logContent.value ? logContent.value.split(/\r?\n/) : [])
const logLineCount = computed(() => logLines.value.length)
const logSizeText = computed(() => {
  if (!logContent.value) return '0 B'
  const bytes = new Blob([logContent.value]).size
  if (bytes < 1024) return `${bytes} B`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`
  return `${(bytes / 1024 / 1024).toFixed(1)} MB`
})
const logSearchMatches = computed(() => {
  const keyword = logSearch.value.trim().toLocaleLowerCase()
  if (!keyword || !logContent.value) return []
  const matches: Array<{ line: number, start: number, end: number }> = []
  logLines.value.forEach((line, lineIndex) => {
    const source = line.toLocaleLowerCase()
    let from = 0
    while (from <= source.length - keyword.length) {
      const start = source.indexOf(keyword, from)
      if (start < 0) break
      matches.push({ line: lineIndex, start, end: start + keyword.length })
      from = start + Math.max(1, keyword.length)
    }
  })
  return matches
})
const activeLogMatch = computed(() => logSearchMatches.value[logSearchIndex.value])
const logViewLines = computed(() => {
  const keyword = logSearch.value.trim().toLocaleLowerCase()
  if (!keyword) {
    return logLines.value.map((text, index) => ({
      number: index + 1,
      active: false,
      segments: [{ text, matched: false, active: false }],
    }))
  }
  let matchIndex = 0
  return logLines.value.map((line, lineIndex) => {
    const source = line.toLocaleLowerCase()
    const segments: Array<{ text: string, matched: boolean, active: boolean }> = []
    let cursor = 0
    let found = source.indexOf(keyword)
    while (found >= 0) {
      if (found > cursor) {
        segments.push({ text: line.slice(cursor, found), matched: false, active: false })
      }
      segments.push({
        text: line.slice(found, found + keyword.length),
        matched: true,
        active: matchIndex === logSearchIndex.value,
      })
      matchIndex += 1
      cursor = found + keyword.length
      found = source.indexOf(keyword, cursor)
    }
    if (cursor < line.length) {
      segments.push({ text: line.slice(cursor), matched: false, active: false })
    }
    if (!segments.length) segments.push({ text: '', matched: false, active: false })
    return {
      number: lineIndex + 1,
      active: activeLogMatch.value?.line === lineIndex,
      segments,
    }
  })
})

const isActive = (state: string) => ['SUBMITTING', 'RUNNING', 'PAUSED', 'RECOVERING'].includes(state)
const canCancel = (state: string) => isActive(state) || state === 'UNKNOWN'
const stateType = (state: string) => {
  switch (state) {
    case 'RUNNING': return 'primary'
    case 'PAUSED': return 'warning'
    case 'RECOVERING': return 'warning'
    case 'FINISHED': return 'success'
    case 'FAILED': return 'danger'
    case 'CANCELLED': return 'info'
    case 'LOST': return 'danger'
    case 'UNKNOWN': return 'warning'
    default: return 'warning'
  }
}
const healthType = (health: string) => {
  switch (health) {
    case 'HEALTHY': return 'success'
    case 'STARTING':
    case 'RECOVERING':
    case 'PAUSED': return 'warning'
    case 'FAILED':
    case 'LOST': return 'danger'
    case 'STOPPED':
    case 'FINISHED': return 'info'
    default: return 'warning'
  }
}
const stateText = (row: any) => {
  const text = row.stateText || config.value.states?.[row.state] || row.state || '未知'
  return row.alarmStage === 'STATUS_SYNC_FAILED' ? `${text} · 待同步` : text
}
const messageClass = (row: any) => ({
  'is-danger': ['FAILED', 'LOST'].includes(row.state) || row.alarmStage === 'STATUS_SYNC_FAILED',
  'is-warning': ['UNKNOWN', 'SUBMITTING', 'PAUSED', 'RECOVERING'].includes(row.state),
  'is-muted': row.state === 'CANCELLED',
})
const durationText = (value: any, running = false) => {
  const ms = Math.max(0, Number(value) || 0)
  if (!ms && running) return '刚刚开始'
  if (ms < 1000) return '< 1 秒'
  const seconds = Math.floor(ms / 1000)
  if (seconds < 60) return `${seconds} 秒`
  const minutes = Math.floor(seconds / 60)
  if (minutes < 60) return `${minutes} 分 ${seconds % 60} 秒`
  const hours = Math.floor(minutes / 60)
  if (hours < 24) return `${hours} 小时 ${minutes % 60} 分`
  return `${Math.floor(hours / 24)} 天 ${hours % 24} 小时`
}
const resourceText = (job: any) => {
  const amount = Math.max(0, Number(job?.content?.resourceAmount) || 0)
  if (!amount) return '引擎默认'
  return `${amount} ${job?.engine === 'flink' ? 'Slot' : 'Core'}`
}
const stageText = (stage: string) => {
  const labels: Record<string, string> = {
    STATUS_SYNC_FAILED: '远程状态同步',
    SUBMIT_TIMEOUT: '作业提交',
    SUBMIT_FAILED: '作业提交',
    JOB_FAILED: '作业运行',
    JOB_LOST: '作业实例丢失',
    JOB_EXITED: '流任务退出',
    JOB_RECOVER_EXHAUSTED: '自动恢复',
    debug: '节点调试',
  }
  return labels[stage] || stage || '运行诊断'
}
const parseStructured = (value: any) => {
  if (value && typeof value === 'object') return value
  if (typeof value !== 'string' || !value.trim()) return null
  try {
    const parsed = JSON.parse(value)
    return parsed && typeof parsed === 'object' ? parsed : null
  } catch {
    return null
  }
}
const jsonRecord = (value: any) => {
  if (value && typeof value === 'object' && !Array.isArray(value)) return value
  return { value: value === undefined ? null : value }
}
const rawText = (value: any) => {
  if (!hasValue(value)) return '暂无'
  if (typeof value === 'string') return value
  try {
    return JSON.stringify(value, null, 2)
  } catch {
    return String(value)
  }
}
const hasValue = (value: any) => {
  if (value === null || value === undefined || value === '') return false
  if (Array.isArray(value)) return value.length > 0
  if (typeof value === 'object') return Object.keys(value).length > 0
  return true
}
const clearSelection = () => {
  tableRef.value?.clearSelection()
  selection.value = []
}

const loadJobs = async (options: {
  quiet?: boolean
  filter2query?: boolean
  keepPage?: boolean
  keepSelection?: boolean
} = {}) => {
  if (refreshPending.value) return
  const { quiet = false, filter2query = false, keepPage = true, keepSelection = false } = options
  refreshPending.value = true
  if (!quiet) loading.value = true
  Object.assign(filters.value, RouteUtil.pagination2filter(pagination.value, keepPage))
  if (filter2query) RouteUtil.filter2query(route, router, filters.value)
  try {
    const result: any = await JobApi.list(filters.value, quiet ? { warning: false, error: false } : {})
    RouteUtil.result2pagination(pagination.value, result)
    const selectedIds = keepSelection
      ? new Set(selection.value.map((row: any) => String(row.id)))
      : new Set<string>()
    rows.value = Array.isArray(result.data?.rows) ? result.data.rows : []
    summary.value = Object.assign({}, summary.value, result.data?.summary || {})
    lastLoadedAt.value = Date.now()
    syncError.value = ''
    if (selectedIds.size) {
      await nextTick()
      rows.value.forEach((row: any) => {
        if (selectedIds.has(String(row.id))) tableRef.value?.toggleRowSelection(row, true)
      })
    } else {
      tableRef.value?.clearSelection()
    }
  } catch (error: any) {
    if (quiet) syncError.value = ApiUtil.message(error) || '作业列表刷新失败'
  } finally {
    refreshPending.value = false
    if (!quiet) loading.value = false
  }
}

const loadControl = async (options: { quiet?: boolean } = {}) => {
  if (controlPending.value) return
  const { quiet = false } = options
  controlPending.value = true
  if (!quiet) controlLoading.value = true
  Object.assign(controlFilters.value,
    RouteUtil.pagination2filter(controlPagination.value, true))
  try {
    const result: any = await JobApi.controlList(
      controlFilters.value,
      quiet ? { warning: false, error: false } : {},
    )
    RouteUtil.result2pagination(controlPagination.value, result)
    deploymentOverview.value = Object.assign({}, deploymentOverview.value, result.data || {})
  } catch (error: any) {
    if (quiet) syncError.value = ApiUtil.message(error) || '管控列表刷新失败'
  } finally {
    controlPending.value = false
    if (!quiet) controlLoading.value = false
  }
}

const handleControlRefresh = (keepPage: boolean) => {
  if (!keepPage) controlPagination.value.currentPage = 1
  void loadControl()
}

const resetControlSearch = () => {
  controlFilters.value.name = ''
  controlFilters.value.engine = ''
  controlPagination.value.currentPage = 1
  void loadControl()
}

const handleRefresh = (filter2query: boolean, keepPage: boolean) => {
  void loadJobs({ filter2query, keepPage })
}

const syncActive = async (manual = false) => {
  if (syncPending.value) return
  const ids = Array.from(new Set([
    ...activeRows.value.map(row => Number(row.id)),
    ...controlActiveRows.value
      .map((row: any) => Number(row.activeJobId)),
  ].filter(id => id > 0)))
  if (ids.length === 0) {
    if (manual) {
      await Promise.all([
        loadJobs({ quiet: true, keepSelection: true }),
        loadControl({ quiet: true }),
      ])
      ElMessage.info('当前没有提交中、运行中或暂停的作业')
    } else if (activeTab.value === 'control') {
      await loadControl({ quiet: true })
    }
    return
  }
  syncPending.value = true
  try {
    const result: any = await JobApi.sync({ ids }, { warning: false, error: false })
    syncError.value = ''
    lastSyncedAt.value = Number(result.data?.syncedAt) || Date.now()
    const failed = Number(result.data?.failed) || 0
    const truncated = Boolean(result.data?.truncated)
    if (manual && failed > 0) {
      ElMessage.warning(`${failed} 个作业状态同步失败，详情中保留了具体原因`)
    } else if (manual && truncated) {
      ElMessage.warning('活动作业超过单次同步上限，剩余作业将由后台对账')
    }
    await loadJobs({ quiet: true, keepPage: true, keepSelection: true })
    await loadControl({ quiet: true })
    if (infoVisible.value && detail.value.id && isActive(detail.value.state)) {
      await loadDetail(detail.value.id, true)
    }
  } catch (error: any) {
    syncError.value = ApiUtil.message(error) || '状态同步失败'
    if (manual) ElMessage.warning(syncError.value)
  } finally {
    syncPending.value = false
  }
}

const handleManualRefresh = async () => {
  const controlIds = controlActiveRows.value
    .map((row: any) => Number(row.activeJobId))
    .filter((id: number) => id > 0)
  if (activeRows.value.length > 0 || controlIds.length > 0) {
    await syncActive(true)
  } else if (activeTab.value === 'control') {
    await loadControl()
  } else {
    await loadJobs({ quiet: false, keepPage: true, keepSelection: true })
  }
}

const applySummaryFilter = (card: any) => {
  if (!Object.prototype.hasOwnProperty.call(card, 'filter')) return
  const stateMap: Record<string, string | undefined> = {
    total: undefined,
    active: 'ACTIVE',
    finished: 'FINISHED',
    failed: 'FAILED',
    cancelled: 'CANCELLED',
  }
  const state = card.filter ?? stateMap[card.key]
  filters.value.state = state ? [state] : []
  void loadJobs({ keepPage: false })
}
const resetSearch = () => {
  filterRef.value?.resetFields()
  filters.value.state = []
  filters.value.engine = undefined
  filters.value.diagramId = undefined
  filters.value.triggerType = undefined
  void loadJobs({ filter2query: true, keepPage: false })
}

const loadDetail = async (id: number, quiet = false) => {
  if (!quiet) {
    detailLoading.value = true
    detailError.value = ''
  }
  try {
    const result: any = await JobApi.info(id, { warning: false, error: false })
    if (Number(detail.value.id) === Number(id) || !detail.value.id) detail.value = ApiUtil.data(result) || {}
    if (detail.value.engine === 'flink'
      && !['all', 'jobmanager', 'taskmanager', 'stdout'].includes(logType.value)) {
      logType.value = 'all'
    }
    if (detail.value.engine === 'spark' && !['stdout', 'stderr'].includes(logType.value)) {
      logType.value = 'stdout'
    }
    detailError.value = ''
  } catch (error: any) {
    detailError.value = ApiUtil.message(error) || '读取作业详情失败'
    if (!quiet) ElMessage.error(detailError.value)
  } finally {
    if (!quiet) detailLoading.value = false
  }
}

const resetJobLog = () => {
  logType.value = 'stdout'
  logLoading.value = false
  logError.value = ''
  logContent.value = ''
  logInfo.value = ''
  logUrl.value = ''
  logJobUrl.value = ''
  logSources.value = []
  logWrap.value = true
  logFollow.value = true
  logSearch.value = ''
  logSearchIndex.value = 0
  logLoadedAt.value = 0
}

const loadJobLog = async (type: string = logType.value) => {
  if (!detailCanLog.value || logLoading.value) return
  const keepContent = type === logType.value && !!logContent.value
  logType.value = type
  logLoading.value = true
  logError.value = ''
  if (!keepContent) {
    logContent.value = ''
    logInfo.value = ''
    logUrl.value = ''
    logJobUrl.value = ''
    logSources.value = []
    logSearch.value = ''
    logSearchIndex.value = 0
    logFollow.value = true
    logLoadedAt.value = 0
  }
  try {
    const result: any = await JobApi.logs({
      id: detail.value.id,
      logType: type,
      byteLength: 102400,
    }, { warning: false, error: false })
    const data = ApiUtil.data(result) || {}
    logContent.value = String(data.content || '')
    if (detail.value.engine === 'flink') {
      logUrl.value = String(data.logPageUrl || '')
      logJobUrl.value = String(isActive(detail.value.state)
        ? data.runningJobUrl || ''
        : data.completedJobUrl || '')
      const warnings = Array.isArray(data.warnings) ? data.warnings.filter(Boolean) : []
      logInfo.value = [data.summary, ...warnings].filter(Boolean).join('；')
      logSources.value = Array.isArray(data.taskmanagers)
        ? data.taskmanagers.filter((item: any) => item?.id && item?.url)
        : []
    } else {
      logUrl.value = String(type === 'stderr' ? data.stderrUrl || '' : data.stdoutUrl || '')
      logInfo.value = data.summary ? String(data.summary) : ''
    }
    logLoadedAt.value = Date.now()
    if (!logContent.value) logError.value = detail.value.engine === 'flink'
      ? (logType.value === 'stdout' ? '当前没有可读取的 Flink 控制台输出' : '当前没有可读取的 Flink 运行日志')
      : `当前没有可读取的 ${type} 日志`
  } catch (error: any) {
    logError.value = ApiUtil.message(error)
      || (detail.value.engine === 'flink'
        ? (logType.value === 'stdout' ? '读取 Flink 控制台输出失败' : '读取 Flink 运行日志失败')
        : '读取 Spark Driver 日志失败')
  } finally {
    logLoading.value = false
    if (logContent.value) await scrollLogToBottom()
  }
}

const handleDetailTabChange = (name: string | number) => {
  if (name === 'logs' && !logContent.value && !logError.value) {
    void loadJobLog()
  }
}

const openExternalLink = (url: string) => {
  if (!url) return
  window.open(url, '_blank', 'noopener,noreferrer')
}

const scrollLogToBottom = async () => {
  await nextTick()
  const panel = logPanelRef.value
  if (panel && logFollow.value) panel.scrollTop = panel.scrollHeight
}

const handleLogScroll = () => {
  const panel = logPanelRef.value
  if (!panel) return
  logFollow.value = panel.scrollHeight - panel.scrollTop - panel.clientHeight <= 36
}

const scrollToLogMatch = async () => {
  await nextTick()
  const panel = logPanelRef.value
  const match = activeLogMatch.value
  if (!panel || !match) return
  const lineElement = panel.querySelector<HTMLElement>(`[data-log-line="${match.line + 1}"]`)
  if (!lineElement) return
  const panelRect = panel.getBoundingClientRect()
  const lineRect = lineElement.getBoundingClientRect()
  const top = panel.scrollTop + lineRect.top - panelRect.top - panel.clientHeight / 2
  panel.scrollTo({ top: Math.max(0, top), behavior: 'smooth' })
  logFollow.value = false
}

const navigateLogMatch = (step: number) => {
  const count = logSearchMatches.value.length
  if (!count) return
  logSearchIndex.value = (logSearchIndex.value + step + count) % count
  void scrollToLogMatch()
}

const handleLogFollowChange = (enabled: any) => {
  if (enabled) void scrollLogToBottom()
}

const downloadJobLog = () => {
  if (!logContent.value) return
  const name = String(detail.value.name || detail.value.jobId || `job-${detail.value.id || 'log'}`)
    .replace(/[\\/:*?"<>|]/g, '_')
  const link = document.createElement('a')
  const url = URL.createObjectURL(new Blob([logContent.value], { type: 'text/plain;charset=utf-8' }))
  link.href = url
  link.download = `${name}-${logType.value}.log`
  link.click()
  URL.revokeObjectURL(url)
}

const openJobLogLink = () => {
  openExternalLink(logUrl.value)
}

const handleLogTypeChange = (value: any) => {
  void loadJobLog(String(value || logType.value))
}

const openJobPageLink = () => {
  openExternalLink(logJobUrl.value)
}

watch(logSearch, () => {
  logSearchIndex.value = 0
  if (logSearchMatches.value.length) void scrollToLogMatch()
})

const handleShow = (scope: any) => {
  infoVisible.value = true
  detailTab.value = 'overview'
  resetJobLog()
  detail.value = { id: scope.row.id, state: scope.row.state }
  void loadDetail(scope.row.id)
}

const handleCancel = async (scope: any) => {
  const row = scope.row
  try {
    await ElementUtil.confirm(
      `确认取消作业「${row.name || row.id}」？任务会移出管控列表并停止自动恢复，同时向计算集群发送取消请求。`,
      '取消作业',
    )
    actioning.value[row.id] = 'cancel'
    await JobApi.cancel({ id: row.id }, { warning: true, error: true })
    ElMessage.success('取消请求已提交，任务已移出管控')
    await loadJobs({ quiet: true, keepPage: true })
    await loadControl({ quiet: true })
    if (infoVisible.value && detail.value.id === row.id) await loadDetail(row.id)
  } catch {
    // 用户取消确认或接口异常已由公共请求提示处理
  } finally {
    delete actioning.value[row.id]
  }
}

const handleRestart = async (scope: any) => {
  const row = scope.row
  try {
    await ElementUtil.confirm(
      `确认恢复作业「${row.name || row.id}」？将使用 #${row.id} 的历史编排和参数，存在持久化检查点时从其最近状态继续。`,
      '恢复作业',
    )
    actioning.value[row.id] = 'restart'
    const result: any = await JobApi.restore(
      { id: row.id, clusterId: row.clusterId },
      { warning: true, error: true },
    )
    const newJobId = ApiUtil.data(result)?.job
    ElMessage.success(newJobId ? `已按历史快照恢复，运行记录 #${newJobId}` : '作业已恢复')
    await loadJobs({ quiet: true, keepPage: true })
    await loadControl({ quiet: true })
  } catch {
    // 用户取消确认或接口异常已由公共请求提示处理
  } finally {
    delete actioning.value[row.id]
  }
}

const handleStopManaged = async (row: any) => {
  const jobId = Number(row.lastJobId || row.activeJobId)
  if (!jobId) return
  try {
    await ElementUtil.confirm(
      `确认将任务「${row.name || row.id}」移出流任务管控？活动作业会先发送取消请求，失败或丢失的作业将停止自动恢复。`,
      '移出管控',
    )
    actioning.value[jobId] = 'stop'
    await JobApi.stop({ id: jobId }, { warning: true, error: true })
    ElMessage.success('已移出流任务管控')
    await loadJobs({ quiet: true, keepPage: true })
    await loadControl({ quiet: true })
  } catch {
    // 用户取消确认或接口异常已由公共请求提示处理
  } finally {
    delete actioning.value[jobId]
  }
}

const handleDelete = () => {
  const ids = selection.value.map((row: any) => Number(row.id)).filter((id: number) => id > 0)
  if (!ids.length) return
  ElementUtil.confirm(
    `确认永久清理所选 ${ids.length} 条历史运行记录？运行中、当前管控运行及其最近运行不会被清理。`,
    '清理历史记录',
  ).then(async () => {
    loading.value = true
    try {
      const result: any = await JobApi.delete(ids, { warning: true, error: true })
      const data = ApiUtil.data(result) || {}
      const deleted = Number(data.deleted) || 0
      const skipped = Number(data.skipped) || 0
      if (skipped > 0) {
        const details = (Array.isArray(data.skippedItems) ? data.skippedItems : [])
          .slice(0, 8)
          .map((item: any) => `#${item.id}：${item.reason}`)
          .join('\n')
        await ElMessageBox.alert(
          `已清理 ${deleted} 条，跳过 ${skipped} 条。${details ? `\n\n${details}` : ''}`,
          deleted > 0 ? '部分记录未清理' : '没有可清理的记录',
          {
            type: deleted > 0 ? 'warning' : 'info',
            confirmButtonText: '知道了',
          },
        )
      } else {
        ElMessage.success(`已清理 ${deleted} 条历史运行记录`)
      }
      clearSelection()
      await loadJobs({ quiet: true, keepPage: true })
      await loadControl({ quiet: true })
    } catch {
      // 公共请求提示已展示受保护记录的原因
    } finally {
      loading.value = false
    }
  }).catch(() => {})
}

const openDiagram = (diagramId: any) => {
  if (!diagramId) return
  router.push({ path: '/bi/diagram/model', query: { id: diagramId } }).catch(() => {})
}

const stopAutoRefresh = () => {
  if (refreshTimer !== undefined) window.clearInterval(refreshTimer)
  refreshTimer = undefined
}

const startAutoRefresh = () => {
  stopAutoRefresh()
  if (!autoRefresh.value) return
  refreshTimer = window.setInterval(() => {
    if (!document.hidden) void syncActive(false)
  }, SYNC_INTERVAL)
}

const handleVisibilityChange = () => {
  if (!document.hidden && autoRefresh.value) void syncActive(false)
}

watch(autoRefresh, enabled => {
  if (enabled) startAutoRefresh()
  else stopAutoRefresh()
})

onMounted(async () => {
  await Promise.all([
    loadJobs({ keepPage: true }),
    loadControl(),
  ])
  try {
    const result: any = await JobApi.config()
    Object.assign(config.value, { ready: true }, ApiUtil.data(result))
  } catch {
    config.value.ready = true
  }
  startAutoRefresh()
  document.addEventListener('visibilitychange', handleVisibilityChange)
})

onBeforeUnmount(() => {
  stopAutoRefresh()
  document.removeEventListener('visibilitychange', handleVisibilityChange)
})
</script>

<template>
  <section class="job-overview">
    <div class="job-overview__intro">
      <div>
        <div class="job-overview__eyebrow">BI COMPUTE ORCHESTRATION</div>
        <h2>计算作业监控</h2>
        <p>以稳定部署为单位查看长期流任务健康度，并通过运行历史和持久化检查点完成可追溯恢复。</p>
      </div>
      <div class="sync-state" :class="`sync-state--${syncStatusType}`">
        <span class="sync-state__dot" :class="{ 'is-spinning': syncPending }" />
        <div>
          <strong>{{ syncStatusText }}</strong>
          <span>{{ autoRefresh ? '每 5 秒检查当前页与活动部署' : '自动同步已暂停' }}</span>
        </div>
      </div>
    </div>
    <div class="view-switch" role="tablist" aria-label="作业监控视图">
      <button
        type="button"
        role="tab"
        :aria-selected="activeTab === 'history'"
        :class="{ 'is-active': activeTab === 'history' }"
        @click="activeTab = 'history'"
      >运行历史</button>
      <button
        type="button"
        role="tab"
        :aria-selected="activeTab === 'control'"
        :class="{ 'is-active': activeTab === 'control' }"
        @click="activeTab = 'control'"
      >管控任务</button>
    </div>
    <div v-show="activeTab === 'history'" class="summary-grid">
      <button
        v-for="card in historySummaryCards"
        :key="card.key"
        type="button"
        class="summary-card"
        :class="`summary-card--${card.tone}`"
        @click="applySummaryFilter(card)"
      >
        <span class="summary-card__label">{{ card.label }}</span>
        <strong class="summary-card__value">{{ card.value }}</strong>
        <span class="summary-card__hint">{{ card.hint }}</span>
      </button>
    </div>
    <div v-show="activeTab === 'control'" class="summary-grid summary-grid--control">
      <div
        v-for="card in controlSummaryCards"
        :key="card.key"
        class="summary-card is-static"
        :class="`summary-card--${card.tone}`"
      >
        <span class="summary-card__label">{{ card.label }}</span>
        <strong class="summary-card__value">{{ card.value }}</strong>
        <span class="summary-card__hint">{{ card.hint }}</span>
      </div>
    </div>
  </section>

  <el-card
    :bordered="false"
    shadow="never"
    class="fs-table-search"
    v-show="activeTab === 'control' && controlSearchable"
  >
    <form-search :model="controlFilters">
      <form-search-item label="任务名称" prop="name">
        <el-input
          v-model="controlFilters.name"
          clearable
          placeholder="输入任务名称"
          @keyup.enter="handleControlRefresh(false)"
        />
      </form-search-item>
      <form-search-item label="计算引擎" prop="engine">
        <el-select v-model="controlFilters.engine" clearable placeholder="全部引擎">
          <el-option v-for="(value, key) in config.engines" :key="key" :value="key" :label="value" />
        </el-select>
      </form-search-item>
      <form-search-item actions>
        <el-button type="primary" @click="handleControlRefresh(false)" :loading="controlLoading">
          查询
        </el-button>
        <el-button @click="resetControlSearch">重置</el-button>
      </form-search-item>
    </form-search>
  </el-card>

  <el-card
    :bordered="false"
    shadow="never"
    class="fs-table-card control-table-card"
    v-show="activeTab === 'control'"
  >
    <div class="fs-table-toolbar flex-between">
      <span class="toolbar-hint">
        当前共 {{ deploymentOverview.summary.total || 0 }} 个管控任务，失败任务会保留并等待恢复
      </span>
      <el-space :size="14">
        <div class="auto-sync">
          <el-switch v-model="autoRefresh" size="small" />
          <span>自动同步</span>
        </div>
        <button-search @click="controlSearchable = !controlSearchable" />
        <button-refresh @click="handleControlRefresh(true)" :loading="controlRefreshing" />
      </el-space>
    </div>
    <el-table
      :data="deploymentOverview.rows"
      row-key="id"
      :border="true"
      table-layout="auto"
      v-loading="controlLoading"
    >
      <el-table-column label="任务" min-width="220">
        <template #default="{ row }">
          <div class="control-task">
            <button class="job-name control-task__name" type="button" @click="openDiagram(row.diagramId)">
              {{ row.name || `部署 #${row.id}` }}
            </button>
            <span class="control-task__meta">
              {{ row.clusterName || '本地执行' }} · {{ config.engines[row.engine] || row.engine || '未知引擎' }}
            </span>
          </div>
        </template>
      </el-table-column>
      <el-table-column label="运行状态" min-width="172">
        <template #default="{ row }">
          <div class="control-state">
            <el-tag :type="healthType(row.health)" effect="light" size="small" round>
              {{ row.healthText || row.health }}
            </el-tag>
            <span class="control-state__detail">
              {{ row.activeStateText || row.activeState || '暂无活动实例' }}
              <template v-if="row.retry"> · 已恢复 {{ row.retry }} 次</template>
            </span>
          </div>
        </template>
      </el-table-column>
      <el-table-column label="当前运行" min-width="168">
        <template #default="{ row }">
          <div class="control-run">
            <button
              v-if="row.activeJobId"
              class="text-link"
              type="button"
              @click="handleShow({ row: { id: row.activeJobId, state: row.activeState, name: row.name } })"
            >运行 #{{ row.activeJobId }}</button>
            <button
              v-else-if="row.lastJobId"
              class="text-link"
              type="button"
              @click="handleShow({ row: { id: row.lastJobId, name: row.name } })"
            >最近运行 #{{ row.lastJobId }}</button>
            <span v-else class="deployment-empty">尚无运行实例</span>
            <span class="control-run__meta">
              Attempt {{ row.attemptNo || '—' }}
              <template v-if="row.parentJobId"> · 来源 #{{ row.parentJobId }}</template>
            </span>
          </div>
        </template>
      </el-table-column>
      <el-table-column label="同步与恢复" min-width="220">
        <template #default="{ row }">
          <div class="control-sync">
            <span>
              对账
              {{ row.lastSyncTime ? DateUtil.format(row.lastSyncTime, 'MM-DD HH:mm:ss') : '等待首次同步' }}
            </span>
            <span
              :title="row.attemptCheckpointPath || row.checkpointPath"
              class="deployment-checkpoint"
            >
              {{ row.attemptCheckpointPath || row.checkpointPath || '未配置持久化恢复' }}
            </span>
          </div>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="210" fixed="right">
        <template #default="{ row }">
          <el-button
            v-if="row.activeJobId && canCancel(row.activeState)"
            link
            type="danger"
            @click="handleCancel({ row: {
              id: row.activeJobId,
              name: row.name,
              state: row.activeState,
            } })"
            v-permit="'bi:diagram:run'"
            :loading="actioning[row.activeJobId] === 'cancel'"
          >取消</el-button>
          <el-button
            v-if="row.lastJobId && ['FAILED', 'LOST', 'EXITED', 'STOPPED'].includes(row.health)"
            link
            type="primary"
            @click="handleRestart({ row: {
              id: row.lastJobId,
              name: row.name,
              clusterId: row.clusterId,
            } })"
            v-permit="'bi:diagram:run'"
            :loading="actioning[row.lastJobId] === 'restart'"
          >恢复</el-button>
          <el-button
            v-if="!canCancel(row.activeState)"
            link
            type="danger"
            @click="handleStopManaged(row)"
            :loading="actioning[row.lastJobId || row.activeJobId] === 'stop'"
            v-permit="'bi:diagram:run'"
          >移出管控</el-button>
          <el-button link @click="openDiagram(row.diagramId)" v-permit="'bi:diagram:'">编排</el-button>
        </template>
      </el-table-column>
    </el-table>
    <TablePagination
      v-model="controlPagination"
      :loading="controlLoading"
      @change="handleControlRefresh(true)"
    />
  </el-card>

  <el-card :bordered="false" shadow="never" class="fs-table-search" v-show="activeTab === 'history' && searchable">
    <form-search ref="filterRef" :model="filters">
      <form-search-item label="作业名称" prop="name">
        <el-input v-model="filters.name" clearable placeholder="输入作业名称" @keyup.enter="handleRefresh(true, false)" />
      </form-search-item>
      <form-search-item label="编排流程" prop="diagramId">
        <form-select v-model="filters.diagramId" :callback="DiagramApi.list" placeholder="检索选择流程" clearable />
      </form-search-item>
      <form-search-item label="计算引擎" prop="engine">
        <el-select v-model="filters.engine" clearable placeholder="全部引擎">
          <el-option v-for="(value, key) in config.engines" :key="key" :value="key" :label="value" />
        </el-select>
      </form-search-item>
      <form-search-item actions>
        <el-button type="primary" @click="handleRefresh(true, false)" :loading="loading">查询</el-button>
        <el-button @click="resetSearch">重置</el-button>
      </form-search-item>
      <form-search-item label="运行状态" prop="state">
        <el-select
          v-model="filters.state"
          multiple
          collapse-tags
          collapse-tags-tooltip
          clearable
          placeholder="全部状态"
        >
          <el-option label="活动作业（提交中/运行中/暂停/恢复中）" value="ACTIVE" />
          <el-option v-for="(value, key) in config.states" :key="key" :value="key" :label="value" />
        </el-select>
      </form-search-item>
      <form-search-item label="触发方式" prop="triggerType">
        <el-select v-model="filters.triggerType" clearable placeholder="全部方式">
          <el-option v-for="(value, key) in config.triggers" :key="key" :value="key" :label="value" />
        </el-select>
      </form-search-item>
    </form-search>
  </el-card>

  <el-card :bordered="false" shadow="never" class="fs-table-card" v-show="activeTab === 'history'">
    <div class="fs-table-toolbar flex-between">
      <el-space>
        <el-button
          type="danger"
          :icon="Delete"
          v-permit="['bi:job:delete', 'bi:job:']"
          :disabled="selection.length === 0"
          @click="handleDelete"
        >清理所选</el-button>
        <span v-if="selection.length" class="selection-count">已选 {{ selection.length }} 条</span>
        <el-button v-if="selection.length" link @click="clearSelection">取消选择</el-button>
        <span class="toolbar-hint">执行清理时会自动跳过运行中及管控任务的最近运行</span>
      </el-space>
      <el-space :size="14">
        <div class="auto-sync">
          <el-switch v-model="autoRefresh" size="small" />
          <span>自动同步</span>
        </div>
        <button-search @click="searchable = !searchable" />
        <button-refresh @click="handleManualRefresh" :loading="refreshing" />
        <TableColumnSetting v-model="columns" :table="tableRef" :loading="loading" />
      </el-space>
    </div>
    <el-table
      ref="tableRef"
      :data="rows"
      :row-key="(record: any) => record.id"
      :border="true"
      v-loading="loading"
      table-layout="auto"
      @selection-change="(s: any) => selection = s"
    >
      <el-table-column type="selection" width="46" />
      <TableColumn :columns="columns">
        <template #name="{ row }">
          <button class="job-name" type="button" @click="openDiagram(row.diagramId)">
            {{ row.name || '未命名作业' }}
          </button>
        </template>
        <template #stateText="{ row }">
          <div class="job-state" :class="`job-state--${row.state?.toLowerCase()}`">
            <span class="job-state__dot" />
            <el-tag :type="stateType(row.state)" effect="light" round>{{ stateText(row) }}</el-tag>
          </div>
        </template>
        <template #healthText="{ row }">
          <el-tag :type="healthType(row.health)" effect="light" size="small" round>
            {{ row.healthText || row.health || '未知' }}
          </el-tag>
        </template>
        <template #messageText="{ row }">
          <el-tooltip :content="row.messageText || '暂无运行信息'" placement="top" :show-after="350">
            <span class="job-message" :class="messageClass(row)">
              {{ row.messageText || '暂无运行信息' }}
            </span>
          </el-tooltip>
        </template>
        <template #durationMs="{ row }">
          <span class="duration-text">
            {{ durationText(row.durationMs, isActive(row.state)) }}
            <span v-if="isActive(row.state)" class="live-dot" title="自动同步中" />
          </span>
        </template>
      </TableColumn>
      <el-table-column label="操作" width="210" fixed="right">
        <template #default="{ row }">
          <el-button link @click="handleShow({ row })" v-permit="'bi:job:'">详情</el-button>
          <el-button
            link
            type="danger"
            @click="handleCancel({ row })"
            v-permit="'bi:job:'"
            v-if="canCancel(row.state)"
            :loading="actioning[row.id] === 'cancel'"
          >取消</el-button>
          <el-button
            link
            @click="handleRestart({ row })"
            v-permit="'bi:diagram:run'"
            v-if="['FAILED', 'CANCELLED', 'FINISHED', 'LOST'].includes(row.state)"
            :loading="actioning[row.id] === 'restart'"
          >恢复</el-button>
          <el-button link @click="openDiagram(row.diagramId)" v-permit="'bi:diagram:'">编排</el-button>
        </template>
      </el-table-column>
    </el-table>
    <TablePagination v-model="pagination" :loading="loading" @change="handleRefresh(true, true)" />
  </el-card>

  <el-drawer
    v-model="infoVisible"
    size="82%"
    resizable
    destroy-on-close
    :show-close="false"
    class="job-detail-drawer"
  >
    <template #header>
      <div class="detail-header">
        <div class="detail-header__identity">
          <div class="detail-header__title">
            <h2>{{ detail.name || `作业 #${detail.id || ''}` }}</h2>
            <el-tag :type="stateType(detail.state)" effect="light" round size="small">
              {{ stateText(detail) }}
            </el-tag>
          </div>
          <div class="detail-header__meta">
            <span class="detail-header__id">#{{ detail.id || '—' }}</span>
            <span v-if="detail.deploymentId">部署 #{{ detail.deploymentId }} · Attempt {{ detail.attemptNo || '—' }}</span>
            <span>{{ detail.engineText || detail.engine || '未知引擎' }}</span>
            <span>{{ detail.modelText || detail.model || '未知模式' }}</span>
            <span>{{ detail.triggerTypeText || detail.triggerType || '未知触发方式' }}</span>
            <span>耗时 {{ durationText(detail.durationMs, isActive(detail.state)) }}</span>
          </div>
        </div>
        <div class="detail-header__actions">
          <el-button
            :icon="Refresh"
            size="small"
            @click="loadDetail(detail.id)"
            :loading="detailLoading"
          >刷新</el-button>
          <el-button
            v-if="canCancel(detail.state)"
            type="danger"
            plain
            size="small"
            @click="handleCancel({ row: detail })"
            :loading="actioning[detail.id] === 'cancel'"
            v-permit="'bi:job:'"
          >取消作业</el-button>
          <el-button
            v-if="['FAILED', 'CANCELLED', 'FINISHED', 'LOST'].includes(detail.state)"
            size="small"
            @click="handleRestart({ row: detail })"
            :loading="actioning[detail.id] === 'restart'"
            v-permit="'bi:diagram:run'"
          >按快照恢复</el-button>
          <el-button size="small" @click="infoVisible = false">关闭</el-button>
        </div>
      </div>
    </template>

    <div v-loading="detailLoading" class="job-detail">
      <el-alert
        v-if="detailError"
        class="detail-alert detail-error-alert"
        type="error"
        title="详情加载失败"
        :description="detailError"
        :closable="false"
        show-icon
      />

      <el-tabs v-model="detailTab" class="detail-tabs" @tab-change="handleDetailTabChange">
        <el-tab-pane label="运行概览" name="overview">
          <div class="detail-pane-scroll">
            <div class="detail-inline-status">
              <span class="detail-inline-status__dot" />
              <strong>{{ detailAlertTitle }}</strong>
              <span>{{ detailAlertDescription }}</span>
            </div>
            <el-descriptions :column="2" label-width="112px" border>
              <el-descriptions-item label="计算引擎">{{ detail.engineText || detail.engine || '—' }}</el-descriptions-item>
              <el-descriptions-item label="处理模式">{{ detail.modelText || detail.model || '—' }}</el-descriptions-item>
              <el-descriptions-item label="健康度">
                <el-tag :type="healthType(detail.health)" effect="light" size="small">
                  {{ detail.healthText || detail.health || '未知' }}
                </el-tag>
              </el-descriptions-item>
              <el-descriptions-item label="部署实例">
                {{ detail.deploymentId ? `#${detail.deploymentId} · Attempt ${detail.attemptNo || '—'}` : '非部署运行' }}
              </el-descriptions-item>
              <el-descriptions-item label="触发方式">{{ detail.triggerTypeText || detail.triggerType || '—' }}</el-descriptions-item>
              <el-descriptions-item label="申请资源">{{ resourceText(detail) }}</el-descriptions-item>
              <el-descriptions-item label="开始时间">{{ detail.startTime ? DateUtil.format(detail.startTime) : '—' }}</el-descriptions-item>
              <el-descriptions-item label="结束时间">{{ detail.endTime ? DateUtil.format(detail.endTime) : (isActive(detail.state) ? '运行中' : '—') }}</el-descriptions-item>
              <el-descriptions-item label="运行耗时">{{ durationText(detail.durationMs, isActive(detail.state)) }}</el-descriptions-item>
              <el-descriptions-item label="最近同步">{{ detail.updatedTime ? DateUtil.format(detail.updatedTime) : '—' }}</el-descriptions-item>
              <el-descriptions-item label="状态同步">{{ detail.syncedTime ? DateUtil.format(detail.syncedTime) : '—' }}</el-descriptions-item>
              <el-descriptions-item label="远程标识" :span="2">
                <span class="mono-text">{{ detail.jobId || '尚未获取' }}</span>
              </el-descriptions-item>
              <el-descriptions-item v-if="localWebUrl" :label="detail.engine === 'spark' ? 'Spark UI' : 'Web UI'" :span="2">
                <button class="text-link" type="button" @click="openExternalLink(localWebUrl)">
                  {{ localWebUrl }}
                </button>
              </el-descriptions-item>
              <el-descriptions-item label="恢复来源">
                {{ detail.parentJobId ? `运行 #${detail.parentJobId}` : '独立提交' }}
              </el-descriptions-item>
              <el-descriptions-item label="检查点时间">
                {{ detail.checkpointTime ? DateUtil.format(detail.checkpointTime) : '—' }}
              </el-descriptions-item>
              <el-descriptions-item label="检查点 / 恢复点" :span="2">
                <span :title="detail.checkpointPath" class="mono-text checkpoint-path">
                  {{ detail.checkpointPath || '未配置' }}
                </span>
              </el-descriptions-item>
              <el-descriptions-item label="自动恢复">
                <template v-if="detail.model === 'stream' && detail.deploymentId">
                  {{ detail.managed
                    ? `管控中，失败自动拉起（已恢复 ${detail.retry || 0} 次）`
                    : '已移出管控，不再监控或自动恢复' }}
                </template>
                <template v-else>
                  {{ detail.autoRecover ? `已启用（已恢复 ${detail.retry || 0} 次）` : '未启用' }}
                </template>
              </el-descriptions-item>
              <el-descriptions-item label="远程状态">{{ detail.remoteState || '—' }}</el-descriptions-item>
              <el-descriptions-item label="集群标识">
                <button class="text-link" type="button" @click="openDiagram(detail.diagramId)">
                  {{ detail.clusterId ? `集群 #${detail.clusterId}` : '本地执行' }}
                </button>
              </el-descriptions-item>
              <el-descriptions-item label="编排流程">
                <button class="text-link" type="button" @click="openDiagram(detail.diagramId)">
                  流程 #{{ detail.diagramId || '—' }}
                </button>
              </el-descriptions-item>
            </el-descriptions>
          </div>
        </el-tab-pane>

        <el-tab-pane label="异常诊断" name="diagnostic">
          <div class="detail-pane-scroll">
            <section class="diagnostic-section">
              <div class="diagnostic-heading">
                <div>
                  <strong>{{ detailAlertTitle }}</strong>
                  <p>{{ detailAlertDescription }}</p>
                </div>
                <el-tag v-if="detail.alarmStage" effect="plain" type="warning">{{ stageText(detail.alarmStage) }}</el-tag>
              </div>
              <div class="diagnostic-meta">
                <span>告警时间：{{ detail.alarmTime ? DateUtil.format(detail.alarmTime) : '—' }}</span>
                <span>远程作业：{{ detail.jobId || '尚未获取' }}</span>
                <span>通知状态：{{ detail.notified ? '已发送' : '未发送' }}</span>
              </div>
              <div v-if="detailAlarm" class="json-panel">
                <JsonTreeView :data="jsonRecord(detailAlarm)" />
              </div>
              <div v-else-if="hasValue(detail.alarm)" class="raw-panel">
                <pre>{{ rawText(detail.alarm) }}</pre>
              </div>
              <el-empty v-else description="暂无结构化异常信息" :image-size="72" />
            </section>
          </div>
        </el-tab-pane>

        <el-tab-pane label="提交与状态" name="result">
          <div class="detail-fill-pane">
            <section class="diagnostic-section diagnostic-section--fill">
              <div class="diagnostic-heading diagnostic-heading--compact">
                <div>
                  <strong>远程提交与状态返回</strong>
                  <p>保留计算服务返回的完整结果，便于核对作业标识、状态字段和集群错误。</p>
                </div>
              </div>
              <div v-if="detailHasResult" class="json-panel json-panel--fill">
                <JsonTreeView :data="jsonRecord(detail.result)" />
              </div>
              <el-empty v-else class="detail-fill-empty" description="暂无提交结果" :image-size="72" />
            </section>
          </div>
        </el-tab-pane>

        <el-tab-pane v-if="detailCanLog" label="运行日志" name="logs">
          <section class="job-log-viewer">
            <div class="job-log-heading">
              <div class="job-log-heading__copy">
                <strong :title="logDescription">{{ logHeading }}</strong>
                <span v-if="logInfo" :title="logInfo">{{ logInfo }}</span>
              </div>
              <div class="job-log-heading__actions">
                <el-link
                  v-for="source in logSources"
                  :key="source.id"
                  type="primary"
                  :title="`打开 TaskManager ${source.id}`"
                  @click="openExternalLink(source.url)"
                >{{ source.id }}</el-link>
                <el-button
                  v-if="logJobUrl"
                  size="small"
                  type="primary"
                  plain
                  @click="openJobPageLink"
                >Flink 作业页</el-button>
                <el-button v-if="logUrl" size="small" @click="openJobLogLink">{{ logLinkText }}</el-button>
              </div>
            </div>

            <div class="job-log-toolbar">
              <div class="job-log-toolbar__primary">
                <el-segmented
                  v-model="logType"
                  :options="logOptions"
                  :disabled="logLoading"
                  size="small"
                  @change="handleLogTypeChange"
                />
                <el-button
                  :icon="Refresh"
                  size="small"
                  :loading="logLoading"
                  @click="loadJobLog(logType)"
                >刷新</el-button>
              </div>
              <div class="job-log-toolbar__tools">
                <el-input
                  v-model="logSearch"
                  class="job-log-search"
                  clearable
                  size="small"
                  placeholder="在当前日志中查找"
                  @keyup.enter="navigateLogMatch(1)"
                >
                  <template #prefix>
                    <el-icon><Search /></el-icon>
                  </template>
                </el-input>
                <span
                  v-if="logSearch.trim()"
                  class="job-log-search-count"
                  :class="{ 'is-empty': !logSearchMatches.length }"
                >
                  {{ logSearchMatches.length ? `${logSearchIndex + 1} / ${logSearchMatches.length}` : '无匹配' }}
                </span>
                <el-button-group>
                  <el-button
                    :icon="ArrowUp"
                    size="small"
                    title="上一个匹配"
                    :disabled="!logSearchMatches.length"
                    @click="navigateLogMatch(-1)"
                  />
                  <el-button
                    :icon="ArrowDown"
                    size="small"
                    title="下一个匹配"
                    :disabled="!logSearchMatches.length"
                    @click="navigateLogMatch(1)"
                  />
                </el-button-group>
                <ButtonCopy
                  :content="logContent"
                  text="复制"
                  title="复制当前日志"
                  size="small"
                  :link="false"
                />
                <el-button :icon="Download" size="small" :disabled="!logContent" @click="downloadJobLog">
                  导出
                </el-button>
              </div>
            </div>

            <el-alert
              v-if="logError"
              class="job-log-alert"
              type="warning"
              :title="logError"
              :closable="false"
              show-icon
            />

            <div v-if="logContent" class="job-log-console">
              <div class="job-log-console__bar">
                <div class="job-log-console__source">
                  <span class="job-log-console__dot" />
                  <strong>{{ logTypeLabel }}</strong>
                  <span>{{ logLineCount }} 行</span>
                  <span>{{ logSizeText }}</span>
                  <span v-if="logLoadedAt">读取于 {{ DateUtil.format(logLoadedAt, 'HH:mm:ss') }}</span>
                </div>
                <div class="job-log-console__options">
                  <label class="job-log-option">
                    <span>自动换行</span>
                    <el-switch v-model="logWrap" size="small" />
                  </label>
                  <label class="job-log-option">
                    <span>跟随最新</span>
                    <el-switch
                      v-model="logFollow"
                      size="small"
                      @change="handleLogFollowChange"
                    />
                  </label>
                  <el-button
                    :icon="Bottom"
                    size="small"
                    text
                    title="跳到日志末尾"
                    @click="handleLogFollowChange(true)"
                  >跳到末尾</el-button>
                </div>
              </div>
              <div
                ref="logPanelRef"
                v-loading="logLoading"
                class="job-log-panel"
                :class="{ 'job-log-panel--nowrap': !logWrap }"
                @scroll.passive="handleLogScroll"
              >
                <div
                  v-for="line in logViewLines"
                  :key="line.number"
                  class="job-log-line"
                  :class="{ 'is-active': line.active }"
                  :data-log-line="line.number"
                >
                  <span class="job-log-line__number">{{ line.number }}</span>
                  <span class="job-log-line__content">
                    <template v-for="(segment, segmentIndex) in line.segments" :key="segmentIndex">
                      <mark
                        v-if="segment.matched"
                        :class="{ 'is-active': segment.active }"
                      >{{ segment.text }}</mark>
                      <span v-else>{{ segment.text }}</span>
                    </template>
                  </span>
                </div>
              </div>
            </div>
            <div v-else-if="logLoading" v-loading="true" class="job-log-placeholder" />
            <el-empty
              v-else
              class="job-log-empty"
              :description="logError ? '日志读取失败，可稍后重试' : '尚未读取日志'"
              :image-size="72"
            />
          </section>
        </el-tab-pane>

        <el-tab-pane v-if="detailHasOutputs" label="调试输出" name="outputs">
          <div class="detail-pane-scroll">
            <section class="diagnostic-section">
              <div class="diagnostic-heading">
                <div>
                  <strong>节点调试输出</strong>
                  <p>展示本次调试各节点的输出，调试结果不参与远程集群状态轮询。</p>
                </div>
              </div>
              <div class="json-panel">
                <JsonTreeView :data="jsonRecord(detail.outputs)" />
              </div>
            </section>
          </div>
        </el-tab-pane>
      </el-tabs>
    </div>
  </el-drawer>
</template>

<style lang="scss" scoped>
.job-overview {
  margin-bottom: 16px;
  padding: 22px 24px 24px;
  border: 1px solid #e7ebf2;
  border-radius: 14px;
  background:
    radial-gradient(circle at 92% 8%, rgba(64, 158, 255, 0.12), transparent 32%),
    linear-gradient(135deg, #ffffff 0%, #f8fbff 100%);
}
.job-overview__intro {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 24px;
}
.job-overview__eyebrow {
  margin-bottom: 8px;
  color: #7a8ba8;
  font-size: 11px;
  font-weight: 700;
  letter-spacing: 0.16em;
}
.job-overview h2 {
  margin: 0;
  color: #172033;
  font-size: 24px;
  line-height: 1.3;
}
.job-overview p {
  margin: 8px 0 0;
  color: #69758c;
  font-size: 13px;
  line-height: 1.75;
}
.sync-state {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  min-width: 280px;
  padding: 11px 14px;
  border: 1px solid #dfe7f2;
  border-radius: 10px;
  background: rgba(255, 255, 255, 0.86);
}
.sync-state__dot {
  flex: none;
  width: 8px;
  height: 8px;
  margin-top: 5px;
  border-radius: 50%;
  background: #909399;
  box-shadow: 0 0 0 4px rgba(144, 147, 153, 0.12);
}
.sync-state__dot.is-spinning {
  animation: sync-pulse 1.2s ease-in-out infinite;
}
.sync-state strong,
.sync-state span {
  display: block;
}
.sync-state strong {
  color: #303b50;
  font-size: 13px;
  font-weight: 600;
}
.sync-state span {
  margin-top: 3px;
  color: #8a94a6;
  font-size: 11px;
}
.sync-state--primary .sync-state__dot { background: #409eff; box-shadow: 0 0 0 4px rgba(64, 158, 255, 0.13); }
.sync-state--warning .sync-state__dot { background: #e6a23c; box-shadow: 0 0 0 4px rgba(230, 162, 60, 0.14); }
.sync-state--danger .sync-state__dot { background: #f56c6c; box-shadow: 0 0 0 4px rgba(245, 108, 108, 0.14); }
.summary-grid {
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 12px;
  margin-top: 20px;
}
.view-switch {
  display: inline-flex;
  gap: 3px;
  margin-top: 18px;
  padding: 3px;
  border: 1px solid #dfe7f2;
  border-radius: 9px;
  background: #eef3fa;
}
.view-switch button {
  min-width: 92px;
  padding: 7px 15px;
  border: 0;
  border-radius: 7px;
  background: transparent;
  color: #68758b;
  font: inherit;
  font-size: 13px;
  cursor: pointer;
  transition: color 0.18s ease, background 0.18s ease, box-shadow 0.18s ease;
}
.view-switch button:hover {
  color: #337ecc;
}
.view-switch button.is-active {
  background: #fff;
  color: #2563a8;
  font-weight: 600;
  box-shadow: 0 1px 5px rgba(42, 76, 120, 0.14);
}
.summary-grid--control {
  grid-template-columns: repeat(3, minmax(0, 1fr));
}
.control-task {
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.control-task__name {
  font-weight: 600;
}
.control-task__meta,
.control-run__meta,
.control-state__detail {
  color: #8a94a6;
  font-size: 11px;
  line-height: 1.5;
}
.control-state,
.control-run,
.control-sync {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 4px;
}
.control-sync {
  color: #667085;
  font-size: 11px;
}
.summary-card {
  position: relative;
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  min-width: 0;
  padding: 16px 17px;
  overflow: hidden;
  border: 1px solid #e4e9f1;
  border-radius: 11px;
  background: #fff;
  color: inherit;
  text-align: left;
  cursor: pointer;
  transition: transform 0.18s ease, border-color 0.18s ease, box-shadow 0.18s ease;
}
.summary-card::after {
  position: absolute;
  top: 0;
  right: 0;
  width: 56px;
  height: 56px;
  border-radius: 0 0 0 56px;
  background: rgba(144, 147, 153, 0.07);
  content: '';
}
.summary-card:hover {
  transform: translateY(-2px);
  border-color: #b9d6fa;
  box-shadow: 0 8px 22px rgba(42, 76, 120, 0.09);
}
.summary-card.is-static {
  cursor: default;
}
.summary-card.is-static:hover {
  transform: none;
  border-color: #e4e9f1;
  box-shadow: none;
}
.summary-card__label { color: #7a8497; font-size: 12px; }
.summary-card__value { margin: 6px 0 4px; color: #20293a; font-size: 28px; line-height: 1; }
.summary-card__hint { color: #99a2b1; font-size: 11px; }
.summary-card--primary::after { background: rgba(64, 158, 255, 0.1); }
.summary-card--primary .summary-card__value { color: #337ecc; }
.summary-card--success::after { background: rgba(103, 194, 58, 0.1); }
.summary-card--success .summary-card__value { color: #529b2e; }
.summary-card--danger::after { background: rgba(245, 108, 108, 0.1); }
.summary-card--danger .summary-card__value { color: #d94b4b; }
.summary-card--muted::after { background: rgba(144, 147, 153, 0.08); }
.control-table-card :deep(.el-pagination) {
  justify-content: flex-end;
  padding: 12px;
}
.control-table-card :deep(.el-table .cell) {
  padding-top: 9px;
  padding-bottom: 9px;
}
.control-table-card :deep(.el-table__row:hover) {
  background: #f8fbff;
}
.deployment-checkpoint {
  display: block;
  overflow: hidden;
  color: #667085;
  font-family: ui-monospace, SFMono-Regular, Consolas, monospace;
  font-size: 11px;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.deployment-empty { color: #98a2b3; font-size: 12px; }
.checkpoint-path {
  display: inline-block;
  max-width: 100%;
  color: #4d5b70;
  word-break: break-all;
}
.toolbar-hint { color: #9aa3b2; font-size: 12px; }
.selection-count {
  color: #337ecc;
  font-size: 12px;
  font-weight: 600;
}
.auto-sync {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  color: #69758c;
  font-size: 12px;
}
.job-name,
.text-link {
  padding: 0;
  border: 0;
  background: transparent;
  color: #2563a8;
  font: inherit;
  text-align: left;
  cursor: pointer;
}
.job-name:hover,
.text-link:hover { color: #409eff; text-decoration: underline; }
.job-state { display: flex; align-items: center; gap: 7px; }
.job-state__dot {
  flex: none;
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: #e6a23c;
}
.job-state--running .job-state__dot { background: #409eff; box-shadow: 0 0 0 3px rgba(64, 158, 255, 0.12); }
.job-state--submitting .job-state__dot { animation: sync-pulse 1.2s ease-in-out infinite; }
.job-state--paused .job-state__dot { background: #e6a23c; box-shadow: 0 0 0 3px rgba(230, 162, 60, 0.12); }
.job-state--recovering .job-state__dot { animation: sync-pulse 1.2s ease-in-out infinite; background: #e6a23c; }
.job-state--finished .job-state__dot { background: #67c23a; }
.job-state--failed .job-state__dot { background: #f56c6c; box-shadow: 0 0 0 3px rgba(245, 108, 108, 0.12); }
.job-state--lost .job-state__dot { background: #f56c6c; box-shadow: 0 0 0 3px rgba(245, 108, 108, 0.12); }
.job-state--cancelled .job-state__dot { background: #909399; }
.job-message {
  display: block;
  max-width: 360px;
  overflow: hidden;
  color: #5f6b7e;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.job-message.is-danger { color: #d84b4b; }
.job-message.is-warning { color: #b77a20; }
.job-message.is-muted { color: #8d96a5; }
.duration-text { display: inline-flex; align-items: center; gap: 7px; color: #596579; }
.live-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #409eff;
  animation: sync-pulse 1.2s ease-in-out infinite;
}
.detail-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  width: 100%;
  min-width: 0;
  gap: 16px;
}
.detail-header__identity { min-width: 0; }
.detail-header__title {
  display: flex;
  align-items: center;
  min-width: 0;
  gap: 8px;
}
.detail-header h2 {
  min-width: 0;
  margin: 0;
  overflow: hidden;
  color: #1d2638;
  font-size: 18px;
  line-height: 1.3;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.detail-header__meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 3px 14px;
  margin-top: 4px;
  color: #7d8798;
  font-size: 11px;
}
.detail-header__meta span + span {
  position: relative;
}
.detail-header__meta span + span::before {
  position: absolute;
  top: 50%;
  left: -8px;
  width: 2px;
  height: 2px;
  border-radius: 50%;
  background: #c0c7d2;
  content: '';
}
.detail-header__actions {
  display: flex;
  flex: none;
  flex-wrap: wrap;
  align-items: center;
  justify-content: flex-end;
  gap: 6px;
}
.detail-header__actions :deep(.el-button) {
  min-width: 58px;
  margin-left: 0;
}
.detail-header__actions :deep(.el-button + .el-button) { margin-left: 0; }
.detail-header__id { color: #a1a9b7; font-family: ui-monospace, SFMono-Regular, Consolas, monospace; font-size: 12px; }
:global(.job-detail-drawer .el-drawer__header) {
  flex: none;
  margin-bottom: 0;
  padding: 10px 20px 8px;
  border-bottom: 1px solid #edf0f5;
}
:global(.job-detail-drawer .el-drawer__body) {
  display: flex;
  flex: 1;
  flex-direction: column;
  min-height: 0;
  padding: 0;
  overflow: hidden;
}
.job-detail {
  position: relative;
  display: flex;
  flex: 1;
  flex-direction: column;
  min-height: 0;
  padding: 0 20px;
  box-sizing: border-box;
}
.detail-error-alert { flex: none; margin-bottom: 12px; }
.detail-alert :deep(.el-alert__description) {
  max-height: 120px;
  overflow: auto;
  white-space: pre-wrap;
  word-break: break-word;
}
.detail-tabs {
  display: flex;
  flex: 1;
  flex-direction: column;
  min-height: 0;
  margin-top: 0;
}
.detail-tabs :deep(.el-tabs__header) {
  flex: none;
  height: 42px;
  margin-bottom: 0;
}
.detail-tabs :deep(.el-tabs__content) {
  flex: 1;
  min-height: 0;
  overflow: hidden;
}
.detail-tabs :deep(.el-tab-pane) {
  height: 100%;
  min-height: 0;
}
.detail-pane-scroll {
  height: 100%;
  padding: 12px 2px 20px 0;
  overflow: auto;
  box-sizing: border-box;
}
.detail-fill-pane {
  display: flex;
  height: 100%;
  min-height: 0;
  padding: 12px 2px 12px 0;
  box-sizing: border-box;
}
.detail-inline-status {
  display: flex;
  align-items: center;
  gap: 8px;
  min-height: 34px;
  margin-bottom: 10px;
  padding: 6px 11px;
  border: 1px solid #e4e9f1;
  border-radius: 8px;
  background: #f7f9fc;
  color: #6f7b8f;
  font-size: 12px;
  line-height: 1.45;
}
.detail-inline-status__dot {
  flex: none;
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: #409eff;
  box-shadow: 0 0 0 3px rgba(64, 158, 255, 0.12);
}
.detail-inline-status strong {
  flex: none;
  color: #334055;
  font-weight: 600;
}
.detail-inline-status span:last-child {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.diagnostic-section {
  padding: 16px;
  border: 1px solid #e7ebf2;
  border-radius: 10px;
  background: #fff;
}
.diagnostic-section--fill {
  display: flex;
  flex: 1;
  flex-direction: column;
  min-height: 0;
}
.diagnostic-heading {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 14px;
}
.diagnostic-heading--compact {
  flex: none;
  margin-bottom: 9px;
}
.diagnostic-heading strong { color: #273247; font-size: 15px; }
.diagnostic-heading p { margin: 5px 0 0; color: #7b8698; font-size: 12px; line-height: 1.65; }
.diagnostic-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 24px;
  margin-bottom: 14px;
  padding: 10px 12px;
  border-radius: 8px;
  background: #f7f9fc;
  color: #7a8496;
  font-size: 12px;
}
.json-panel {
  max-height: 460px;
  overflow: auto;
  padding: 12px;
  border: 1px solid #e7ebf2;
  border-radius: 8px;
  background: #fbfcfe;
}
.json-panel--fill {
  display: flex;
  flex: 1;
  flex-direction: column;
  min-height: 0;
  max-height: none;
  padding: 0;
  overflow: hidden;
  background: #fbfcfe;
}
.json-panel--fill :deep(.json-tree-view) {
  width: 100%;
  height: 100%;
  background: #fbfcfe;
}
.detail-fill-empty {
  flex: 1;
  margin: 0;
}
.raw-panel {
  max-height: 360px;
  overflow: auto;
  padding: 12px;
  border-radius: 8px;
  background: #f7f9fc;
}
.raw-panel pre { margin: 0; color: #445066; font-size: 12px; white-space: pre-wrap; word-break: break-word; }
.job-log-viewer {
  display: flex;
  flex-direction: column;
  height: 100%;
  min-height: 0;
  padding: 8px 2px 12px 0;
  box-sizing: border-box;
}
.job-log-heading {
  display: flex;
  flex: none;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
  margin-bottom: 8px;
}
.job-log-heading__copy {
  display: flex;
  align-items: center;
  min-width: 0;
  gap: 10px;
}
.job-log-heading__copy strong {
  flex: none;
  color: #273247;
  font-size: 14px;
  cursor: help;
}
.job-log-heading__copy span {
  min-width: 0;
  overflow: hidden;
  color: #8a94a6;
  font-size: 11px;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.job-log-heading__actions {
  display: flex;
  flex: none;
  flex-wrap: wrap;
  align-items: center;
  justify-content: flex-end;
  gap: 8px;
}
.job-log-heading__actions :deep(.el-link) {
  max-width: 180px;
  font-size: 11px;
}
.job-log-heading__actions :deep(.el-link__inner) {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.job-log-toolbar {
  display: flex;
  flex: none;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 10px 16px;
  margin-bottom: 8px;
}
.job-log-toolbar__primary,
.job-log-toolbar__tools {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}
.job-log-toolbar__primary :deep(.el-segmented) { --el-segmented-item-selected-bg-color: #337ecc; }
.job-log-search { width: 218px; }
.job-log-search-count {
  min-width: 48px;
  color: #667085;
  font-size: 11px;
  font-variant-numeric: tabular-nums;
}
.job-log-search-count.is-empty { color: #c45656; }
.job-log-alert {
  flex: none;
  margin-bottom: 8px;
}
.job-log-console {
  display: flex;
  flex: 1;
  flex-direction: column;
  min-height: 0;
  overflow: hidden;
  border: 1px solid #27364d;
  border-radius: 9px;
  background: #111a2b;
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.04);
}
.job-log-console__bar {
  display: flex;
  flex: none;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  min-height: 34px;
  padding: 4px 10px 4px 14px;
  border-bottom: 1px solid #2c3a50;
  background: #1a263a;
  color: #8f9db2;
  font-size: 11px;
}
.job-log-console__source,
.job-log-console__options,
.job-log-option {
  display: flex;
  align-items: center;
}
.job-log-console__source {
  min-width: 0;
  gap: 7px 10px;
  overflow: hidden;
  white-space: nowrap;
}
.job-log-console__source strong {
  color: #dce7f7;
  font-size: 12px;
  font-weight: 600;
}
.job-log-console__dot {
  flex: none;
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: #67c23a;
  box-shadow: 0 0 0 3px rgba(103, 194, 58, 0.14);
}
.job-log-console__options { flex: none; gap: 11px; }
.job-log-option { gap: 6px; white-space: nowrap; }
.job-log-console__options :deep(.el-button) { color: #a8b5c8; }
.job-log-console__options :deep(.el-button:hover) { color: #fff; }
.job-log-console__options :deep(.el-switch) { --el-switch-off-color: #45556d; }
.job-log-console__options :deep(.el-switch__label) { color: #a8b5c8; }
.job-log-panel {
  position: relative;
  flex: 1;
  min-height: 120px;
  overflow: auto;
  padding: 8px 0;
  color: #d5dfed;
  font-family: ui-monospace, SFMono-Regular, Consolas, monospace;
  font-size: 12px;
  line-height: 1.65;
  scrollbar-color: #42526a transparent;
}
.job-log-panel :deep(.el-loading-mask) { background-color: rgba(17, 26, 43, 0.72); }
.job-log-panel :deep(.el-loading-spinner .path) { stroke: #8bb9ff; }
.job-log-line {
  display: grid;
  grid-template-columns: 54px minmax(0, 1fr);
  min-width: 100%;
  width: max-content;
  min-height: 20px;
  padding: 0 16px 0 0;
  box-sizing: border-box;
}
.job-log-line:hover { background: rgba(255, 255, 255, 0.035); }
.job-log-line.is-active { background: rgba(64, 158, 255, 0.09); }
.job-log-line__number {
  position: sticky;
  left: 0;
  z-index: 1;
  padding-right: 14px;
  background: #111a2b;
  color: #5f718b;
  text-align: right;
  user-select: none;
}
.job-log-line:hover .job-log-line__number,
.job-log-line.is-active .job-log-line__number { background: #172238; }
.job-log-line__content {
  min-width: 0;
  padding-left: 12px;
  border-left: 1px solid #223048;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}
.job-log-panel--nowrap .job-log-line__content { white-space: pre; }
.job-log-line__content mark {
  padding: 0 1px;
  border-radius: 2px;
  background: #795824;
  color: #fff3c4;
  box-decoration-break: clone;
  -webkit-box-decoration-break: clone;
}
.job-log-line__content mark.is-active {
  outline: 1px solid #f4c35d;
  background: #d99a24;
  color: #111a2b;
}
.job-log-placeholder {
  flex: 1;
  min-height: 160px;
  border: 1px solid #dfe5ee;
  border-radius: 9px;
  background: #f8fafc;
}
.job-log-empty { flex: 1; margin: 0; }
.mono-text { font-family: ui-monospace, SFMono-Regular, Consolas, monospace; font-size: 12px; word-break: break-all; }
@keyframes sync-pulse {
  0%, 100% { opacity: 0.55; transform: scale(0.9); }
  50% { opacity: 1; transform: scale(1.08); }
}
@media (max-width: 1200px) {
  .summary-grid { grid-template-columns: repeat(3, minmax(0, 1fr)); }
  .sync-state { min-width: 230px; }
  .job-log-heading { flex-wrap: wrap; }
  .job-log-heading__actions { margin-left: auto; }
  .job-log-toolbar__tools { margin-left: auto; }
  .job-log-search {
    flex: 1;
    width: auto;
    min-width: 190px;
  }
}
@media (max-width: 820px) {
  .job-overview__intro { flex-direction: column; }
  .sync-state { width: 100%; min-width: 0; box-sizing: border-box; }
  .summary-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .summary-grid--control { grid-template-columns: 1fr; }
  :global(.job-detail-drawer) { width: 100% !important; }
  .detail-header { align-items: flex-start; gap: 12px; }
  .detail-header__meta { gap: 8px; }
  .detail-header__meta span + span::before { display: none; }
  .job-detail { padding: 0 14px; }
  .job-log-viewer { padding: 8px 2px 10px 0; }
  .job-log-heading__copy span { display: none; }
  .job-log-toolbar__primary { width: 100%; }
  .job-log-toolbar__primary :deep(.el-segmented) {
    flex: 1;
    min-width: 0;
  }
  .job-log-search { flex-basis: 100%; }
  .job-log-search-count { min-width: 0; }
  .job-log-console__options { justify-content: flex-start; }
  .job-log-console__bar {
    flex-wrap: wrap;
    padding-top: 7px;
    padding-bottom: 7px;
  }
  .job-log-line { grid-template-columns: 42px minmax(0, 1fr); }
}
</style>
