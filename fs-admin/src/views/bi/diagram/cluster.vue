<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import type { FormInstance, TableInstance } from 'element-plus';
import { ElMessage } from 'element-plus';
import { useRoute, useRouter } from 'vue-router';
import RouteUtil from '@/utils/RouteUtil'
import ClusterApi from '@/api/bi/ClusterApi';
import ApiUtil from '@/utils/ApiUtil';
import TableUtil from '@/utils/TableUtil';

const route = useRoute()
const router = useRouter()
const tableRef = ref<TableInstance>()
const loading = ref(false)
const searchable = ref(true)
const columns = ref([
  { prop: 'id', label: 'ID' },
  { prop: 'name', label: '集群名称' },
  { prop: 'engineText', label: '计算引擎' },
  { prop: 'summary', label: '连接地址' },
  { prop: 'sort', label: '排序' },
  { prop: 'statusText', label: '状态' },
  { prop: 'description', label: '描述', hide: true },
])
const config: any = ref({
  ready: false,
  status: {},
  engines: {},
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
  ClusterApi.list(filters.value).then((result: any) => {
    RouteUtil.result2pagination(pagination.value, result)
    rows.value = result.data.rows
  }).catch(() => {}).finally(() => {
    loading.value = false
  })
}
onMounted(() => {
  handleRefresh(false, true)
  ClusterApi.config().then((result: any) => {
    Object.assign(config.value, { ready: true }, ApiUtil.data(result))
  }).catch(() => {})
})

const formVisible = ref(false)
const formLoading = ref(false)
const formTestLoading = ref(false)
const testingId = ref<any>(null)
const form: any = ref({})
/** 各引擎的提交配置默认值 */
const defaultContent = (engine: string) => ({
  submitType: engine === 'flink' ? 'rest' : 'command',
  rest: '',
  jobmanager: engine === 'flink' ? '127.0.0.1:8081' : '',
  master: engine === 'spark' ? 'spark://127.0.0.1:7077' : '',
  webUi: '',
  home: engine === 'flink' ? '/opt/flink' : '/opt/spark',
  args: '',
  parallelism: 0,
  deployMode: 'cluster',
  conf: {},
})
const handleAdd = () => {
  form.value = { engine: 'spark', status: '1', sort: 0, description: '', content: defaultContent('spark') }
  formVisible.value = true
}
const handleEdit = (scope: any) => {
  form.value = Object.assign({}, scope.row, {
    status: String(scope.row.status),
    content: Object.assign(defaultContent(scope.row.engine), scope.row.content ?? {}),
  })
  formVisible.value = true
}
/** 切换引擎时刷新提交配置默认值，保留用户已填写的通用参数 */
const handleEngineChange = (engine: string) => {
  const base: any = form.value.content ?? {}
  form.value.content = Object.assign(defaultContent(engine), {
    rest: base.rest ?? '',
    webUi: base.webUi ?? '',
    args: base.args ?? '',
    parallelism: base.parallelism ?? 0,
    conf: base.conf ?? {},
  })
}
const confText = computed({
  get: () => JSON.stringify(form.value.content?.conf ?? {}, null, 2),
  set: (value: string) => {
    try {
      form.value.content.conf = value.trim() ? JSON.parse(value) : {}
    } catch (e) {
      // 非法JSON暂不写回，保留上次有效配置
    }
  },
})
const isFlink = computed(() => form.value.engine === 'flink')
const isRest = computed(() => form.value.content?.submitType === 'rest')
const isCommand = computed(() => form.value.content?.submitType === 'command')
const resourceApplicable = computed(() => isFlink.value || isCommand.value)
const submissionDescription = computed(() => {
  if (isCommand.value) {
    return '命令模式使用集群配置的安装目录和计算服务配置的作业 Jar；缺少配置时提交会直接失败。'
  }
  return isFlink.value
    ? 'REST 模式通过 Flink REST 提交，作业 Jar 由计算服务统一配置。'
    : 'REST 模式通过 Spark Standalone 提交服务提交，作业 Jar 由计算服务统一配置。'
})
const handleSubmit = () => {
  if (formLoading.value) return
  if (!form.value.name) return ElMessage.warning('请输入集群名称')
  if (!form.value.engine) return ElMessage.warning('请选择计算引擎')
  const content = form.value.content ?? {}
  if (!isFlink.value && !String(content.master ?? '').trim()) {
    return ElMessage.warning('请配置 Spark Master 地址')
  }
  if (isRest.value && !String(content.rest ?? '').trim()) {
    return ElMessage.warning('请配置 REST 地址')
  }
  if (isFlink.value && isCommand.value && !String(content.jobmanager ?? '').trim()) {
    return ElMessage.warning('Flink 命令行模式请配置 JobManager')
  }
  if (isFlink.value && isCommand.value && !String(content.rest ?? '').trim()) {
    return ElMessage.warning('Flink 命令行模式请配置 REST 查询地址')
  }
  if (isCommand.value && !String(content.home ?? '').trim()) {
    return ElMessage.warning('命令行模式请配置安装目录')
  }
  formLoading.value = true
  ClusterApi.save(form.value, { success: true }).then(() => {
    handleRefresh(false, true)
    formVisible.value = false
  }).catch(() => {}).finally(() => {
    formLoading.value = false
  })
}
const handleTest = (scope: any) => {
  if (testingId.value !== null) return
  testingId.value = scope.row.id
  ClusterApi.test({ engine: scope.row.engine, content: scope.row.content }, { success: true })
    .catch(() => {})
    .finally(() => {
      testingId.value = null
    })
}
const handleTestForm = () => {
  if (formTestLoading.value) return
  formTestLoading.value = true
  ClusterApi.test({ engine: form.value.engine, content: form.value.content }, { success: true })
    .catch(() => {})
    .finally(() => {
      formTestLoading.value = false
    })
}
const handleDelete = () => {
  TableUtil.selection(selection.value).then((ids: any) => {
    loading.value = true
    ClusterApi.delete(ids, { success: true }).then(() => {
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
      <form-search-item label="计算引擎" prop="engine">
        <el-select v-model="filters.engine" clearable placeholder="请选择">
          <el-option v-for="(value, key) in config.engines" :key="key" :value="key" :label="value" />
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
        <button-add v-permit="'bi:cluster:add'" @click="handleAdd" />
        <button-delete v-permit="'bi:cluster:delete'" :disabled="selection.length === 0" @click="handleDelete" />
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
      <TableColumn :columns="columns" />
      <el-table-column label="操作">
        <template #default="scope">
          <el-button
            link
            @click="handleTest(scope)"
            v-permit="'bi:cluster:'"
            :loading="testingId === scope.row.id"
            :disabled="testingId !== null && testingId !== scope.row.id"
          >连接测试</el-button>
          <el-button link @click="handleEdit(scope)" v-permit="'bi:cluster:modify'">编辑</el-button>
        </template>
      </el-table-column>
    </el-table>
    <TablePagination v-model="pagination" :loading="loading" @change="handleRefresh(true, true)" />
  </el-card>
  <el-drawer v-model="formVisible" :close-on-click-modal="false" :show-close="false" :destroy-on-close="true" size="60%" resizable>
    <template #header="{ close, titleId, titleClass }">
      <h4 :id="titleId" :class="titleClass">{{ '集群' + (form.id ? ('修改 - ' + form.id) : '添加') }}</h4>
      <el-space>
        <el-button plain @click="handleTestForm" :loading="formTestLoading">连接测试</el-button>
        <el-button type="primary" @click="handleSubmit" :loading="formLoading">确定</el-button>
        <el-button @click="close">取消</el-button>
      </el-space>
    </template>
    <el-form :model="form" label-position="top" label-width="auto" class="cluster-form">
      <section class="cluster-form-section">
        <header class="cluster-form-section__head">
          <strong>基础信息</strong>
          <span>定义集群名称、计算引擎和启停状态。</span>
        </header>
        <div class="cluster-form-grid">
          <el-form-item label="集群名称">
            <el-input v-model="form.name" placeholder="如 生产Flink集群" />
          </el-form-item>
          <el-form-item label="计算引擎">
            <el-select v-model="form.engine" placeholder="请选择" filterable @change="handleEngineChange">
              <el-option v-for="(value, key) in config.engines" :key="key" :value="key" :label="value" />
            </el-select>
          </el-form-item>
          <el-form-item label="状态">
            <el-select v-model="form.status">
              <el-option v-for="(value, key) in config.status" :key="key" :value="key" :label="value" />
            </el-select>
          </el-form-item>
          <el-form-item label="排序">
            <el-input-number v-model="form.sort" :controls="false" />
          </el-form-item>
          <el-form-item class="is-full" label="描述">
            <el-input type="textarea" v-model="form.description" placeholder="用途说明，选填" />
          </el-form-item>
        </div>
      </section>

      <section class="cluster-form-section">
        <header class="cluster-form-section__head">
          <strong>连接与提交</strong>
          <span>{{ submissionDescription }}</span>
        </header>
        <div class="cluster-form-grid">
          <el-form-item label="提交方式">
            <el-select v-model="form.content.submitType">
              <el-option value="command" label="命令行提交" />
              <el-option value="rest" label="REST 提交" />
            </el-select>
          </el-form-item>
          <el-form-item :label="isFlink ? '默认并行度' : '默认执行器数'">
            <el-input-number
              v-model="form.content.parallelism"
              :min="0"
              :controls="false"
              :disabled="!resourceApplicable"
              placeholder="留空由引擎决定"
            />
            <div class="field-tip">
              {{ resourceApplicable ? '0 表示由引擎默认策略决定' : '仅命令行提交使用' }}
            </div>
          </el-form-item>
          <el-form-item v-if="!isFlink" class="is-full" label="Master 地址">
            <el-input v-model="form.content.master" placeholder="spark://host:7077 / yarn / k8s://..." />
          </el-form-item>
          <el-form-item v-if="isFlink" class="is-full" label="JobManager 地址">
            <el-input
              v-model="form.content.jobmanager"
              :disabled="!isCommand"
              placeholder="host:8081"
            />
            <div class="field-tip">
              {{ isCommand ? '命令行提交使用的 JobManager 地址' : '仅命令行提交使用' }}
            </div>
          </el-form-item>
          <el-form-item
            class="is-full"
            :label="isFlink && isCommand ? 'REST 查询地址' : 'REST 地址'"
          >
            <el-input
              v-model="form.content.rest"
              :disabled="!isFlink && !isRest"
              :placeholder="isFlink ? 'http://host:8081' : 'http://host:6066'"
            />
            <div class="field-tip">
              {{ isFlink && isCommand ? '命令行提交用于查询作业状态' : (!isRest ? '仅 REST 提交使用' : 'REST 提交与状态查询地址') }}
            </div>
          </el-form-item>
          <el-form-item class="is-full" :label="isFlink ? 'Flink WebUI 地址' : 'Master WebUI'">
            <el-input
              v-model="form.content.webUi"
              :placeholder="isFlink ? 'http://host:8081' : 'http://host:8080'"
            />
            <div class="field-tip">
              {{ isFlink
                ? '用于生成作业与日志页链接；未配置时使用 REST 地址。'
                : '用于作业详情读取 Driver 的 stdout/stderr；未配置则无法查看运行日志。' }}
            </div>
          </el-form-item>
        </div>
      </section>

      <section class="cluster-form-section">
        <header class="cluster-form-section__head">
          <strong>命令运行配置</strong>
          <span>
            {{ isCommand
              ? '安装目录由当前集群提供，作业 Jar 由计算服务统一配置。'
              : '当前为 REST 提交，本组配置仅切换到命令行提交后生效。' }}
          </span>
        </header>
        <div class="cluster-form-grid">
          <el-form-item label="安装目录" :class="{ 'is-full': isFlink }">
            <el-input
              v-model="form.content.home"
              :disabled="!isCommand"
              :placeholder="isFlink ? '/opt/flink' : '/opt/spark'"
            />
            <div class="field-tip">
              必须是运行 web:spark/web:flink 的主机可访问的引擎根目录；提交时会执行
              {{ isFlink ? '${home}/bin/flink' : '${home}/bin/spark-submit' }}。
            </div>
          </el-form-item>
          <el-form-item v-if="!isFlink" label="部署模式">
            <el-select v-model="form.content.deployMode" :disabled="!isCommand">
              <el-option value="cluster" label="Cluster" />
              <el-option value="client" label="Client" />
            </el-select>
            <div class="field-tip">
              Cluster：Driver 运行在集群 Worker；Client：Driver 运行在运行本服务的主机。
            </div>
          </el-form-item>
        </div>
      </section>

      <section class="cluster-form-section">
        <header class="cluster-form-section__head">
          <strong>程序参数</strong>
          <span>附加参数和引擎扩展配置分别独占一行，便于阅读和维护。</span>
        </header>
        <div class="cluster-form-grid">
          <el-form-item class="is-full" label="附加参数">
            <el-input v-model="form.content.args" placeholder="追加的程序参数，选填" />
          </el-form-item>
          <el-form-item v-if="!isFlink" class="is-full" label="扩展配置">
            <el-input
              type="textarea"
              :rows="4"
              v-model="confText"
              placeholder='引擎附加配置，JSON格式，如 {"spark.executor.memory":"2g"}'
            />
          </el-form-item>
        </div>
      </section>
    </el-form>
  </el-drawer>
</template>

<style lang="scss" scoped>
.cluster-form {
  :deep(.fs-heading) {
    margin-top: 4px;
  }
  :deep(.el-alert) {
    margin-bottom: 6px;
  }
  :deep(.el-form-item) {
    min-width: 0;
    margin-bottom: 14px;
  }
  :deep(.el-form-item__label) {
    padding-bottom: 4px;
    color: var(--el-text-color-regular);
    line-height: 1.4;
  }
  :deep(.el-form-item__content) {
    align-items: stretch;
    flex-direction: column;
    flex-wrap: nowrap;
  }
  :deep(.el-input-number) {
    width: 100%;
  }
}
.cluster-form-section {
  margin-bottom: 16px;
  padding: 12px 14px 0;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 6px;
  background: var(--el-bg-color);

  &__head {
    display: flex;
    align-items: baseline;
    gap: 10px;
    margin-bottom: 12px;
    padding-bottom: 9px;
    border-bottom: 1px solid var(--el-border-color-extra-light);

    strong {
      flex: none;
      color: var(--el-text-color-primary);
      font-size: 13px;
      font-weight: 600;
    }
    span {
      min-width: 0;
      color: var(--el-text-color-secondary);
      font-size: 12px;
      line-height: 1.5;
    }
  }
}
.cluster-form-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 0 16px;
}
.cluster-form-grid .is-full {
  grid-column: 1 / -1;
}
.field-tip {
  width: 100%;
  margin-top: 4px;
  color: var(--el-text-color-secondary);
  font-size: 12px;
  line-height: 1.5;
}
@media (max-width: 720px) {
  .cluster-form-section__head {
    align-items: flex-start;
    flex-direction: column;
    gap: 3px;
  }
  .cluster-form-grid {
    grid-template-columns: minmax(0, 1fr);
  }
  .cluster-form-grid .is-full {
    grid-column: auto;
  }
}
</style>
