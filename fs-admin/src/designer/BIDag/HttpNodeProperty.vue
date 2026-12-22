<script setup lang="ts">
/**
 * HTTP 类 DAG 节点公共参数面板。
 * 远端接口配置、HTTP 读取和 HTTP 写入共用请求参数结构。
 */
import { computed, watch } from 'vue'
import MetadataTable from '@/components/Data/MetadataTable.vue'
import PropertySection from '@/components/Layout/PropertySection.vue'

const props = defineProps<{
  kind: 'config' | 'source' | 'sink',
  methods: Array<{ value: string, label: string }>,
  bodyTypes: Array<{ value: string, label: string }>,
  engine?: string,
  resetKey?: string,
}>()
const model: any = defineModel()

const formBody = computed(() => ['form-data', 'x-www-form-urlencoded']
  .includes(model.value?.body?.type))
const contentBody = computed(() => ['json', 'xml', 'raw'].includes(model.value?.body?.type))
const sink = computed(() => props.kind === 'sink')
const source = computed(() => props.kind === 'source')

const objectValue = (value: any) =>
  value && 'object' === typeof value && !Array.isArray(value) ? value : {}

const normalize = () => {
  const data = model.value
  if (!data) return
  const methods = props.methods.map(item => item.value)
  if (!methods.includes(data.method)) data.method = props.kind === 'sink' ? 'POST' : 'GET'
  if (!data.params || 'object' !== typeof data.params || Array.isArray(data.params)) data.params = {}
  if (!data.headers || 'object' !== typeof data.headers || Array.isArray(data.headers)) data.headers = {}
  const body = objectValue(data.body)
  const bodyTypes = props.bodyTypes.map(item => item.value)
  const bodyType = String(body.type || '')
  data.body = {
    type: bodyTypes.includes(bodyType) ? bodyType : (props.kind === 'sink' ? 'json' : 'none'),
    content: null == body.content ? '' : String(body.content),
    form: objectValue(body.form),
  }
  if (null == data.timeout || '' === data.timeout) data.timeout = 30
  if (null == data.sslVerify) data.sslVerify = true
  if (props.kind === 'sink') {
    if (!['record', 'batch'].includes(data.payloadMode)) data.payloadMode = 'record'
    if (null == data.payloadField) data.payloadField = ''
    data.batchSize = Math.max(1, Math.min(100000, Number(data.batchSize) || 1))
    data.flushInterval = Math.max(1, Math.min(86400000, Number(data.flushInterval) || 5000))
    data.retryCount = Math.max(0, Math.min(10, Number(data.retryCount) || 0))
  } else {
    if (null == data.checkField) data.checkField = 'code'
    if (undefined !== data.checkmodel) {
      data.checkValue = data.checkmodel
      delete data.checkmodel
    }
    if (null == data.checkValue) data.checkValue = '0'
    if (null == data.dataField) data.dataField = 'data'
  }
  if (props.kind === 'source' && null == data.limit) data.limit = 0
}

watch(() => model.value, normalize, { immediate: true, flush: 'sync' })
</script>

<template>
  <property-section title="请求配置" :reset-key="resetKey">
    <el-form-item label="">
      <el-input v-model="model.url" class="http-url" placeholder="请求地址，可使用 #{参数路径}">
        <template #prepend>
          <el-select v-model="model.method" class="http-method">
            <el-option
              v-for="item in methods"
              :key="item.value"
              :value="item.value"
              :label="item.label" />
          </el-select>
        </template>
      </el-input>
    </el-form-item>
    <el-form-item label="超时时间(秒)">
      <el-input-number v-model="model.timeout" :min="1" :max="600" :controls="false" />
    </el-form-item>
    <el-form-item label="SSL校验" class="fs-form-inline">
      <el-switch v-model="model.sslVerify" />
    </el-form-item>
  </property-section>

  <property-section title="查询参数" :reset-key="resetKey">
    <el-form-item label="">
      <div class="http-key-value-table">
        <metadata-table v-model="model.params" :editable="true" :compact="true" />
      </div>
    </el-form-item>
  </property-section>

  <property-section title="请求头" :reset-key="resetKey">
    <el-form-item label="">
      <div class="http-key-value-table">
        <metadata-table v-model="model.headers" :editable="true" :compact="true" />
      </div>
    </el-form-item>
  </property-section>

  <property-section v-if="!sink" title="请求体" :reset-key="resetKey">
    <el-form-item label="请求参数">
      <el-select v-model="model.body.type" placeholder="请选择">
        <el-option
          v-for="item in bodyTypes"
          :key="item.value"
          :value="item.value"
          :label="item.label" />
      </el-select>
    </el-form-item>
    <el-form-item v-if="formBody" label="">
      <div class="http-key-value-table">
        <metadata-table v-model="model.body.form" :editable="true" :compact="true" />
      </div>
    </el-form-item>
    <el-form-item v-if="contentBody" label="">
      <code-editor
        v-model="model.body.content"
        mode="javascript"
        :height="150"
        resizable
        :placeholder="'json' === model.body.type
          ? '请输入 JSON 内容，可使用 #{参数路径}'
          : 'xml' === model.body.type
            ? '请输入 XML 内容，可使用 #{参数路径}'
          : '请输入请求内容，可使用 #{参数路径}'" />
    </el-form-item>
  </property-section>

  <property-section v-if="sink" title="写入数据" :reset-key="resetKey">
    <el-form-item label="提交方式">
      <el-select v-model="model.payloadMode">
        <el-option value="record" label="逐条提交" />
        <el-option value="batch" label="批量提交" />
      </el-select>
    </el-form-item>
    <el-form-item v-if="'batch' === model.payloadMode" label="每批记录数">
      <el-input-number v-model="model.batchSize" :min="1" :max="100000" :controls="false" />
    </el-form-item>
    <el-form-item v-if="'batch' === model.payloadMode && 'flink' === engine" label="刷新超时(ms)">
      <el-input-number v-model="model.flushInterval" :min="1" :max="86400000" :controls="false" />
    </el-form-item>
    <el-form-item label="包装字段">
      <el-input v-model="model.payloadField" placeholder="留空时直接使用记录/数组作为 JSON 请求体" />
    </el-form-item>
    <el-form-item label="启用显式事务">
      <el-switch :model-value="false" disabled />
      <div class="http-hint">HTTP 写入不支持数据库事务。</div>
    </el-form-item>
    <div class="http-hint">
      上游记录会替换为 JSON 请求体；<template v-if="model.payloadField">请求体为
        <code>{ "{{ model.payloadField }}": 记录或数组 }</code>。
      </template>
      <template v-else>请求体直接为记录或记录数组。</template>
    </div>
  </property-section>

  <property-section :title="sink ? '失败与响应校验' : '响应处理'" :reset-key="resetKey">
    <el-form-item v-if="sink" label="失败重试次数">
      <el-input-number v-model="model.retryCount" :min="0" :max="10" :controls="false" />
    </el-form-item>
    <el-form-item label="校验字段">
      <el-input v-model="model.checkField" placeholder="接口状态字段，为空时不校验" />
    </el-form-item>
    <el-form-item v-if="model.checkField" label="校验值">
      <el-input v-model="model.checkValue" placeholder="请求成功的返回值" />
    </el-form-item>
    <el-form-item label="数据字段">
      <el-input v-model="model.dataField" placeholder="数据项路径，如 data 或 data.list；为空时使用完整响应" />
    </el-form-item>
    <el-form-item v-if="source" label="读取行数">
      <el-input-number v-model="model.limit" :min="0" :max="1000000" :controls="false" />
    </el-form-item>
  </property-section>
</template>

<style lang="scss" scoped>
.http-url {
  :deep(.el-input-group__prepend) {
    padding: 0;
    background: var(--el-fill-color-light);
  }
  /* Element Plus 默认把前置下拉设为弹性项并加负边距，窄面板中会把请求方式压没 */
  :deep(.el-input-group__prepend .el-select) {
    flex: 0 0 86px;
    margin: 0;
  }
}
.http-method {
  width: 86px;
}
.http-key-value-table {
  width: 100%;
  min-width: 0;
  :deep(.el-table),
  :deep(.el-table__inner-wrapper) {
    width: 100%;
  }
  :deep(.el-table table) {
    width: 100% !important;
    table-layout: fixed !important;
  }
  :deep(.el-table__body-wrapper),
  :deep(.el-table__body-wrapper .el-scrollbar__wrap) {
    overflow-x: hidden;
  }
  :deep(.el-table-column--selection .cell) {
    padding: 0;
    text-align: center;
  }
}
.http-hint {
  padding: 7px 9px;
  color: var(--el-text-color-secondary);
  background: var(--el-fill-color-lighter);
  border-radius: 4px;
  font-size: 11px;
  line-height: 1.6;

  code {
    color: var(--el-color-primary);
    font-family: var(--el-font-family-mono, monospace);
  }
}
</style>
