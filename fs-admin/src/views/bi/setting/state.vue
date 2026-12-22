<script setup lang="ts">
/**
 * BI 运行状态维护
 *
 * 左侧统一选择维护项：Trino 任务通过 SSE 展示，SparkContext 重启使用独立操作面板。
 */
import { markRaw } from 'vue'
import MaintainApi from '@/api/bi/MaintainApi';
import FormMaintainBox from '@/components/Form/FormMaintainBox.vue';
import SparkRuntimeMaintenance from '@/views/bi/components/SparkRuntimeMaintenance.vue';

const items = [
  {
    key: 'catalog',
    title: 'Trino 目录重载',
    description: '重新加载 Trino 目录，清理并重建内置目录和数据源目录。',
    api: MaintainApi.catalog,
    params: () => ({}),
  },
  {
    key: 'dataset',
    title: '数据集重建',
    description: '删除数据集 Schema 后重建所有视图，并同步维护定时任务。',
    api: MaintainApi.dataset,
    params: () => ({}),
  },
  {
    key: 'spark',
    title: 'Spark 运行时',
    description: '手动重建本地 SparkContext，释放已加载的节点 JAR 和类缓存。',
    component: markRaw(SparkRuntimeMaintenance),
  }
]
</script>

<template>
  <el-card shadow="never">
    <template #header>
      <div class="maintain-header">
        <span>BI 运行状态维护</span>
        <span class="maintain-tip">从左侧选择维护项，右侧执行对应操作。</span>
      </div>
    </template>
    <FormMaintainBox :items="items" height="360px" />
  </el-card>
</template>

<style lang="scss" scoped>
.maintain-header {
  @include flex-between();

  .maintain-tip {
    color: var(--el-text-color-secondary);
    font-size: 12px;
    font-weight: normal;
  }
}
</style>
