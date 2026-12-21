<script setup lang="ts">
/**
 * HTTP 基础任务 - 复用 API 配置节点的请求参数录入，不展示响应配置处理。
 */
import { defineAsyncComponent } from 'vue'

const APIConfigProperty = defineAsyncComponent(() => import('./APIConfigProperty.vue'))
const model: any = defineModel()
const tips: any = defineModel('tips', { type: null })
defineProps<{
  config: any,
  instance: any,
}>()
</script>

<template>
  <APIConfigProperty
    v-model="model"
    v-model:tips="tips"
    :config="$props.config"
    :instance="$props.instance"
    :configuration="false" />
</template>
