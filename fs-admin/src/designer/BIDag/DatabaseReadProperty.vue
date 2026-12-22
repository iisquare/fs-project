<script setup lang="ts">
/**
 * 数据库读取节点参数面板。
 *
 * 连接、查询和执行策略分开配置；游标、分区等模式参数只在当前读取模式下展示，
 * 起始游标按遍历字段逐项编辑，避免直接维护容易写错的 JSON。
 */
import { computed, nextTick, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { Search } from '@element-plus/icons-vue'
import CodeEditor from '@/components/Editor/CodeEditor.vue'
import PropertySection from '@/components/Layout/PropertySection.vue'
import TipText from '@/components/Layout/TipText.vue'
import DatasourceApi from '@/api/bi/DatasourceApi'
import DiagramApi from '@/api/bi/DiagramApi'
import ApiUtil from '@/utils/ApiUtil'
import SqlUtil from '@/utils/SqlUtil'
import TableBrowser from './TableBrowser.vue'

const model = defineModel<any>({ required: true })
const props = withDefaults(defineProps<{
  engine?: string
  resetKey?: string | number
}>(), {
  engine: 'spark',
})

const isSpark = computed(() => props.engine !== 'flink')
const mode = computed<'query' | 'roll'>(() =>
  isSpark.value && model.value.readMode === 'roll' ? 'roll' : 'query')
const engineLabel = computed(() => isSpark.value ? 'Spark' : 'Flink')
const modeDescription = computed(() => mode.value === 'roll'
  ? '按遍历字段排序后逐页读取，固定单分区；适合大结果集或长查询容易超时的场景。'
  : '由 Spark JDBC 直接执行 SQL；需要并行读取时，可开启下方 Spark 分区读取。')

const normalize = () => {
  const options = model.value
  if (!options || 'object' !== typeof options || Array.isArray(options)) return
  if (!['query', 'roll'].includes(options.readMode)) options.readMode = 'query'
  // Flink 批处理只有普通查询实现，切换引擎时同步规范化读取模式
  if (!isSpark.value) options.readMode = 'query'
  if ('boolean' !== typeof options.partitionEnabled) options.partitionEnabled = false
  if ('boolean' !== typeof options.rollStartEnabled) options.rollStartEnabled = false
  if (null == options.fetchSize || '' === options.fetchSize) options.fetchSize = 0
  if (null == options.rollBatchSize || '' === options.rollBatchSize) options.rollBatchSize = 1000
  if (null == options.iterable) options.iterable = false
}

watch(() => [model.value, props.engine], normalize, { immediate: true, flush: 'sync' })

const valueText = (value: any) => String(value ?? '').trim()
const sqlValue = computed({
  get: () => String(model.value.sql ?? ''),
  set: (value: string) => { model.value.sql = value },
})

/* ------------------------------ 数据源 ------------------------------ */

const loadDatasource = async (params: any) => {
  const types = ['mysql', 'doris', 'postgresql', 'dameng']
  const results = await Promise.all(types.map(type => DatasourceApi.list({ ...params, type })))
  const rows = results
    .flatMap((result: any) => result.data?.rows ?? [])
    .filter((row: any, index: number, list: any[]) => list.findIndex(item => item.id === row.id) === index)
    .map((row: any) => ({ ...row, disabled: String(row.status) !== '1' }))
  const first: any = results[0] ?? { data: {} }
  return {
    ...first,
    data: {
      ...(first.data ?? {}),
      rows,
    },
  }
}

const datasourceLabel = (row: any) => {
  const type = row.typeText || row.type
  return [row.name, type].filter(Boolean).join(' · ') + (String(row.status) === '1' ? '' : '（已禁用）')
}

const selectDatasource = (value: any) => {
  model.value.datasourceId = value
  for (const key of ['url', 'driver', 'username', 'password']) delete model.value[key]
}

/* ------------------------------ SQL 编辑 ------------------------------ */

const sqlEditorRef = ref()
const tableBrowserVisible = ref(false)
const availablePrimaryKeys = ref<string[]>([])
const primaryKeySourceSql = ref('')
const primaryKeyLookupKey = ref('')
const suspendPrimaryKeyHydration = ref(false)
const sqlEditor = () => Array.isArray(sqlEditorRef.value) ? sqlEditorRef.value[0] : sqlEditorRef.value

const formatSql = () => {
  const value = sqlValue.value
  if (!value.trim()) {
    ElMessage.warning('请先输入 SQL 语句')
    return
  }
  try {
    const editor = sqlEditor()
    const selected = editor?.getSelection?.() || ''
    if (selected.trim()) {
      const formatted = SqlUtil.format(selected, 'sql')
      if (formatted !== selected) editor?.replaceSelection?.(formatted)
    } else {
      sqlValue.value = SqlUtil.format(value, 'sql')
    }
  } catch (error: any) {
    ElMessage.error('SQL 格式化失败：' + (error?.message || error))
  }
}

const sqlEditorKeys = {
  'Shift-Alt-F': () => {
    formatSql()
    return true
  },
}

const openTableBrowser = () => {
  if (!(Number(model.value.datasourceId) > 0)) {
    ElMessage.warning('请先选择数据源')
    return
  }
  tableBrowserVisible.value = true
}

const applyTableSelection = async (
  table: any,
  action: 'name' | 'query',
  context?: { primaryKeys?: string[] },
) => {
  const quotedName = table.quotedName || table.qualifiedName || table.name
  const editor = sqlEditor()
  if (action === 'query') {
    suspendPrimaryKeyHydration.value = true
    const query = `SELECT * FROM ${quotedName}`
    if (!sqlValue.value.trim()) {
      sqlValue.value = query
    } else {
      editor?.replaceSelection?.(`\n${query}`)
    }
  } else {
    editor?.replaceSelection?.(quotedName)
  }
  editor?.focus?.()
  tableBrowserVisible.value = false

  if (action !== 'query' || !context?.primaryKeys?.length) {
    suspendPrimaryKeyHydration.value = false
    return
  }
  await nextTick()
  const primaryKeys = context.primaryKeys.map(name => String(name)).filter(Boolean)
  availablePrimaryKeys.value = primaryKeys
  primaryKeySourceSql.value = sqlValue.value
  // 首次从数据表生成查询时，游标分页直接采用该表主键；已有配置不覆盖
  if (!valueText(model.value.rollFields)) model.value.rollFields = primaryKeys.join(',')
  suspendPrimaryKeyHydration.value = false
}

watch(sqlValue, value => {
  if (primaryKeySourceSql.value && value !== primaryKeySourceSql.value) {
    availablePrimaryKeys.value = []
    primaryKeySourceSql.value = ''
    primaryKeyLookupKey.value = ''
  }
})

/** 从“获取表名”生成的简单单表查询中识别表名，用于补全已有节点的真实主键。 */
const tableFromSimpleQuery = (sql: string) => {
  const normalized = sql.trim().replace(/;+\s*$/, '')
  const matched = normalized.match(
    /^select\s+\*\s+from\s+((?:`[^`]+`|"[^"]+"|[\w$]+)(?:\.(?:`[^`]+`|"[^"]+"|[\w$]+)){0,2})$/i,
  )
  return matched ? matched[1].replace(/[`"]/g, '') : ''
}

const hydratePrimaryKeysFromQuery = async () => {
  if (suspendPrimaryKeyHydration.value
      || !isSpark.value
      || mode.value !== 'roll'
      || valueText(model.value.rollFields)
      || !(Number(model.value.datasourceId) > 0)) return
  const table = tableFromSimpleQuery(sqlValue.value)
  if (!table) return
  const lookupKey = `${model.value.datasourceId}:${sqlValue.value}`
  if (primaryKeyLookupKey.value === lookupKey) return
  primaryKeyLookupKey.value = lookupKey
  const sqlAtRequest = sqlValue.value
  try {
    const result: any = await DiagramApi.columns({
      datasourceId: Number(model.value.datasourceId),
      table,
    }, { success: false })
    const data = ApiUtil.data(result) ?? {}
    const primaryKeys = Array.isArray(data.primaryKeys)
      ? data.primaryKeys.map((name: any) => String(name)).filter(Boolean)
      : (Array.isArray(data.columns) ? data.columns : [])
          .filter((column: any) => column?.primaryKey === true)
          .map((column: any) => String(column.name))
    if (!primaryKeys.length) return
    if (mode.value !== 'roll'
        || valueText(model.value.rollFields)
        || sqlValue.value !== sqlAtRequest) {
      primaryKeyLookupKey.value = ''
      return
    }
    availablePrimaryKeys.value = primaryKeys
    primaryKeySourceSql.value = sqlAtRequest
    model.value.rollFields = primaryKeys.join(',')
  } catch {
    primaryKeyLookupKey.value = ''
  }
}

watch(
  () => [mode.value, model.value.datasourceId, sqlValue.value],
  hydratePrimaryKeysFromQuery,
  { immediate: true },
)

/* ------------------------------ 读取模式 ------------------------------ */

const selectMode = (value: 'query' | 'roll') => {
  if (!isSpark.value || mode.value === value) return
  model.value.readMode = value
}

/* ------------------------------ 并行读取 ------------------------------ */

const partitionEnabled = computed(() => model.value.partitionEnabled === true)
const hasPartitionConfig = computed(() =>
  ['partitionColumn', 'lowerBound', 'upperBound']
    .some(key => !!valueText(model.value[key])) || Number(model.value.numPartitions) > 0)

const setPartitionEnabled = (enabled: string | number | boolean) => {
  const value = Boolean(enabled)
  model.value.partitionEnabled = value
  // 首次启用时给出合理的并行数；已有配置（即使不完整）保持原样
  if (value && !hasPartitionConfig.value) model.value.numPartitions = 4
}

const partitionIssue = computed(() => {
  if (!isSpark.value || mode.value !== 'query' || !partitionEnabled.value) return ''
  const missing: string[] = []
  if (!valueText(model.value.partitionColumn)) missing.push('分区字段')
  if (!valueText(model.value.lowerBound)) missing.push('下界')
  if (!valueText(model.value.upperBound)) missing.push('上界')
  if (Number(model.value.numPartitions) < 2) missing.push('至少 2 个分区')
  if (missing.length) return `还需完善：${missing.join('、')}`

  const lower = Number(model.value.lowerBound)
  const upper = Number(model.value.upperBound)
  if (Number.isFinite(lower) && Number.isFinite(upper) && lower > upper) {
    return '下界不能大于上界'
  }
  return ''
})

/* ------------------------------ 游标分页 ------------------------------ */

const rawRollFields = computed(() => {
  if (!isSpark.value || mode.value !== 'roll') return []
  return String(model.value.rollFields ?? '')
    .split(',')
    .map(field => field.trim())
    .filter(Boolean)
})

const rollFields = computed(() => {
  const seen = new Set<string>()
  return rawRollFields.value.filter(field => {
    const key = field.toLowerCase()
    if (seen.has(key)) return false
    seen.add(key)
    return true
  })
})

const primaryKeyFieldList = computed(() => availablePrimaryKeys.value.join(','))
const usesPrimaryKeys = computed(() => {
  const current = rawRollFields.value.map(field => field.toLowerCase())
  const primaryKeys = availablePrimaryKeys.value.map(field => field.toLowerCase())
  return primaryKeys.length > 0
    && current.length === primaryKeys.length
    && current.every((field, index) => field === primaryKeys[index])
})

const fillPrimaryKeys = () => {
  if (!availablePrimaryKeys.value.length) return
  model.value.rollFields = primaryKeyFieldList.value
}

const duplicateRollFields = computed(() => {
  const seen = new Set<string>()
  const duplicates = new Set<string>()
  for (const field of rawRollFields.value) {
    const key = field.toLowerCase()
    if (seen.has(key)) duplicates.add(field)
    seen.add(key)
  }
  return Array.from(duplicates)
})

const cursorState = computed<{ valid: boolean, value: Record<string, any> }>(() => {
  const raw = model.value.rollStartAfter
  if (null == raw || '' === raw) return { valid: true, value: {} }
  let value = raw
  if ('string' === typeof raw) {
    try {
      value = JSON.parse(raw)
    } catch {
      return { valid: false, value: {} }
    }
  }
  if (!value || 'object' !== typeof value || Array.isArray(value)) {
    return { valid: false, value: {} }
  }
  return { valid: true, value }
})

const cursorFields = computed(() => Object.keys(cursorState.value.value))
const cursorHasValues = computed(() =>
  cursorState.value.valid && cursorFields.value.length > 0)
const rollStartEnabled = computed({
  get: () => model.value.rollStartEnabled === true,
  set: (value: boolean) => { model.value.rollStartEnabled = value },
})

const findCursorKey = (field: string) =>
  cursorFields.value.find(key => key.toLowerCase() === field.toLowerCase())

const missingCursorFields = computed(() => {
  if (!rollStartEnabled.value || !rollFields.value.length) return []
  return rollFields.value.filter(field => {
    const key = findCursorKey(field)
    return !key || undefined === cursorState.value.value[key]
  })
})

const unknownCursorFields = computed(() => {
  if (!rollFields.value.length) return []
  const allowed = new Set(rollFields.value.map(field => field.toLowerCase()))
  return cursorFields.value.filter(key => !allowed.has(key.toLowerCase()))
})

const duplicateCursorFields = computed(() => {
  const duplicates = new Set<string>()
  for (const field of rollFields.value) {
    const count = cursorFields.value.filter(key => key.toLowerCase() === field.toLowerCase()).length
    if (count > 1) duplicates.add(field)
  }
  return Array.from(duplicates)
})

const cursorIssue = computed(() => {
  if (!rollStartEnabled.value) return ''
  if (!cursorState.value.valid) return '起始位置格式无效，请清空后按遍历字段重新填写。'
  if (unknownCursorFields.value.length) {
    return `起始位置包含未知遍历字段：${unknownCursorFields.value.join('、')}`
  }
  if (duplicateCursorFields.value.length) {
    return `起始位置重复配置了遍历字段：${duplicateCursorFields.value.join('、')}`
  }
  if (missingCursorFields.value.length) {
    return `开启起始位置后，必须为全部遍历字段提供值，尚缺：${missingCursorFields.value.join('、')}`
  }
  return ''
})

const displayCursorValue = (value: any) => {
  if (null === value) return 'null'
  if ('string' === typeof value) {
    if (!value) return '""'
    // 纯数字、布尔样式文本需要保留引号，避免再次编辑时被误判成其他类型
    const ambiguous = /^(?:-?(?:0|[1-9]\d*)(?:\.\d+)?(?:[eE][+-]?\d+)?|true|false|null)$/.test(value)
    return ambiguous || value !== value.trim()
      ? JSON.stringify(value)
      : value
  }
  return null == value ? '' : String(value)
}

const cursorValueText = (field: string) => {
  const key = findCursorKey(field)
  return key ? displayCursorValue(cursorState.value.value[key]) : ''
}

const parseCursorInput = (text: string) => {
  const value = text.trim()
  if (!value) return undefined
  try {
    const parsed = JSON.parse(value)
    if (parsed === null || ['string', 'number', 'boolean'].includes(typeof parsed)) return parsed
  } catch {
    // 普通文本和 #{参数路径} 直接按字符串保存
  }
  return value
}

const setCursorValue = (field: string, text: string) => {
  const next = { ...cursorState.value.value }
  for (const key of Object.keys(next)) {
    if (key.toLowerCase() === field.toLowerCase()) delete next[key]
  }
  const value = parseCursorInput(text)
  if (undefined !== value) next[field] = value
  model.value.rollStartAfter = Object.keys(next).length ? next : ''
}

type CursorValueKind = 'value' | 'null' | 'empty'

const cursorValueKind = (field: string): CursorValueKind => {
  const key = findCursorKey(field)
  if (!key) return 'value'
  const value = cursorState.value.value[key]
  if (value === null) return 'null'
  if (value === '') return 'empty'
  return 'value'
}

const setCursorValueKind = (field: string, kind: CursorValueKind) => {
  const next = { ...cursorState.value.value }
  for (const key of Object.keys(next)) {
    if (key.toLowerCase() === field.toLowerCase()) delete next[key]
  }
  if (kind === 'null') next[field] = null
  if (kind === 'empty') next[field] = ''
  model.value.rollStartAfter = Object.keys(next).length ? next : ''
}

const clearCursor = () => {
  model.value.rollStartAfter = ''
  model.value.rollStartEnabled = false
}

const cleanCursorFields = () => {
  const allowed = new Map(rollFields.value.map(field => [field.toLowerCase(), field]))
  const next: Record<string, any> = {}
  for (const [key, value] of Object.entries(cursorState.value.value)) {
    const field = allowed.get(key.toLowerCase())
    if (field && !(field in next)) next[field] = value
  }
  model.value.rollStartAfter = Object.keys(next).length ? next : ''
}

/* ------------------------------ 高级选项 ------------------------------ */

/**
 * 抓取条数会原样传给 JDBC 驱动：0 表示使用驱动默认值，MySQL 使用
 * -2147483648 启用流式读取，因此不能按普通非负数字参数限制。
 */
const advancedHasValues = computed(() =>
  (Number.isFinite(Number(model.value.fetchSize)) && Number(model.value.fetchSize) !== 0)
  || (isSpark.value && !!model.value.iterable))
const advancedResetKey = computed(() =>
  `${props.resetKey ?? ''}:${engineLabel.value}:${mode.value}`)
</script>

<template>
  <property-section title="连接与查询" :reset-key="resetKey">
    <template #extra>
      <el-tag size="small" effect="plain">{{ engineLabel }}</el-tag>
    </template>

    <el-form-item label="数据源">
      <form-select
        :model-value="model.datasourceId"
        :callback="loadDatasource"
        :label-formatter="datasourceLabel"
        placeholder="输入名称检索数据源"
        clearable
        @update:model-value="selectDatasource"
      />
      <div class="field-hint">连接地址和账号统一从数据源管理读取，不在编排中保存。</div>
    </el-form-item>

    <el-form-item>
      <div class="query-editor">
        <div class="query-editor__toolbar">
          <strong>SQL 查询</strong>
          <div>
            <el-button link type="primary" :icon="Search" @click="openTableBrowser">获取表名</el-button>
            <el-button link type="primary" title="格式化（Shift+Alt+F）" @click="formatSql">格式化</el-button>
          </div>
        </div>
        <CodeEditor
          ref="sqlEditorRef"
          v-model="sqlValue"
          mode="sql"
          :height="210"
          :keys="sqlEditorKeys"
          placeholder="点击“获取表名”选择数据表并生成查询，或直接输入 SQL"
          resizable
        />
        <div v-if="!sqlValue.trim()" class="inline-error" role="alert">查询语句不能为空。</div>
        <TipText>
          可使用 <code>#{参数路径}</code> 引用上游配置，字符串参数需保留引号。
        </TipText>
      </div>
    </el-form-item>

    <el-form-item v-if="isSpark" label="读取方式">
      <div class="read-mode" role="radiogroup" aria-label="读取方式">
        <button
          type="button"
          role="radio"
          class="read-mode__option"
          :class="{ 'is-active': mode === 'query' }"
          :aria-checked="mode === 'query'"
          @click="selectMode('query')"
        >
          <strong>普通查询</strong>
          <small>常规读取</small>
        </button>
        <button
          type="button"
          role="radio"
          class="read-mode__option"
          :class="{ 'is-active': mode === 'roll' }"
          :aria-checked="mode === 'roll'"
          @click="selectMode('roll')"
        >
          <strong>游标分页</strong>
          <small>大表读取</small>
        </button>
      </div>
      <p class="mode-description">{{ modeDescription }}</p>
    </el-form-item>
    <div v-else class="engine-note">
      <strong>Flink 批处理</strong>
      <span>SQL 作为单次有界查询执行，当前引擎仅支持抓取条数调优。</span>
    </div>
  </property-section>

  <property-section
    v-if="isSpark && mode === 'query'"
    title="并行读取"
    description="可选"
    :reset-key="`${resetKey}:query`"
  >
    <div class="switch-card" :class="{ 'is-active': partitionEnabled }">
      <div class="switch-card__copy">
        <strong>Spark 分区读取</strong>
        <small>按分区字段和连续范围拆分 JDBC 查询</small>
      </div>
      <el-switch :model-value="partitionEnabled" @update:model-value="setPartitionEnabled" />
    </div>
    <p class="section-hint">
      {{ partitionEnabled
        ? '已启用分区读取，请完整填写下方分区参数。'
        : '当前由单次 JDBC 查询读取；下方配置会保留，启用开关后生效。' }}
    </p>
    <div class="partition-settings">
      <el-form-item label="分区字段">
        <el-input v-model="model.partitionColumn" placeholder="通常填写主键或连续数值/时间字段" />
      </el-form-item>
      <div class="range-grid">
        <el-form-item label="下界">
          <el-input v-model="model.lowerBound" placeholder="最小值" />
        </el-form-item>
        <el-form-item label="上界">
          <el-input v-model="model.upperBound" placeholder="最大值" />
        </el-form-item>
      </div>
      <el-form-item label="分区数">
        <el-input-number v-model="model.numPartitions" :min="0" :controls="false" />
      </el-form-item>
      <div v-if="partitionIssue" class="inline-error" role="alert">{{ partitionIssue }}</div>
      <TipText>
        分区字段必须存在于查询结果中；上下界用于计算分区步长，可覆盖查询范围之外的值。
      </TipText>
    </div>
  </property-section>

  <property-section
    v-if="isSpark && mode === 'roll'"
    title="游标分页"
    description="固定单分区"
    :reset-key="`${resetKey}:roll`"
  >
    <el-form-item label="遍历字段">
      <el-input v-model="model.rollFields" placeholder="例如 tenant_id,id" />
      <div v-if="availablePrimaryKeys.length" class="primary-key-hint">
        <span>当前表主键：<code>{{ primaryKeyFieldList }}</code></span>
        <el-tag v-if="usesPrimaryKeys" size="small" type="success" effect="plain">已填入</el-tag>
        <el-button v-else link type="primary" @click="fillPrimaryKeys">填入主键</el-button>
      </div>
      <div v-if="!rawRollFields.length" class="inline-error" role="alert">
        游标分页至少需要填写一个遍历字段。
      </div>
      <div v-else-if="duplicateRollFields.length" class="inline-error" role="alert">
        遍历字段不能重复：{{ duplicateRollFields.join('、') }}
      </div>
      <TipText>
        多个字段用英文逗号分隔，填写顺序决定游标比较顺序。字段必须唯一、非空、可排序，通常使用主键。
      </TipText>
    </el-form-item>

    <div class="cursor-editor">
      <div class="cursor-editor__head">
        <div class="cursor-editor__title">
          <strong>游标值</strong>
          <small>{{ rollStartEnabled ? '已启用，按遍历顺序读取' : '关闭，从查询结果头部读取' }}</small>
        </div>
        <div class="cursor-editor__actions">
          <el-button
            v-if="cursorHasValues || !cursorState.valid"
            link
            type="primary"
            @click="clearCursor"
          >
            {{ rollStartEnabled ? '清空并关闭' : '清空' }}
          </el-button>
          <el-switch v-model="rollStartEnabled" aria-label="启用起始位置" />
        </div>
      </div>
      <p class="cursor-editor__intro">
        {{ rollStartEnabled
          ? '只读取严格位于指定游标之后的记录，每个遍历字段都必须配置值。'
          : '当前从头读取；下方游标值可继续查看和编辑，但不会参与查询。' }}
      </p>

      <div v-if="!rollFields.length" class="cursor-editor__empty">
        填写遍历字段后，这里会按顺序生成对应的游标值。
      </div>
      <template v-else>
        <div
          v-for="(field, index) in rollFields"
          :key="field"
          class="cursor-row"
        >
          <span class="cursor-row__order">{{ index + 1 }}</span>
          <div class="cursor-row__field">
            <div class="cursor-row__head">
              <code :title="field">{{ field }}</code>
              <div class="cursor-row__kind">
                <el-select
                  size="small"
                  :model-value="cursorValueKind(field)"
                  @update:model-value="(kind: CursorValueKind) => setCursorValueKind(field, kind)"
                >
                  <el-option value="value" label="值" />
                  <el-option value="null" label="NULL" />
                  <el-option value="empty" label="空字符串" />
                </el-select>
              </div>
            </div>
            <el-input
              v-if="cursorValueKind(field) === 'value'"
              size="small"
              :model-value="cursorValueText(field)"
              placeholder="例如 100、A 或 #{lastId}"
              @update:model-value="(value: string) => setCursorValue(field, value)"
            />
            <div v-else class="cursor-row__literal">
              <span>{{ cursorValueKind(field) === 'null' ? 'NULL' : '""' }}</span>
              <small>{{ cursorValueKind(field) === 'null' ? '数据库空值' : '零长度字符串' }}</small>
            </div>
          </div>
        </div>
      </template>

      <div v-if="cursorIssue" class="cursor-editor__issue">
        <span>{{ cursorIssue }}</span>
        <el-button
          v-if="!cursorState.valid"
          link
          type="primary"
          @click="clearCursor"
        >清空并关闭</el-button>
        <el-button
          v-else-if="unknownCursorFields.length || duplicateCursorFields.length"
          link
          type="primary"
          @click="cleanCursorFields"
        >整理为当前字段</el-button>
      </div>
      <TipText v-if="rollFields.length">
        数字直接填写，文本含前导零时写成带引号的文本，例如 <code>"001"</code>。字段值确实为 <code>NULL</code> 或空字符串时，请在右侧明确选择，避免与“未填写”混淆。
      </TipText>
    </div>

    <div class="number-setting">
      <div class="number-setting__row">
        <div class="number-setting__copy">
          <strong>每页条数</strong>
          <small>默认 1000</small>
        </div>
        <div class="number-setting__control">
          <el-input-number v-model="model.rollBatchSize" size="small" :min="1" :controls="false" />
        </div>
      </div>
      <TipText>
        每页生成并读取的记录数，默认 1000。过小会增加查询次数，过大则可能放大单次查询压力。
      </TipText>
    </div>
  </property-section>

  <property-section
    title="高级选项"
    description="可选"
    :reset-key="advancedResetKey"
    :open="advancedHasValues"
  >
    <div class="number-setting">
      <div class="number-setting__row">
        <div class="number-setting__copy">
          <strong>抓取条数</strong>
          <small>0 使用驱动默认值</small>
        </div>
        <div class="number-setting__control">
          <el-input-number
            v-model="model.fetchSize"
            size="small"
            :min="-2147483648"
            :max="2147483647"
            :controls="false"
          />
        </div>
      </div>
      <TipText v-if="mode === 'roll'">
        JDBC ResultSet 单次抓取条数，0 使用驱动默认值，与上方“每页条数”不是同一概念。MySQL 流式读取可设为 -2147483648，负数会原样传给驱动。
      </TipText>
      <TipText v-else>
        JDBC ResultSet 单次抓取条数，0 使用驱动默认值，只影响驱动取数节奏，不改变结果集大小。MySQL 流式读取可设为 -2147483648，负数会原样传给驱动。
      </TipText>
    </div>

    <div v-if="isSpark" class="switch-setting">
      <div>
        <strong>多配置遍历</strong>
        <small>遍历上游数组，每组参数分别执行一次当前查询</small>
      </div>
      <el-switch v-model="model.iterable" />
    </div>
    <TipText v-if="isSpark">
      开启后，上游可直接输出数组，或将参数前缀指向数组字段；各次查询的结果字段结构必须一致。
    </TipText>
  </property-section>

  <TableBrowser
    v-model="tableBrowserVisible"
    :datasource-id="model.datasourceId"
    selected-table=""
    sql-mode
    @select="applyTableSelection"
  />
</template>

<style lang="scss" scoped>
.field-hint,
.section-hint {
  margin-top: 4px;
  color: var(--el-text-color-placeholder);
  font-size: 11px;
  line-height: 1.55;
}

.section-hint {
  margin: 6px 0 0;
}

.partition-settings {
  padding-bottom: 4px;
  margin-top: 8px;
}

.read-mode {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1fr);
  gap: 6px;
  width: 100%;

  &__option {
    min-width: 0;
    padding: 7px 4px;
    border: 1px solid var(--el-border-color);
    border-radius: 6px;
    color: var(--el-text-color-regular);
    background: var(--el-fill-color-blank);
    font: inherit;
    cursor: pointer;
    transition: border-color 0.16s ease, color 0.16s ease, background 0.16s ease;

    strong,
    small {
      display: block;
    }

    strong {
      font-size: 12px;
      font-weight: 600;
      line-height: 1.4;
    }

    small {
      margin-top: 1px;
      color: var(--el-text-color-placeholder);
      font-size: 10px;
      line-height: 1.35;
    }

    &:hover {
      border-color: var(--el-color-primary-light-5);
      color: var(--el-color-primary);
    }

    &.is-active {
      border-color: var(--el-color-primary);
      color: var(--el-color-primary);
      background: var(--el-color-primary-light-9);
      box-shadow: 0 0 0 1px var(--el-color-primary-light-7) inset;

      small {
        color: var(--el-color-primary-light-3);
      }
    }
  }
}

.mode-description {
  width: 100%;
  margin: 5px 0 0;
  color: var(--el-text-color-secondary);
  font-size: 11px;
  line-height: 1.55;
}

.engine-note {
  display: flex;
  flex-direction: column;
  gap: 2px;
  margin-top: 2px;
  padding: 7px 9px;
  border-radius: 5px;
  color: var(--el-text-color-secondary);
  background: var(--el-fill-color-lighter);
  font-size: 11px;
  line-height: 1.5;

  strong {
    color: var(--el-text-color-regular);
    font-size: 12px;
  }
}

.query-editor {
  width: 100%;

  &__toolbar {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 6px;
    margin-bottom: 5px;

    > strong {
      color: var(--el-text-color-secondary);
      font-size: 12px;
      font-weight: 400;
    }

    > div {
      display: flex;
      flex: none;
      gap: 2px;
    }

    :deep(.el-button + .el-button) {
      margin-left: 0;
    }
  }

  code {
    color: var(--el-color-primary);
    font-family: var(--el-font-family-mono, monospace);
  }
}

.inline-error {
  margin-top: 5px;
  padding: 4px 6px;
  border-radius: 4px;
  color: var(--el-color-danger);
  background: var(--el-color-danger-light-9);
  font-size: 11px;
  line-height: 1.5;
}

.primary-key-hint {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
  width: 100%;
  margin-top: 5px;
  padding: 5px 7px;
  border-radius: 4px;
  color: var(--el-text-color-secondary);
  background: var(--el-fill-color-light);
  font-size: 11px;
  line-height: 1.45;

  > span {
    min-width: 0;
    overflow-wrap: anywhere;
  }

  code {
    color: var(--el-color-primary);
    font-family: var(--el-font-family-mono, monospace);
  }

  :deep(.el-button) {
    flex: none;
    height: auto;
    padding: 0;
    font-size: 11px;
  }
}

.switch-card {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 8px 9px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 6px;
  background: var(--el-fill-color-extra-light);
  transition: border-color 0.16s ease, background 0.16s ease;

  &.is-active {
    border-color: var(--el-color-primary-light-7);
    background: var(--el-color-primary-light-9);
  }

  &__copy {
    min-width: 0;

    strong,
    small {
      display: block;
    }

    strong {
      color: var(--el-text-color-primary);
      font-size: 12px;
      font-weight: 600;
      line-height: 1.4;
    }

    small {
      margin-top: 1px;
      color: var(--el-text-color-placeholder);
      font-size: 10px;
      line-height: 1.45;
    }
  }
}

.range-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;

  :deep(.el-form-item) {
    min-width: 0;
  }
}

.number-setting {
  margin-bottom: 10px;

  &__row {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 10px;
    padding: 7px 8px;
    border: 1px solid var(--el-border-color-lighter);
    border-radius: 6px;
    background: var(--el-fill-color-extra-light);
  }

  &__copy {
    min-width: 0;

    strong,
    small {
      display: block;
    }

    strong {
      color: var(--el-text-color-primary);
      font-size: 12px;
      font-weight: 600;
      line-height: 1.4;
    }

    small {
      margin-top: 1px;
      color: var(--el-text-color-placeholder);
      font-size: 10px;
      line-height: 1.4;
    }
  }

  &__control {
    flex: 0 0 86px;
    min-width: 0;

    :deep(.el-input__inner) {
      text-align: right;
    }
  }

  > .tip-text {
    margin-top: 5px;
  }
}

.cursor-editor {
  margin-top: 8px;
  margin-bottom: 12px;
  padding: 8px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 6px;
  background: var(--el-fill-color-extra-light);

  &__head {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 8px;

    strong {
      color: var(--el-text-color-primary);
      font-size: 12px;
      font-weight: 600;
    }
  }

  &__title {
    flex: 1;
    min-width: 0;

    strong,
    small {
      display: block;
    }

    small {
      margin-top: 1px;
      color: var(--el-text-color-placeholder);
      font-size: 10px;
      line-height: 1.4;
    }
  }

  &__actions {
    display: flex;
    flex: none;
    align-items: center;
    gap: 4px;

    :deep(.el-button) {
      height: auto;
      padding: 0;
      font-size: 11px;
    }
  }

  &__intro {
    margin: 4px 0 0;
    color: var(--el-text-color-secondary);
    font-size: 11px;
    line-height: 1.55;
  }

  &__empty {
    margin-top: 7px;
    padding: 7px;
    border: 1px dashed var(--el-border-color);
    border-radius: 4px;
    color: var(--el-text-color-placeholder);
    font-size: 11px;
    line-height: 1.5;
    text-align: center;
  }

  &__issue {
    display: flex;
    align-items: flex-start;
    justify-content: space-between;
    gap: 6px;
    margin-top: 7px;
    padding: 5px 6px;
    border-radius: 4px;
    color: var(--el-color-danger);
    background: var(--el-color-danger-light-9);
    font-size: 11px;
    line-height: 1.5;

    :deep(.el-button) {
      flex: none;
      height: auto;
      padding: 0;
      font-size: 11px;
    }
  }

  code {
    color: var(--el-color-primary);
    font-family: var(--el-font-family-mono, monospace);
  }
}

.cursor-row {
  display: grid;
  grid-template-columns: 20px minmax(0, 1fr);
  gap: 6px;
  align-items: start;
  margin-top: 8px;

  &__order {
    display: inline-flex;
    align-items: center;
    justify-content: center;
    width: 20px;
    height: 20px;
    border-radius: 50%;
    color: var(--el-color-primary);
    background: var(--el-color-primary-light-8);
    font-size: 10px;
    font-weight: 600;
    line-height: 1;
  }

  &__field {
    min-width: 0;

    code {
      overflow: hidden;
      color: var(--el-text-color-regular);
      font-size: 11px;
      line-height: 1.4;
      text-overflow: ellipsis;
      white-space: nowrap;
    }
  }

  &__head {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 6px;
    margin-bottom: 3px;
  }

  &__kind {
    flex: 0 0 88px;
    min-width: 0;
  }

  &__literal {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 6px;
    height: 24px;
    padding: 0 8px;
    border: 1px dashed var(--el-border-color);
    border-radius: 4px;
    color: var(--el-text-color-regular);
    background: var(--el-fill-color-blank);
    font-family: var(--el-font-family-mono, monospace);
    font-size: 11px;

    small {
      overflow: hidden;
      color: var(--el-text-color-placeholder);
      font-family: var(--el-font-family);
      font-size: 10px;
      text-overflow: ellipsis;
      white-space: nowrap;
    }
  }
}

.switch-setting {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  margin-top: 2px;
  padding: 8px 9px;
  border-radius: 6px;
  background: var(--el-fill-color-extra-light);

  > div {
    min-width: 0;
  }

  strong,
  small {
    display: block;
  }

  strong {
    color: var(--el-text-color-primary);
    font-size: 12px;
    font-weight: 600;
    line-height: 1.4;
  }

  small {
    margin-top: 1px;
    color: var(--el-text-color-placeholder);
    font-size: 10px;
    line-height: 1.45;
  }
}
</style>
