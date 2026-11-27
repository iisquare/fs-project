<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessage, type FormInstance, type TableInstance } from 'element-plus'
import { useRoute, useRouter } from 'vue-router'
import CronApi from '@/api/server/CronApi'
import RouteUtil from '@/utils/RouteUtil'
import TableUtil from '@/utils/TableUtil'
import DateUtil from '@/utils/DateUtil'

const route = useRoute()
const router = useRouter()
const tableRef = ref<TableInstance>()
const loading = ref(false)
const searchable = ref(true)
const filters = ref(RouteUtil.query2filter(route, { advanced: false, keyword: '', state: '' }))
const pagination = ref(RouteUtil.pagination(filters.value))
const rows = ref<any[]>([])
const selection = ref<any[]>([])
const summary = ref<any>({
  total: 0,
  active: 0,
  paused: 0,
  partial: 0,
  unscheduled: 0,
})

const stateOptions = [
  { value: 'ACTIVE', label: '正常运行', type: 'success' },
  { value: 'PAUSED', label: '暂停 / 部分暂停', type: 'warning' },
  { value: 'PARTIAL', label: '部分暂停', type: 'primary' },
  { value: 'UNSCHEDULED', label: '未配置计划', type: 'info' },
]

const stateMeta = (state: string): any => stateOptions.find(item => item.value === state) ?? {
  value: state,
  label: state || '未知',
  type: 'info',
}

const triggerStateText = (state: string) => ({
  NORMAL: '运行中',
  PAUSED: '已暂停',
  COMPLETE: '已完成',
  BLOCKED: '阻塞',
  ERROR: '异常',
  NONE: '未就绪',
}[state] ?? state ?? '未知')

const triggerStateTag = (state: string): any => ({
  NORMAL: 'success',
  PAUSED: 'warning',
  COMPLETE: 'info',
  BLOCKED: 'danger',
  ERROR: 'danger',
}[state] ?? 'info')

const handleRefresh = (filter2query = false, keepPage = true) => {
  selection.value = []
  tableRef.value?.clearSelection()
  Object.assign(filters.value, RouteUtil.pagination2filter(pagination.value, keepPage))
  filter2query && RouteUtil.filter2query(route, router, filters.value)
  loading.value = true
  CronApi.rpcJobList(filters.value).then((result: any) => {
    RouteUtil.result2pagination(pagination.value, result)
    rows.value = result.data.rows ?? []
    summary.value = Object.assign(summary.value, result.data.summary ?? {})
  }).catch(() => {}).finally(() => {
    loading.value = false
  })
}

onMounted(() => {
  handleRefresh(false, true)
})

const selectState = (state: string) => {
  filters.value.state = filters.value.state === state ? '' : state
  handleRefresh(true, false)
}

const handleReset = () => {
  filters.value = {
    page: 1,
    pageSize: pagination.value.pageSize,
    advanced: false,
    keyword: '',
    state: '',
    name: '',
    group: '',
    app: '',
    uri: '',
  }
  handleRefresh(true, false)
}

const prettyJSON = (value: any) => {
  if (value === undefined || value === null || value === '') return '{}'
  if (typeof value === 'string') {
    try {
      return JSON.stringify(JSON.parse(value), null, 2)
    } catch {
      return value
    }
  }
  try {
    return JSON.stringify(value, null, 2)
  } catch {
    return String(value)
  }
}

const parseJSON = (text: string, label: string) => {
  if (!text || !text.trim()) return {}
  try {
    const value = JSON.parse(text)
    if (value === null || typeof value !== 'object' || Array.isArray(value)) {
      ElMessage.error(`${label}必须是 JSON 对象`)
      throw new Error('JSON 参数必须是对象')
    }
    return value
  } catch (error: any) {
    if (error?.message !== 'JSON 参数必须是对象') {
      ElMessage.error(`${label}不是有效的 JSON：${error?.message ?? '格式错误'}`)
    }
    throw error
  }
}

const formVisible = ref(false)
const formLoading = ref(false)
const formRef = ref<FormInstance>()
const form = ref<any>({
  name: '',
  group: '',
  app: '',
  uri: '',
  description: '',
  expressions: [''],
  argsText: '{}',
})
const rules = {
  name: [{ required: true, message: '请输入作业名称', trigger: 'blur' }],
  group: [{ required: true, message: '请输入作业分组', trigger: 'blur' }],
  app: [{ required: true, message: '请输入目标应用', trigger: 'blur' }],
  uri: [{ required: true, message: '请输入调用路径', trigger: 'blur' }],
}

const handleAdd = () => {
  form.value = {
    name: '',
    group: '',
    app: '',
    uri: '',
    description: '',
    expressions: [''],
    argsText: '{}',
    editing: false,
  }
  formVisible.value = true
}

const handleEdit = (row: any) => {
  form.value = {
    name: row.name,
    group: row.group,
    app: row.app,
    uri: row.uri,
    description: row.description,
    expressions: row.expressions?.length ? [...row.expressions] : [''],
    argsText: prettyJSON(row.args ?? row.arg),
    editing: true,
  }
  formVisible.value = true
}

const addExpression = () => {
  form.value.expressions.push('')
}

const removeExpression = (index: number) => {
  form.value.expressions.splice(index, 1)
  if (form.value.expressions.length === 0) form.value.expressions.push('')
}

const clearExpressions = () => {
  form.value.expressions = ['']
}

const formatArgs = () => {
  try {
    form.value.argsText = prettyJSON(parseJSON(form.value.argsText, '作业参数'))
  } catch {}
}

const handleSubmit = () => {
  formRef.value?.validate((valid: boolean) => {
    if (!valid || formLoading.value) return
    let args: any
    try {
      args = parseJSON(form.value.argsText, '作业参数')
    } catch {
      return
    }
    const expressions = form.value.expressions
      .map((item: string) => String(item ?? '').trim())
      .filter((item: string) => item)
    if (new Set(expressions).size !== expressions.length) {
      ElMessage.warning('Cron 表达式不能重复')
      return
    }
    formLoading.value = true
    CronApi.rpcJobSave({
      name: form.value.name.trim(),
      group: form.value.group.trim(),
      app: form.value.app.trim(),
      uri: form.value.uri.trim(),
      description: form.value.description?.trim() ?? '',
      expression: expressions,
      args,
    }, { success: true }).then(() => {
      formVisible.value = false
      handleRefresh(false, true)
    }).catch(() => {}).finally(() => {
      formLoading.value = false
    })
  })
}

const commandLoading = ref('')
const handleCommand = (command: 'pause' | 'resume', row: any) => {
  commandLoading.value = `${command}:${row.group}/${row.name}`
  CronApi.rpcJobCommand({
    command,
    name: row.name,
    group: row.group,
  }, { success: true }).then(() => {
    handleRefresh(false, true)
  }).catch(() => {}).finally(() => {
    commandLoading.value = ''
  })
}

const handleTriggerCommand = (command: 'pause' | 'resume', trigger: any) => {
  commandLoading.value = `${command}:${trigger.group}/${trigger.name}`
  CronApi.triggerCommand({
    command,
    name: trigger.name,
    group: trigger.group,
  }, { success: true }).then(() => {
    handleRefresh(false, true)
    if (infoVisible.value) loadInfo()
  }).catch(() => {}).finally(() => {
    commandLoading.value = ''
  })
}

const handleDelete = () => {
  if (!selection.value.length) return
  TableUtil.confirm(`确认删除所选 ${selection.value.length} 个 RPC 作业及其全部调度计划吗？`).then(() => {
    loading.value = true
    CronApi.rpcJobDelete(selection.value.map((item: any) => ({
      name: item.name,
      group: item.group,
    })), { success: true }).then((result: any) => {
      const failures = result.data?.failures ?? []
      if (failures.length) {
        ElMessage.warning(`${failures.length} 个作业删除失败，请刷新后重试`)
      }
      handleRefresh(false, true)
    }).catch(() => {}).finally(() => {
      loading.value = false
    })
  }).catch(() => {})
}

const infoVisible = ref(false)
const info = ref<any>({})
const loadInfo = () => {
  CronApi.rpcJobInfo({
    name: info.value.name,
    group: info.value.group,
  }).then((result: any) => {
    info.value = Object.assign({}, result.data)
  }).catch(() => {})
}
const handleShow = (row: any) => {
  info.value = Object.assign({}, row)
  infoVisible.value = true
}

const triggerVisible = ref(false)
const triggerLoading = ref(false)
const triggerForm = ref<any>({})
const handleTrigger = (row: any) => {
  triggerForm.value = {
    name: row.name,
    group: row.group,
    app: row.app,
    uri: row.uri,
    argsText: prettyJSON(row.args ?? row.arg),
  }
  triggerVisible.value = true
}
const handleTriggerSubmit = () => {
  let args: any
  try {
    args = parseJSON(triggerForm.value.argsText, '本次调用参数')
  } catch {
    return
  }
  triggerLoading.value = true
  CronApi.rpcJobTrigger({
    name: triggerForm.value.name,
    group: triggerForm.value.group,
    args,
  }, { success: true }).then(() => {
    triggerVisible.value = false
  }).catch(() => {}).finally(() => {
    triggerLoading.value = false
  })
}

const handleLogs = (row: any) => {
  router.push({
    path: '/server/cron/rpcLog',
    query: RouteUtil.filter({
      jobName: row.name,
      jobGroup: row.group,
    }),
  })
}

const selectedSummary = computed(() => selection.value.length ? `已选择 ${selection.value.length} 项` : '')
</script>

<template>
  <div class="rpc-job-page">
    <section class="rpc-job-hero">
      <div>
        <div class="rpc-job-hero__eyebrow">CRON / RPC TASKS</div>
        <h2>RPC 作业管理</h2>
        <p>统一维护业务服务注册的远程调用作业、Cron 计划与运行状态。</p>
      </div>
      <el-space wrap>
        <el-button @click="router.push('/server/cron/rpcLog')">
          <LayoutIcon name="Document" />
          调用日志
        </el-button>
        <button-add v-permit="'cron:job:add'" text="新建 RPC 作业" @click="handleAdd" />
      </el-space>
    </section>

    <section class="rpc-job-summary">
      <button class="summary-card summary-card--total" :class="{ active: !filters.state }" @click="filters.state = ''; handleRefresh(true, false)">
        <span>全部作业</span>
        <strong>{{ summary.total ?? 0 }}</strong>
        <small>包含手动与定时调用</small>
      </button>
      <button class="summary-card summary-card--active" :class="{ active: filters.state === 'ACTIVE' }" @click="selectState('ACTIVE')">
        <span>正常运行</span>
        <strong>{{ summary.active ?? 0 }}</strong>
        <small>调度计划均已启用</small>
      </button>
      <button class="summary-card summary-card--paused" :class="{ active: filters.state === 'PAUSED' || filters.state === 'PARTIAL' }" @click="selectState('PAUSED')">
        <span>暂停 / 部分暂停</span>
        <strong>{{ (summary.paused ?? 0) + (summary.partial ?? 0) }}</strong>
        <small>{{ summary.partial ?? 0 }} 个作业仅部分计划暂停</small>
      </button>
      <button class="summary-card summary-card--empty" :class="{ active: filters.state === 'UNSCHEDULED' }" @click="selectState('UNSCHEDULED')">
        <span>仅手动触发</span>
        <strong>{{ summary.unscheduled ?? 0 }}</strong>
        <small>尚未配置 Cron 计划</small>
      </button>
    </section>

    <el-card :bordered="false" shadow="never" class="fs-table-search" v-show="searchable">
      <form-search :model="filters">
        <form-search-item label="关键词" prop="keyword">
          <el-input v-model="filters.keyword" clearable placeholder="名称、分组、应用或路径" @keyup.enter="handleRefresh(true, false)" />
        </form-search-item>
        <form-search-item label="目标应用" prop="app">
          <el-input v-model="filters.app" clearable />
        </form-search-item>
        <form-search-item label="调度状态" prop="state">
          <el-select v-model="filters.state" clearable placeholder="全部状态">
            <el-option v-for="item in stateOptions" :key="item.value" :value="item.value" :label="item.label" />
          </el-select>
        </form-search-item>
        <form-search-item actions>
          <el-button type="primary" :loading="loading" @click="handleRefresh(true, false)">查询</el-button>
          <el-button @click="handleReset">重置</el-button>
          <button-advanced v-model="filters.advanced" />
        </form-search-item>
        <template v-if="filters.advanced">
          <form-search-item label="作业名称" prop="name">
            <el-input v-model="filters.name" clearable />
          </form-search-item>
          <form-search-item label="作业分组" prop="group">
            <el-input v-model="filters.group" clearable />
          </form-search-item>
          <form-search-item label="调用路径" prop="uri">
            <el-input v-model="filters.uri" clearable />
          </form-search-item>
        </template>
      </form-search>
    </el-card>

    <el-card :bordered="false" shadow="never" class="fs-table-card">
      <div class="fs-table-toolbar flex-between">
        <el-space>
          <button-add v-permit="'cron:job:add'" @click="handleAdd" />
          <button-delete v-permit="'cron:job:delete'" :disabled="selection.length === 0" @click="handleDelete" />
          <span v-if="selectedSummary" class="selection-tip">{{ selectedSummary }}</span>
        </el-space>
        <el-space>
          <button-search @click="searchable = !searchable" />
          <button-refresh :loading="loading" @click="handleRefresh(true, true)" />
        </el-space>
      </div>

      <el-table
        ref="tableRef"
        :data="rows"
        :row-key="(row: any) => `${row.group}/${row.name}`"
        :border="true"
        table-layout="auto"
        v-loading="loading"
        @selection-change="(items: any[]) => selection = items"
      >
        <el-table-column type="selection" width="48" />
        <el-table-column type="expand" width="42">
          <template #default="scope">
            <div class="job-expand">
              <el-descriptions :column="2" border>
                <el-descriptions-item label="目标应用">{{ scope.row.app }}</el-descriptions-item>
                <el-descriptions-item label="调用路径">{{ scope.row.uri }}</el-descriptions-item>
                <el-descriptions-item label="调度实例">{{ scope.row.schedule }}</el-descriptions-item>
                <el-descriptions-item label="最近触发">{{ DateUtil.format(scope.row.previousFireTime) || '暂无' }}</el-descriptions-item>
                <el-descriptions-item label="作业说明" :span="2">{{ scope.row.description || '暂无说明' }}</el-descriptions-item>
              </el-descriptions>
              <div class="job-expand__section">
                <div class="job-expand__title">默认作业参数</div>
                <pre>{{ prettyJSON(scope.row.args ?? scope.row.arg) }}</pre>
              </div>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="作业" min-width="210">
          <template #default="scope">
            <div class="job-identity">
              <div class="job-identity__name">
                <span>{{ scope.row.name }}</span>
                <el-tag :type="stateMeta(scope.row.state).type" size="small" effect="plain">
                  {{ stateMeta(scope.row.state).label }}
                </el-tag>
              </div>
              <div class="job-identity__group">{{ scope.row.group }}</div>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="目标应用" prop="app" min-width="120" />
        <el-table-column label="调用路径" prop="uri" min-width="220" show-overflow-tooltip />
        <el-table-column label="调度计划" min-width="270">
          <template #default="scope">
            <div v-if="scope.row.expressions?.length" class="expression-list">
              <el-tag v-for="expression in scope.row.expressions.slice(0, 2)" :key="expression" size="small" effect="plain">
                {{ expression }}
              </el-tag>
              <span v-if="scope.row.expressions.length > 2" class="expression-more">+{{ scope.row.expressions.length - 2 }}</span>
            </div>
            <span v-else class="muted">仅手动触发</span>
          </template>
        </el-table-column>
        <el-table-column label="计划数" prop="triggerCount" width="86" align="center" />
        <el-table-column label="下次调度" min-width="170">
          <template #default="scope">
            {{ DateUtil.format(scope.row.nextFireTime) || '--' }}
          </template>
        </el-table-column>
        <el-table-column label="操作" width="220" fixed="right">
          <template #default="scope">
            <el-space :size="8">
              <el-button link @click="handleShow(scope.row)" v-permit="'cron:job:'">详情</el-button>
              <el-button link @click="handleEdit(scope.row)" v-permit="'cron:job:modify'">编辑</el-button>
              <el-dropdown v-permit="'cron:job:'">
                <el-button link>更多</el-button>
                <template #dropdown>
                  <el-dropdown-menu>
                    <el-dropdown-item @click="handleTrigger(scope.row)">立即执行</el-dropdown-item>
                    <el-dropdown-item
                      v-if="scope.row.triggerCount > 0 && scope.row.state !== 'PAUSED'"
                      v-permit="'cron:job:modify'"
                      :disabled="commandLoading === 'pause:' + scope.row.group + '/' + scope.row.name"
                      @click="handleCommand('pause', scope.row)"
                    >
                      暂停全部
                    </el-dropdown-item>
                    <el-dropdown-item
                      v-if="scope.row.state === 'PAUSED' || scope.row.state === 'PARTIAL'"
                      v-permit="'cron:job:modify'"
                      :disabled="commandLoading === 'resume:' + scope.row.group + '/' + scope.row.name"
                      @click="handleCommand('resume', scope.row)"
                    >
                      恢复全部
                    </el-dropdown-item>
                    <el-dropdown-item divided @click="handleLogs(scope.row)">调用日志</el-dropdown-item>
                  </el-dropdown-menu>
                </template>
              </el-dropdown>
            </el-space>
          </template>
        </el-table-column>
      </el-table>
      <TablePagination v-model="pagination" :loading="loading" @change="handleRefresh(true, true)" />
    </el-card>

    <el-drawer v-model="formVisible" :close-on-click-modal="false" :show-close="false" :destroy-on-close="true" size="720px">
      <template #header="{ close, titleId, titleClass }">
        <div>
          <h4 :id="titleId" :class="titleClass">{{ form.editing ? '编辑 RPC 作业' : '新建 RPC 作业' }}</h4>
          <p class="drawer-subtitle">{{ form.editing ? '作业名称和分组是调度唯一标识，创建后不可修改。' : '保存后会同步创建 Quartz 作业及全部 Cron 计划。' }}</p>
        </div>
        <el-space>
          <el-button type="primary" :loading="formLoading" @click="handleSubmit">保存</el-button>
          <el-button @click="close">取消</el-button>
        </el-space>
      </template>
      <el-form ref="formRef" :model="form" :rules="rules" label-position="top">
        <div class="form-grid">
          <el-form-item label="作业名称" prop="name">
            <el-input v-model="form.name" :disabled="form.editing" placeholder="通常使用业务主键" />
          </el-form-item>
          <el-form-item label="作业分组" prop="group">
            <el-input v-model="form.group" :disabled="form.editing" placeholder="通常使用业务类名" />
          </el-form-item>
          <el-form-item label="目标应用" prop="app">
            <el-input v-model="form.app" placeholder="配置 rpc.{app}.rest 的应用名称" />
          </el-form-item>
          <el-form-item label="调用路径" prop="uri">
            <el-input v-model="form.uri" placeholder="/api/path" />
          </el-form-item>
        </div>
        <el-form-item label="作业说明">
          <el-input v-model="form.description" placeholder="选填，便于识别业务用途" />
        </el-form-item>
        <el-form-item>
          <template #label>
            <div class="form-label-with-action">
              <span>默认调用参数</span>
              <el-button link type="primary" @click="formatArgs">格式化 JSON</el-button>
            </div>
          </template>
          <el-input v-model="form.argsText" type="textarea" :rows="9" class="code-input" spellcheck="false" />
        </el-form-item>
        <el-form-item>
          <template #label>
            <div class="form-label-with-action">
              <span>Cron 调度计划</span>
              <el-space>
                <el-button link type="primary" @click="clearExpressions">清空计划</el-button>
                <el-button link type="primary" @click="addExpression">新增计划</el-button>
              </el-space>
            </div>
          </template>
          <div class="expression-editor">
            <div v-for="(expression, index) in form.expressions" :key="index" class="expression-row">
              <span class="expression-index">{{ index + 1 }}</span>
              <form-cron v-model="form.expressions[index]" clearable placeholder="例如：0 0 2 * * ?" />
              <el-button link type="danger" @click="removeExpression(index)">移除</el-button>
            </div>
            <el-alert
              title="一个作业可配置多个 Cron 计划；全部留空时保留为仅手动触发。修改已暂停计划的表达式不会自动恢复运行。"
              type="info"
              :closable="false"
              show-icon
            />
          </div>
        </el-form-item>
      </el-form>
    </el-drawer>

    <el-drawer v-model="infoVisible" :title="`RPC 作业详情 · ${info.name ?? ''}`" size="680px">
      <div class="info-head">
        <div>
          <div class="info-head__name">{{ info.name }}</div>
          <div class="info-head__group">{{ info.group }}</div>
        </div>
        <el-tag :type="stateMeta(info.state).type" effect="plain">{{ stateMeta(info.state).label }}</el-tag>
      </div>
      <el-descriptions :column="2" border>
        <el-descriptions-item label="目标应用">{{ info.app }}</el-descriptions-item>
        <el-descriptions-item label="调度实例">{{ info.schedule }}</el-descriptions-item>
        <el-descriptions-item label="调用路径" :span="2">{{ info.uri }}</el-descriptions-item>
        <el-descriptions-item label="最近触发">{{ DateUtil.format(info.previousFireTime) || '暂无' }}</el-descriptions-item>
        <el-descriptions-item label="下次触发">{{ DateUtil.format(info.nextFireTime) || '暂无' }}</el-descriptions-item>
        <el-descriptions-item label="作业说明" :span="2">{{ info.description || '暂无说明' }}</el-descriptions-item>
      </el-descriptions>
      <div class="info-section">
        <div class="info-section__title">调度计划</div>
        <div v-if="info.triggers?.length" class="trigger-list">
          <div v-for="trigger in info.triggers" :key="trigger.name" class="trigger-item">
            <div class="trigger-item__main">
              <div class="trigger-item__expression">{{ trigger.expression || trigger.description || trigger.name }}</div>
              <div class="trigger-item__meta">
                <el-tag :type="triggerStateTag(trigger.state)" size="small" effect="plain">{{ triggerStateText(trigger.state) }}</el-tag>
                <span>下次：{{ DateUtil.format(trigger.nextFireTime) || '--' }}</span>
              </div>
            </div>
            <el-button
              v-if="trigger.state === 'NORMAL'"
              link
              type="warning"
              v-permit="'cron:job:modify'"
              :loading="commandLoading === 'pause:' + trigger.group + '/' + trigger.name"
              @click="handleTriggerCommand('pause', trigger)"
            >暂停</el-button>
            <el-button
              v-if="trigger.state === 'PAUSED'"
              link
              type="success"
              v-permit="'cron:job:modify'"
              :loading="commandLoading === 'resume:' + trigger.group + '/' + trigger.name"
              @click="handleTriggerCommand('resume', trigger)"
            >恢复</el-button>
          </div>
        </div>
        <el-empty v-else description="暂未配置 Cron 调度计划" :image-size="72" />
      </div>
      <div class="info-section">
        <div class="info-section__title">默认作业参数</div>
        <pre class="json-preview">{{ prettyJSON(info.args ?? info.arg) }}</pre>
      </div>
    </el-drawer>

    <el-dialog v-model="triggerVisible" title="立即执行 RPC 作业" width="620px" draggable>
      <el-alert
        title="本次执行使用下方参数，不会修改作业已保存的默认参数。"
        type="info"
        :closable="false"
        show-icon
      />
      <el-form :model="triggerForm" label-position="top" class="trigger-form">
        <div class="form-grid">
          <el-form-item label="作业">{{ triggerForm.name }}</el-form-item>
          <el-form-item label="目标应用">{{ triggerForm.app }}</el-form-item>
        </div>
        <el-form-item label="调用路径">{{ triggerForm.uri }}</el-form-item>
        <el-form-item label="本次调用参数">
          <el-input v-model="triggerForm.argsText" type="textarea" :rows="10" class="code-input" spellcheck="false" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="triggerVisible = false">取消</el-button>
        <el-button type="primary" :loading="triggerLoading" @click="handleTriggerSubmit">确认执行</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style lang="scss" scoped>
.rpc-job-page {
  --rpc-primary: var(--el-color-primary);
  --rpc-surface: var(--el-bg-color);
  padding-bottom: 24px;
}

.rpc-job-hero {
  position: relative;
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 24px;
  margin-bottom: 16px;
  padding: 24px 28px;
  overflow: hidden;
  color: #fff;
  border-radius: 14px;
  background:
    radial-gradient(circle at 85% -20%, rgba(255, 255, 255, .22), transparent 34%),
    linear-gradient(120deg, #25405f, #35648a 58%, #4d7d91);

  &::after {
    position: absolute;
    right: 24%;
    bottom: -68px;
    width: 220px;
    height: 150px;
    content: '';
    border: 1px solid rgba(255, 255, 255, .2);
    border-radius: 50%;
    transform: rotate(-22deg);
  }

  h2 {
    margin: 4px 0 6px;
    font-size: 24px;
    letter-spacing: .02em;
  }

  p {
    margin: 0;
    color: rgba(255, 255, 255, .78);
  }
}

.rpc-job-hero__eyebrow {
  color: rgba(255, 255, 255, .58);
  font-size: 11px;
  font-weight: 700;
  letter-spacing: .16em;
}

.rpc-job-summary {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12px;
  margin-bottom: 16px;
}

.summary-card {
  position: relative;
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  min-height: 112px;
  padding: 16px 18px;
  color: var(--el-text-color-primary);
  text-align: left;
  cursor: pointer;
  background: var(--el-bg-color);
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 12px;
  box-shadow: 0 4px 18px rgba(31, 54, 82, .04);
  transition: transform .18s ease, border-color .18s ease, box-shadow .18s ease;

  &::before {
    position: absolute;
    top: 18px;
    right: 16px;
    width: 8px;
    height: 8px;
    content: '';
    border-radius: 50%;
    background: var(--el-color-primary);
  }

  &:hover,
  &.active {
    border-color: var(--el-color-primary-light-5);
    box-shadow: 0 8px 24px rgba(31, 54, 82, .09);
    transform: translateY(-1px);
  }

  span {
    color: var(--el-text-color-secondary);
    font-size: 13px;
  }

  strong {
    margin: 5px 0 3px;
    font-size: 28px;
    font-weight: 700;
    line-height: 1.1;
  }

  small {
    color: var(--el-text-color-placeholder);
  }
}

.summary-card--active::before {
  background: var(--el-color-success);
}

.summary-card--paused::before {
  background: var(--el-color-warning);
}

.summary-card--empty::before {
  background: var(--el-text-color-placeholder);
}

.selection-tip {
  color: var(--el-text-color-secondary);
  font-size: 12px;
}

.job-identity {
  display: flex;
  flex-direction: column;
  gap: 5px;
}

.job-identity__name {
  display: flex;
  align-items: center;
  gap: 8px;
  font-weight: 600;
}

.job-identity__group {
  color: var(--el-text-color-secondary);
  font-size: 12px;
}

.expression-list {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.expression-more {
  color: var(--el-text-color-secondary);
  font-size: 12px;
  line-height: 24px;
}

.muted {
  color: var(--el-text-color-placeholder);
}

.job-expand {
  padding: 6px 20px 14px;
}

.job-expand__section {
  margin-top: 12px;
}

.job-expand__title,
.info-section__title {
  margin-bottom: 8px;
  color: var(--el-text-color-regular);
  font-size: 13px;
  font-weight: 600;
}

.job-expand pre,
.json-preview {
  max-height: 280px;
  margin: 0;
  padding: 12px 14px;
  overflow: auto;
  color: #d8e7f4;
  font-family: 'JetBrains Mono', Consolas, monospace;
  font-size: 12px;
  line-height: 1.65;
  white-space: pre-wrap;
  word-break: break-word;
  background: #1f2937;
  border-radius: 8px;
}

.drawer-subtitle {
  margin: 4px 0 0;
  color: var(--el-text-color-secondary);
  font-size: 12px;
  font-weight: 400;
}

.form-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 0 16px;
}

.form-label-with-action {
  display: flex;
  align-items: center;
  justify-content: space-between;
  width: 100%;
}

.code-input :deep(textarea) {
  font-family: 'JetBrains Mono', Consolas, monospace;
  font-size: 12px;
  line-height: 1.65;
}

.expression-editor {
  display: flex;
  flex-direction: column;
  gap: 10px;
  width: 100%;
}

.expression-row {
  display: grid;
  grid-template-columns: 24px minmax(0, 1fr) 42px;
  gap: 8px;
  align-items: center;
}

.expression-index {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 24px;
  height: 24px;
  color: var(--el-color-primary);
  font-size: 12px;
  background: var(--el-color-primary-light-9);
  border-radius: 50%;
}

.info-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 18px;
  padding: 16px 18px;
  background: var(--el-fill-color-lighter);
  border-radius: 10px;
}

.info-head__name {
  font-size: 18px;
  font-weight: 650;
  word-break: break-all;
}

.info-head__group {
  margin-top: 4px;
  color: var(--el-text-color-secondary);
  font-size: 12px;
}

.info-section {
  margin-top: 20px;
}

.trigger-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.trigger-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 12px 14px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 9px;
}

.trigger-item__main {
  min-width: 0;
}

.trigger-item__expression {
  overflow: hidden;
  color: var(--el-text-color-primary);
  font-family: Consolas, monospace;
  font-size: 12px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.trigger-item__meta {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-top: 6px;
  color: var(--el-text-color-secondary);
  font-size: 12px;
}

.trigger-form {
  margin-top: 16px;
}

@media (max-width: 980px) {
  .rpc-job-summary {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .rpc-job-hero {
    align-items: flex-start;
    flex-direction: column;
  }
}

@media (max-width: 640px) {
  .rpc-job-summary,
  .form-grid {
    grid-template-columns: 1fr;
  }

  .rpc-job-hero {
    padding: 20px;
  }
}
</style>
