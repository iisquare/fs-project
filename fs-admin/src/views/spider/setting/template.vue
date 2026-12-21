<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue';
import type { FormInstance, TableInstance } from 'element-plus';
import RouteUtil from '@/utils/RouteUtil'
import { useRoute, useRouter } from 'vue-router';
import TemplateApi from '@/api/spider/TemplateApi';
import ApiUtil from '@/utils/ApiUtil';
import DateUtil from '@/utils/DateUtil';
import TableUtil from '@/utils/TableUtil';
import SpiderPanParams from '@/designer/Spider/SpiderPanParams.vue';
import SpiderSite from '@/designer/Spider/SpiderSite.vue';
import SpiderWhitelist from '@/designer/Spider/SpiderWhitelist.vue';
import SpiderBlacklist from '@/designer/Spider/SpiderBlacklist.vue';
import RateApi from '@/api/spider/RateApi';
import ElementUtil from '@/utils/ElementUtil';
import SpiderPlanParams from '@/designer/Spider/SpiderPlanParams.vue';
import SpiderPage from '@/designer/Spider/SpiderPage.vue';
import SpiderIntercept from '@/designer/Spider/SpiderIntercept.vue';
import ProxyApi from '@/api/spider/ProxyApi';

const route = useRoute()
const router = useRouter()
const tableRef = ref<TableInstance>()
const loading = ref(false)
const searchable = ref(true)
const columns = ref([
  { prop: 'id', label: 'ID' },
  { prop: 'name', label: '模板名称' },
  { prop: 'typeText', label: '采集方式' },
  { prop: 'maxThreads', label: '最大线程' },
  { prop: 'rateInfo.name', label: '请求频率' },
  { prop: 'rateInfo.parallelByKey', label: '并行度' },
  { prop: 'rateInfo.concurrent', label: '并发数' },
  { prop: 'rateInfo.intervalMillisecond', label: '并发间隔' },
  { prop: 'proxyInfo.name', label: '代理分组' },
  { prop: 'proxyMode', label: '代理模式', hide: true },
  { prop: 'stateMode', label: '状态保持', hide: true },
  { prop: 'priority', label: '优先级', hide: true },
  { prop: 'minHalt', label: '最小停顿间隔', hide: true },
  { prop: 'maxHalt', label: '最大停顿间隔', hide: true },
  { prop: 'description', label: '描述', hide: true },
  { prop: 'sort', label: '排序' },
  { prop: 'statusText', label: '状态', hide: true  },
  { prop: 'publishedTime', label: '发布时间', formatter: DateUtil.render },
  { prop: 'createdTime', label: '创建时间', formatter: DateUtil.render, hide: true },
  { prop: 'updatedTime', label: '修改时间', formatter: DateUtil.render, hide: true },
])
const config: any = ref({
  ready: false,
  sorts: {},
  status: {},
  types: {},
  proxyGroups: [],
  proxyModes: {
    none: '不使用代理',
    rotate: '每个任务轮换',
    sticky: '粘性代理',
  },
  stateModes: {
    none: '不保持',
    template: '按模板保持',
    task: '按任务保持',
  },
})
const rows = ref([])
const filterRef = ref<FormInstance>()
const filters = ref(RouteUtil.query2filter(route, { advanced: false }))
const pagination = ref(RouteUtil.pagination(filters.value))
const selection: any = ref([])
const handleRefresh = (filter2query: boolean, keepPage: boolean) => {
  tableRef.value?.clearSelection()
  Object.assign(filters.value, RouteUtil.pagination2filter(pagination.value, keepPage))
  filter2query && RouteUtil.filter2query(route, router, filters.value)
  loading.value = true
  TemplateApi.list(filters.value).then((result: any) => {
    RouteUtil.result2pagination(pagination.value, result)
    rows.value = result.data.rows
  }).catch(() => {}).finally(() => {
    loading.value = false
  })
}
onMounted(() => {
  handleRefresh(false, true)
  TemplateApi.config().then((result: any) => {
    Object.assign(config.value, { ready: true }, ApiUtil.data(result))
  }).catch(() => {})
  ProxyApi.groupOptions().then((result: any) => {
    config.value.proxyGroups = ApiUtil.data(result) || []
  }).catch(() => {})
})
const infoVisible = ref(false)
const infoLoading = ref(false)
const active = ref('params')
const formVisible = ref(false)
const formLoading = ref(false)
const form: any = ref({})
const proxyGroupId = computed<number | undefined>({
  get: () => {
    const value = Number(form.value.proxyGroupId)
    return value > 0 ? value : undefined
  },
  set: (value) => {
    form.value.proxyGroupId = value || 0
  },
})
const collectExternalLinks = computed({
  get: () => {
    const value = form.value.params?.collectExternalLinks
    if (value === undefined || value === null) return true
    return ['1', 'true'].includes(String(value).toLowerCase())
  },
  set: (value: boolean) => {
    form.value.params = Object.assign({}, form.value.params, { collectExternalLinks: value })
  },
})
const externalLinkApplicable = computed(() => ['broad', 'smart'].includes(form.value.type))
const externalLinkHelp = computed(() => {
  if (!externalLinkApplicable.value) return '仅泛采集、智能采集适用'
  return collectExternalLinks.value ? '跟随白名单范围内的外链页面' : '仅采集种子链接同主机名的页面'
})
const stateModeHelp = computed(() => {
  switch (form.value.stateMode) {
    case 'template':
      return '同一模板的请求共用一份状态，适合跨页面登录流程；同一时间仅执行一个任务。'
    case 'task':
      return '每个任务独立保存状态，适合并发采集以及同一任务重试。'
    default:
      return '不保存登录状态；选择代理分组后，可配置任务级代理策略。'
  }
})
const handleProxyGroupChange = (value: any) => {
  if (!value) {
    form.value.proxyMode = 'none'
  } else if (form.value.stateMode !== 'none') {
    form.value.proxyMode = 'sticky'
  } else if (form.value.proxyMode === 'none') {
    form.value.proxyMode = 'rotate'
  }
}
const handleStateModeChange = (value: string) => {
  if (value !== 'none') form.value.proxyMode = 'sticky'
}
watch(() => form.value.type, (type, previous) => {
  if (formVisible.value && type !== previous) active.value = 'params'
})
const formRef: any = ref<FormInstance>()
const rules = ref({
  name: [{ required: true, message: '请输入模板名称', trigger: 'blur' }],
  type: [{ required: true, message: '请选择采集方式', trigger: 'change' }],
  status: [{ required: true, message: '请选择状态', trigger: 'change' }]
})
const handleAdd = () => {
  form.value = {
    status: '1',
    params: {},
    proxyGroupId: 0,
    proxyMode: 'none',
    stateMode: 'none',
    stateTtl: 0,
  }
  active.value = 'params'
  formVisible.value = true
}
const handleShow = (scope: any) => {
  form.value = Object.assign({}, scope.row)
  active.value = 'params'
  infoVisible.value = true
}
const handleReload = () => {
  infoLoading.value = true
  TemplateApi.info({ id: form.value.id }).then(result => {
    Object.assign(form.value, ApiUtil.data(result))
  }).catch(() => {}).finally(() => {
    infoLoading.value = false
  })
}
const handleEdit = (scope: any) => {
  form.value = Object.assign({}, scope.row, {
    status: scope.row.status + '',
    proxyGroupId: scope.row.proxyGroupId || 0,
    proxyMode: scope.row.proxyMode || 'none',
    stateMode: scope.row.stateMode || 'none',
    stateTtl: scope.row.stateTtl || 0,
  })
  active.value = 'params'
  formVisible.value = true
}
const handlePublish = (scope: any) => {
  TemplateApi.publish(scope.row, { success: true }).then(result => {
    handleRefresh(false, true)
  }).catch(() => {})
}
const handleSubmit = () => {
  formRef.value?.validate((valid: boolean) => {
    if (!valid || formLoading.value) return
    formLoading.value = true
    TemplateApi.save(form.value, { success: true }).then((result: any) => {
      form.value = Object.assign({}, result.data, {
        status: String(result.data.status),
      })
      handleRefresh(false, true)
    }).catch(() => {}).finally(() => {
      formLoading.value = false
    })
  })
}
const handleDelete = () => {
  TableUtil.selection(selection.value).then((ids: any) => {
    loading.value = true
    TemplateApi.delete(ids, { success: true }).then(() => {
      handleRefresh(false, true)
    }).catch(() => {
      loading.value = false
    })
  }).catch(() => {})
}
const handleClear = (scope: any) => {
  ElementUtil.confirm(`确定清理'${scope.row.name}'配置？`).then(() => {
    TemplateApi.clear({ id: scope.row.id }, { success: true }).then(() => {
      handleRefresh(false, true)
    }).catch(() => {})
  }).catch(() => {})
}
</script>

<template>
  <el-card :bordered="false" shadow="never" class="fs-table-search" v-show="searchable">
    <form-search ref="filterRef" :model="filters">
      <form-search-item label="模板名称" prop="name">
        <el-input v-model="filters.name" clearable />
      </form-search-item>
      <form-search-item label="采集方式" prop="type">
        <el-select v-model="filters.type" placeholder="请选择" clearable>
          <el-option v-for="(value, key) in config.types" :key="key" :value="key" :label="value" />
        </el-select>
      </form-search-item>
      <form-search-item label="请求频率" prop="rateId">
        <form-select v-model="filters.rateId" :callback="RateApi.list" clearable />
      </form-search-item>
      <form-search-item actions>
        <el-button type="primary" @click="handleRefresh(true, false)" :loading="loading">查询</el-button>
        <el-button @click="filterRef?.resetFields()">重置</el-button>
      </form-search-item>
    </form-search>
  </el-card>
  <el-card :bordered="false" shadow="never" class="fs-table-card">
    <div class="fs-table-toolbar flex-between">
      <el-space>
        <button-add v-permit="'spider:template:add'" @click="handleAdd" />
        <button-delete v-permit="'spider:template:delete'" :disabled="selection.length === 0" @click="handleDelete" />
      </el-space>
      <el-space>
        <button-search @click="searchable = !searchable" />
        <button-refresh @click="handleRefresh(true, true)" :loading="loading" />
        <TableColumnSetting v-model="columns" :table="tableRef" :loading="loading" />
        <TableSort v-model="filters.sort" :columns="columns" :sortable="config.sorts" :loading="loading" @change="handleRefresh(true, true)" />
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
      <el-table-column type="selection" />
      <TableColumn :columns="columns">
      </TableColumn>
      <el-table-column label="操作">
        <template #default="scope">
          <el-button link @click="handlePublish(scope)" :disabled="scope.row.status !== 1">发布</el-button>
          <el-button link @click="handleClear(scope)" :disabled="scope.row.status !== 1">清理</el-button>
          <el-button link @click="handleEdit(scope)" v-permit="'spider:template:modify'">配置</el-button>
        </template>
      </el-table-column>
    </el-table>
    <TablePagination v-model="pagination" :loading="loading" @change="handleRefresh(true, true)" />
  </el-card>
  <el-drawer v-model="formVisible" :close-on-click-modal="false" :show-close="false" :destroy-on-close="true" size="80%" class="template-editor-drawer">
    <template #header="{ close, titleId, titleClass }">
      <div class="editor-header">
        <div class="editor-heading">
          <h4 :id="titleId" :class="titleClass">{{ form.id ? '编辑采集模板' : '新建采集模板' }}</h4>
          <p>按类别配置模板属性、运行资源与采集规则，保存后可发布生效。</p>
        </div>
        <el-space :size="8">
          <el-button type="primary" @click="handleSubmit" :loading="formLoading">保存</el-button>
          <el-button @click="close">关闭</el-button>
        </el-space>
      </div>
    </template>
    <el-form ref="formRef" :model="form" :rules="rules" label-position="top" class="template-config-form">
      <section class="config-section">
        <header class="section-heading">
          <div>
            <h5>基础信息</h5>
            <p>定义模板的用途、采集方式和列表展示信息。采集方式创建后不可修改。</p>
          </div>
        </header>
        <div class="section-content">
          <el-row :gutter="16">
            <el-col :xs="24" :sm="12" :lg="8">
              <el-form-item label="模板名称" prop="name">
                <el-input v-model="form.name" maxlength="255" placeholder="例如：新闻资讯采集" />
              </el-form-item>
            </el-col>
            <el-col :xs="24" :sm="6" :lg="5">
              <el-form-item label="采集方式" prop="type">
                <el-select v-model="form.type" :disabled="!!form.id" placeholder="请选择" class="full-width">
                  <el-option v-for="(value, key) in config.types" :key="key" :value="key" :label="value" />
                </el-select>
              </el-form-item>
            </el-col>
            <el-col :xs="24" :sm="6" :lg="4">
              <el-form-item label="状态" prop="status">
                <el-select v-model="form.status" placeholder="请选择" class="full-width">
                  <el-option v-for="(value, key) in config.status" :key="key" :value="key" :label="value" />
                </el-select>
              </el-form-item>
            </el-col>
            <el-col :xs="24" :sm="24" :lg="7">
              <el-form-item label="描述">
                <el-input v-model="form.description" maxlength="500" placeholder="说明模板用途、负责团队或注意事项" />
              </el-form-item>
            </el-col>
          </el-row>
        </div>
      </section>

      <section class="config-section">
        <header class="section-heading">
          <div>
            <h5>采集与并发</h5>
            <p>控制链接发现范围、同时运行的线程数量和请求频率。</p>
          </div>
        </header>
        <div class="section-content">
          <el-row :gutter="16">
            <el-col :xs="24" :md="12" :lg="10">
              <el-form-item label="采集外链">
                <div class="switch-field">
                  <el-switch v-model="collectExternalLinks" :disabled="!externalLinkApplicable" />
                  <span class="field-help" :class="{ 'is-disabled': !externalLinkApplicable }">{{ externalLinkHelp }}</span>
                </div>
              </el-form-item>
            </el-col>
            <el-col :xs="24" :sm="12" :lg="7">
              <el-form-item label="最大线程">
                <form-input-number v-model="form.maxThreads" placeholder="1" class="full-width" />
              </el-form-item>
            </el-col>
            <el-col :xs="24" :sm="12" :lg="7">
              <el-form-item label="请求频率">
                <form-select v-model="form.rateId" :callback="RateApi.list" clearable class="full-width" />
              </el-form-item>
            </el-col>
          </el-row>
        </div>
      </section>

      <section class="config-section">
        <header class="section-heading">
          <div>
            <h5>代理与会话</h5>
            <p>{{ stateModeHelp }}</p>
          </div>
        </header>
        <div class="section-content">
          <el-row :gutter="16">
            <el-col :xs="24" :md="12" :lg="6">
              <el-form-item label="代理分组">
                <el-select v-model="proxyGroupId" clearable placeholder="不使用代理" class="full-width" @change="handleProxyGroupChange">
                  <el-option v-for="item in config.proxyGroups" :key="item.id" :value="item.id" :label="item.name" />
                </el-select>
              </el-form-item>
            </el-col>
            <el-col :xs="24" :md="12" :lg="6">
              <el-form-item label="代理策略">
                <el-select v-model="form.proxyMode" :disabled="!proxyGroupId || form.stateMode !== 'none'" class="full-width">
                  <el-option v-for="(label, key) in config.proxyModes" :key="key" :value="key" :label="label" />
                </el-select>
              </el-form-item>
            </el-col>
            <el-col :xs="24" :md="12" :lg="6">
              <el-form-item label="状态保持">
                <el-select v-model="form.stateMode" :disabled="!proxyGroupId" class="full-width" @change="handleStateModeChange">
                  <el-option v-for="(label, key) in config.stateModes" :key="key" :value="key" :label="label" />
                </el-select>
              </el-form-item>
            </el-col>
            <el-col :xs="24" :md="12" :lg="6">
              <el-form-item label="状态有效期">
                <div class="field-with-unit">
                  <form-input-number v-model="form.stateTtl" :disabled="!proxyGroupId || form.stateMode === 'none'" class="number-control" />
                  <span>秒</span>
                </div>
              </el-form-item>
            </el-col>
          </el-row>
        </div>
      </section>

      <section class="config-section">
        <header class="section-heading">
          <div>
            <h5>调度与排序</h5>
            <p>调整任务调度优先级、重新排队时的停顿区间，以及模板在列表中的顺序。</p>
          </div>
        </header>
        <div class="section-content">
          <el-row :gutter="16">
            <el-col :xs="24" :sm="12" :lg="6">
              <el-form-item label="优先级">
                <form-input-number v-model="form.priority" placeholder="0" class="full-width" />
              </el-form-item>
            </el-col>
            <el-col :xs="24" :sm="12" :lg="6">
              <el-form-item label="最小停顿间隔">
                <div class="field-with-unit">
                  <form-input-number v-model="form.minHalt" placeholder="0" class="number-control" />
                  <span>毫秒</span>
                </div>
              </el-form-item>
            </el-col>
            <el-col :xs="24" :sm="12" :lg="6">
              <el-form-item label="最大停顿间隔">
                <div class="field-with-unit">
                  <form-input-number v-model="form.maxHalt" placeholder="0" class="number-control" />
                  <span>毫秒</span>
                </div>
              </el-form-item>
            </el-col>
            <el-col :xs="24" :sm="12" :lg="6">
              <el-form-item label="列表排序">
                <form-input-number v-model="form.sort" placeholder="0" class="full-width" />
              </el-form-item>
            </el-col>
          </el-row>
        </div>
      </section>

      <section class="config-section detail-section">
        <header class="section-heading">
          <div>
            <h5>采集配置</h5>
            <p>根据当前采集方式配置运行参数、站点范围或流程页面等详细规则。</p>
          </div>
        </header>
        <div class="detail-content">
          <el-tabs v-model="active" class="template-tabs">
            <el-tab-pane label="运行参数" name="params">
              <SpiderPanParams v-model="form.params" v-if="['broad', 'single', 'smart'].includes(form.type)" />
              <SpiderPlanParams v-model="form.params" :form="form" v-if="['plan'].includes(form.type)" />
              <el-empty v-if="!form.type" description="请先选择采集方式" :image-size="56" />
            </el-tab-pane>
            <el-tab-pane label="渠道站点" name="site" v-if="['broad', 'single', 'smart'].includes(form.type)">
              <SpiderSite v-model="form" />
            </el-tab-pane>
            <el-tab-pane label="白名单" name="whitelist" v-if="['broad', 'single', 'smart'].includes(form.type)">
              <el-alert
                type="warning"
                show-icon
                :closable="false"
                title="请至少配置一条已启用的白名单"
                description="泛采集、单页采集和智能采集会将白名单之外的链接过滤掉；白名单为空时，提交和自动发现的链接都不会进入采集队列。域名和路径均填写 * 表示允许全部链接，修改规则后需重新发布模板才会生效。"
                class="whitelist-alert" />
              <SpiderWhitelist v-model="form" />
            </el-tab-pane>
            <el-tab-pane label="黑名单" name="blacklist" v-if="['broad', 'single', 'smart'].includes(form.type)">
              <SpiderBlacklist v-model="form" />
            </el-tab-pane>
            <el-tab-pane label="流程页面" name="page" v-if="['plan'].includes(form.type)">
              <SpiderPage v-model="form" />
            </el-tab-pane>
            <el-tab-pane label="拦截器" name="intercept">
              <SpiderIntercept v-model="form" />
            </el-tab-pane>
          </el-tabs>
        </div>
      </section>
    </el-form>
  </el-drawer>
</template>

<style lang="scss" scoped>
.field-help {
  width: 100%;
  margin-top: 2px;
  color: var(--el-text-color-secondary);
  font-size: 12px;
  line-height: 1.4;
}

.field-help.is-disabled {
  color: var(--el-text-color-placeholder);
}

.full-width {
  width: 100%;
}

.switch-field {
  display: flex;
  align-items: center;
  width: 100%;
  min-height: 32px;
  gap: 8px;

  .field-help {
    width: auto;
    margin-top: 0;
  }
}

.field-with-unit {
  display: flex;
  align-items: center;
  width: 100%;
  gap: 6px;

  > span {
    flex: none;
    color: var(--el-text-color-secondary);
    font-size: 13px;
  }
}

.number-control {
  flex: 1;
  min-width: 0;
}

.template-editor-drawer {
  :deep(.el-drawer__header) {
    margin: 0;
    padding: 12px 16px;
    border-bottom: 1px solid var(--el-border-color-lighter);
    background: var(--el-bg-color);
  }

  :deep(.el-drawer__body) {
    padding: 12px 16px 20px;
    background: var(--el-fill-color-lighter);
  }
}

.editor-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  width: 100%;
  gap: 16px;
}

.editor-heading {
  min-width: 0;

  h4 {
    margin: 0;
    color: var(--el-text-color-primary);
    font-size: 16px;
    font-weight: 600;
    line-height: 1.4;
  }

  p {
    margin: 1px 0 0;
    color: var(--el-text-color-secondary);
    font-size: 12px;
    line-height: 1.4;
  }
}

.template-config-form {
  width: 100%;

  :deep(.el-form-item) {
    margin-bottom: 12px;
  }

  :deep(.el-form-item__label) {
    padding-bottom: 2px;
    color: var(--el-text-color-regular);
    font-weight: 500;
  }
}

.config-section {
  margin-bottom: 10px;
  overflow: hidden;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 8px;
  background: var(--el-bg-color);
}

.section-heading {
  display: flex;
  align-items: baseline;
  flex-wrap: wrap;
  padding: 9px 14px;
  gap: 1px 12px;
  border-bottom: 1px solid var(--el-border-color-extra-light);
  background: linear-gradient(90deg, var(--el-fill-color-light), var(--el-bg-color));

  h5 {
    margin: 0;
    color: var(--el-text-color-primary);
    font-size: 13px;
    font-weight: 600;
    line-height: 1.4;
    white-space: nowrap;
  }

  p {
    margin: 0;
    color: var(--el-text-color-secondary);
    font-size: 12px;
    line-height: 1.4;
  }
}

.section-content {
  padding: 12px 14px 0;
}

.detail-content {
  padding: 0 14px 10px;
}

.template-tabs {
  :deep(.el-tabs__header) {
    margin-bottom: 10px;
  }
}

.whitelist-alert {
  margin-bottom: 10px;
}

@media (max-width: 900px) {
  .editor-header {
    align-items: flex-start;
    flex-direction: column;
    gap: 12px;
  }
}
</style>
