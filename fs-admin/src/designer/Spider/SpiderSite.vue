<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import type { FormInstance, TableInstance } from 'element-plus';
import RouteUtil from '@/utils/RouteUtil'
import { useRoute, useRouter } from 'vue-router';
import SiteApi from '@/api/spider/SiteApi';
import ApiUtil from '@/utils/ApiUtil';
import TableUtil from '@/utils/TableUtil';
import SpiderBrowserPolicy from '@/designer/Spider/SpiderBrowserPolicy.vue';
import SpiderRequestModeSwitch from '@/designer/Spider/SpiderRequestModeSwitch.vue';

const model: any = defineModel()

const route = useRoute()
const router = useRouter()
const tableRef = ref<TableInstance>()
const loading = ref(false)
const searchable = ref(true)
const columns = ref([
  { prop: 'id', label: 'ID' },
  { prop: 'name', label: '名称' },
  { prop: 'domain', label: '域名' },
  { prop: 'charset', label: '页面编码' },
  { prop: 'collection', label: '数据存储' },
  { prop: 'bucket', label: '文件存储' },
  { prop: 'retainQuery', label: '保留参数' },
  { prop: 'retainAnchor', label: '保留锚点' },
  { prop: 'connectTimeout', label: '连接超时' },
  { prop: 'socketTimeout', label: '执行超时' },
  { prop: 'browserWaitUntil', label: '页面就绪条件', hide: true },
  { prop: 'browserWaitSelector', label: '等待元素', hide: true },
  { prop: 'browserTimeout', label: '浏览器超时', hide: true },
  { prop: 'iterateCount', label: '翻页深度' },
  { prop: 'retryCount', label: '重试次数' },
  { prop: 'description', label: '描述', hide: true },
  { prop: 'sort', label: '排序' },
  { prop: 'statusText', label: '状态' },
])
const config = ref({
  ready: false,
  status: {},
  fetchModes: {},
  browserWaitModes: {},
})
const browserMode = computed(() => form.value.fetchMode === 'browser')
const rows = ref([])
const filterRef = ref<FormInstance>()
const filters = ref(RouteUtil.query2filter(route, { advanced: false }))
const pagination = ref(RouteUtil.pagination(filters.value))
const selection: any = ref([])
const handleRefresh = (filter2query: boolean, keepPage: boolean) => {
  tableRef.value?.clearSelection()
  Object.assign(filters.value, RouteUtil.pagination2filter(pagination.value, keepPage), { templateId: model.value.id })
  filter2query && RouteUtil.filter2query(route, router, filters.value)
  loading.value = true
  SiteApi.list(filters.value).then((result: any) => {
    RouteUtil.result2pagination(pagination.value, result)
    rows.value = result.data.rows
  }).catch(() => {}).finally(() => {
    loading.value = false
  })
}
onMounted(() => {
  handleRefresh(false, true)
  SiteApi.config().then((result: any) => {
    Object.assign(config.value, { ready: true }, ApiUtil.data(result))
  }).catch(() => {})
})
const infoVisible = ref(false)
const infoLoading = ref(false)
const formVisible = ref(false)
const formLoading = ref(false)
const form: any = ref({})
const formRef: any = ref<FormInstance>()
const rules = ref({
  name: [{ required: true, message: '请输入名称', trigger: 'blur' }],
  domain: [{ required: true, message: '请输入域名', trigger: 'blur' }],
  status: [{ required: true, message: '请选择状态', trigger: 'change' }]
})
const handleAdd = () => {
  form.value = {
    templateId: model.value.id,
    status: '1',
    fetchMode: 'http',
    browserWaitUntil: 'networkidle',
    browserWaitSelector: '',
    browserTimeout: 30000,
  }
  formVisible.value = true
}
const handleShow = (scope: any) => {
  form.value = Object.assign({}, scope.row)
  infoVisible.value = true
}
const handleReload = () => {
  infoLoading.value = true
  SiteApi.info({ id: form.value.id }).then(result => {
    Object.assign(form.value, ApiUtil.data(result))
  }).catch(() => {}).finally(() => {
    infoLoading.value = false
  })
}
const handleEdit = (scope: any) => {
  form.value = Object.assign({}, scope.row, {
    status: scope.row.status + '',
    fetchMode: scope.row.fetchMode || 'http',
    browserWaitUntil: scope.row.browserWaitUntil || 'networkidle',
    browserWaitSelector: scope.row.browserWaitSelector || '',
    browserTimeout: scope.row.browserTimeout || 30000,
  })
  formVisible.value = true
}
const handleSubmit = () => {
  formRef.value?.validate((valid: boolean) => {
    if (!valid || formLoading.value) return
    formLoading.value = true
    SiteApi.save(form.value, { success: true }).then(result => {
      handleRefresh(false, true)
      formVisible.value = false
    }).catch(() => {}).finally(() => {
      formLoading.value = false
    })
  })
}
const handleDelete = () => {
  TableUtil.selection(selection.value).then((ids: any) => {
    loading.value = true
    SiteApi.delete(ids, { success: true }).then(() => {
      handleRefresh(false, true)
    }).catch(() => {
      loading.value = false
    })
  }).catch(() => {})
}
</script>

<template>
  <el-card :bordered="false" shadow="never" class="fs-table-search" v-show="searchable">
    <form-search ref="filterRef" :model="filters">
      <form-search-item label="名称" prop="name">
        <el-input v-model="filters.name" clearable />
      </form-search-item>
      <form-search-item label="域名" prop="domain">
        <el-input v-model="filters.domain" clearable />
      </form-search-item>
      <form-search-item label="状态" prop="status">
        <el-select v-model="filters.status" placeholder="请选择" clearable>
          <el-option v-for="(value, key) in config.status" :key="key" :value="key" :label="value" />
        </el-select>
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
        <button-add v-permit="'spider:site:add'" @click="handleAdd" />
        <button-delete v-permit="'spider:site:delete'" :disabled="selection.length === 0" @click="handleDelete" />
      </el-space>
      <el-space>
        <button-search @click="searchable = !searchable" />
        <button-refresh @click="handleRefresh(true, true)" :loading="loading" />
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
      <el-table-column type="selection" />
      <TableColumn :columns="columns">
      </TableColumn>
      <el-table-column label="操作">
        <template #default="scope">
          <el-button link @click="handleEdit(scope)" v-permit="'spider:site:modify'">编辑</el-button>
        </template>
      </el-table-column>
    </el-table>
    <TablePagination v-model="pagination" :loading="loading" @change="handleRefresh(true, true)" />
  </el-card>
  <el-drawer v-model="formVisible" :close-on-click-modal="false" :show-close="false" :destroy-on-close="true" size="640px">
    <template #header="{ close, titleId, titleClass }">
      <h4 :id="titleId" :class="titleClass">站点配置</h4>
      <el-space>
        <el-button type="primary" @click="handleSubmit" :loading="formLoading">保存</el-button>
        <el-button @click="close">取消</el-button>
      </el-space>
    </template>
    <el-form ref="formRef" :model="form" :rules="rules" label-width="96px" class="site-form">
      <layout-heading title="基础信息">
        <template #extra>
          <SpiderRequestModeSwitch v-model="form" :modes="config.fetchModes" />
        </template>
      </layout-heading>
      <div class="form-grid">
        <el-form-item label="站点名称" prop="name">
          <el-input v-model="form.name" placeholder="请输入站点名称" />
        </el-form-item>
        <el-form-item label="站点域名" prop="domain">
          <el-input v-model="form.domain" placeholder="* 为默认兜底策略" />
        </el-form-item>
        <el-form-item label="状态" prop="status">
          <el-select v-model="form.status" placeholder="请选择">
            <el-option v-for="(value, key) in config.status" :key="key" :value="key" :label="value" />
          </el-select>
        </el-form-item>
        <el-form-item label="排序">
          <el-input-number v-model="form.sort" />
        </el-form-item>
        <el-form-item label="描述" class="span-2">
          <el-input v-model="form.description" type="textarea" :rows="2" placeholder="站点用途或采集说明" />
        </el-form-item>
      </div>

      <div v-if="browserMode" class="browser-policy-section">
        <layout-heading title="浏览器页面就绪策略" description="当前域名下的页面完成渲染后再进入解析" />
        <SpiderBrowserPolicy v-model="form" :wait-modes="config.browserWaitModes" />
      </div>

      <layout-heading title="抓取与存储" />
      <div class="form-grid">
        <el-form-item label="页面编码">
          <el-input v-model="form.charset" placeholder="默认 UTF-8" />
        </el-form-item>
        <el-form-item label="数据存储">
          <el-input v-model="form.collection" placeholder="Mongo 集合名称" />
        </el-form-item>
        <el-form-item label="文件存储" class="span-2">
          <el-input v-model="form.bucket" placeholder="S3/MinIO 对象存储桶名称" />
        </el-form-item>
        <el-form-item label="链接处理" class="span-2">
          <el-checkbox v-model="form.retainQuery">保留请求参数</el-checkbox>
          <el-checkbox v-model="form.retainAnchor">保留锚点信息</el-checkbox>
        </el-form-item>
      </div>

      <layout-heading title="运行限制" />
      <div class="form-grid form-grid-last">
        <el-form-item label="连接超时">
          <div class="number-with-unit">
            <el-input-number v-model="form.connectTimeout" :min="0" />
            <span class="unit">毫秒</span>
          </div>
        </el-form-item>
        <el-form-item label="执行超时">
          <div class="number-with-unit">
            <el-input-number v-model="form.socketTimeout" :min="0" />
            <span class="unit">毫秒</span>
          </div>
        </el-form-item>
        <el-form-item label="翻页深度">
          <el-input-number v-model="form.iterateCount" :min="0" />
        </el-form-item>
        <el-form-item label="重试次数">
          <el-input-number v-model="form.retryCount" :min="0" />
        </el-form-item>
      </div>
    </el-form>
  </el-drawer>
</template>

<style lang="scss" scoped>
.browser-policy-section {
  margin-bottom: 20px;
}

.form-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  column-gap: 18px;
}

.site-form .form-grid :deep(.el-form-item) {
  min-width: 0;
  /* 校验提示绝对定位在控件下方，需要保留下边距，避免被下一行控件遮挡 */
  margin-bottom: 24px;
}

.form-grid :deep(.el-input-number),
.form-grid :deep(.el-select) {
  width: 100%;
}

.span-2 {
  grid-column: 1 / -1;
}

.unit {
  flex: none;
  color: var(--el-text-color-secondary);
  font-size: 12px;
}

.number-with-unit {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
}

.site-form .form-grid-last :deep(.el-form-item) {
  margin-bottom: 4px;
}

@media (max-width: 720px) {
  .form-grid {
    grid-template-columns: 1fr;
  }

  .span-2 {
    grid-column: auto;
  }
}
</style>
