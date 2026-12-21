<script setup lang="ts">
/**
 * 定时任务 API 节点 - 请求参数录入方式与 Agentic HTTP 请求节点、数据接口配置保持一致：
 * 请求方式与地址同一行，请求体按类型切换成键值表格或 javascript 模式的编辑器。
 */
import { computed, ref, watch } from 'vue'
import MetadataTable from '@/components/Data/MetadataTable.vue'
import NodeSlice from './NodeSlice.vue'
import PropertySection from '@/components/Layout/PropertySection.vue'

const active = ref('property')
const model: any = defineModel()
const tips: any = defineModel('tips', { type: null })
const props = defineProps<{
  config: any,
  instance: any,
  configuration?: boolean,
}>()

const formBody = computed(() => ['form-data', 'x-www-form-urlencoded'].includes(model.value?.data?.body?.type))
const contentBody = computed(() => ['json', 'raw'].includes(model.value?.data?.body?.type))
const configuration = computed(() => props.configuration !== false)

/**
 * 兼容旧节点数据：补齐新增的请求头、请求体和连接参数；
 * 早期表单写入的 checkmodel 与实际执行参数 checkValue 不一致，这里一并迁移。
 */
const normalizeOptions = () => {
  const data = model.value?.data
  if (!data) return
  if (!data.method) data.method = 'GET'
  if (!data.headers || 'object' !== typeof data.headers || Array.isArray(data.headers)) data.headers = {}
  const body: any = data.body && 'object' === typeof data.body && !Array.isArray(data.body) ? data.body : {}
  data.body = {
    type: ['none', 'form-data', 'x-www-form-urlencoded', 'json', 'raw'].includes(body.type) ? body.type : 'none',
    content: null == body.content ? '' : String(body.content),
    form: body.form && 'object' === typeof body.form && !Array.isArray(body.form) ? body.form : {},
  }
  if (null == data.timeout || '' === data.timeout) data.timeout = 30
  if (null == data.sslVerify) data.sslVerify = true
  if (configuration.value) {
    if (null == data.checkField) data.checkField = 'code'
    // 旧表单实际编辑的是 checkmodel，默认 checkValue 同时也已存在，迁移时必须以 checkmodel 为准
    if (undefined !== data.checkmodel) data.checkValue = data.checkmodel
    if (null == data.checkValue) data.checkValue = '0'
    if (null == data.dataField) data.dataField = 'data'
    delete data.checkmodel
  }
}

watch(() => model.value, normalizeOptions, { immediate: true, flush: 'sync' })
</script>

<template>
  <el-tabs v-model="active" class="tab-property">
    <el-tab-pane label="节点属性" name="property">
      <el-form :model="model">
        <NodeSlice v-model="model" :instance="$props.instance" :config="$props.config" :tips="tips" />
        <PropertySection title="接口配置" :reset-key="model.id">
          <el-form-item label="">
            <!-- 请求方式与地址同一行，长地址在较窄的属性面板中仍保持完整输入宽度 -->
            <el-input v-model="model.data.url" class="api-url" placeholder="请求地址，可使用 #{变量路径} 插入上游参数">
              <template #prepend>
                <el-select v-model="model.data.method" style="width: 86px">
                  <el-option :key="item.value" :value="item.value" :label="item.label" v-for="item in $props.config.httpMethods" />
                </el-select>
              </template>
            </el-input>
          </el-form-item>
          <el-form-item label="超时时间(秒)">
            <el-input-number v-model="model.data.timeout" :min="1" :max="600" :controls="false" />
          </el-form-item>
          <el-form-item label="SSL校验">
            <el-switch v-model="model.data.sslVerify" />
          </el-form-item>
        </PropertySection>
        <PropertySection title="请求头" :reset-key="model.id">
          <el-form-item label="">
            <metadata-table v-model="model.data.headers" :editable="true" :compact="true" />
          </el-form-item>
        </PropertySection>
        <PropertySection title="请求体" :reset-key="model.id">
          <el-form-item label="请求参数">
            <el-select v-model="model.data.body.type" placeholder="请选择">
              <el-option :key="item.value" :value="item.value" :label="item.label" v-for="item in $props.config.httpBodyTypes" />
            </el-select>
          </el-form-item>
          <el-form-item label="" v-if="formBody">
            <metadata-table v-model="model.data.body.form" :editable="true" :compact="true" />
          </el-form-item>
          <el-form-item label="" v-if="contentBody">
            <code-editor
              v-model="model.data.body.content"
              mode="javascript"
              :height="160"
              resizable
              :placeholder="'json' === model.data.body.type ? '请输入 JSON 内容，可使用 #{变量路径}' : '请输入内容，可使用 #{变量路径}'" />
          </el-form-item>
        </PropertySection>
        <PropertySection v-if="configuration" title="响应处理" :reset-key="model.id">
          <el-form-item label="校验字段">
            <el-input v-model="model.data.checkField" placeholder="接口状态字段，为空时不校验" />
          </el-form-item>
          <el-form-item label="校验值">
            <el-input v-model="model.data.checkValue" placeholder="请求成功的返回值" />
          </el-form-item>
          <el-form-item label="数据字段">
            <el-input v-model="model.data.dataField" placeholder="数据项所在路径，为空时使用完整响应" />
          </el-form-item>
        </PropertySection>
      </el-form>
    </el-tab-pane>
  </el-tabs>
</template>

<style lang="scss" scoped>
</style>
