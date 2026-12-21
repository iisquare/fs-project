<script setup lang="ts">
import { computed } from 'vue'
import PropertyPanel from './PropertyPanel.vue'
import PropertySection from '@/components/Layout/PropertySection.vue'
import { contractFor, shapeLabel, validateConnectionContract } from './contract'

const model: any = defineModel()
const tips: any = defineModel('tips', { type: null })
const props = defineProps<{
  config: any,
  instance: any,
}>()

const edgeContract = computed(() => {
  const graph = props.instance?.flow?.graph
  const sourceId = model.value?.source?.cell ?? model.value?.source
  const targetId = model.value?.target?.cell ?? model.value?.target
  const source = graph?.getCellById?.(sourceId)
  const target = graph?.getCellById?.(targetId)
  if (!source || !target) return null
  const sourceData = source.getData?.() ?? {}
  const targetData = target.getData?.() ?? {}
  const sourceType = String(sourceData.type ?? '')
  const targetType = String(targetData.type ?? '')
  return {
    sourceName: String(sourceData.name ?? sourceId),
    targetName: String(targetData.name ?? targetId),
    sourceType,
    targetType,
    source: contractFor(sourceType),
    target: contractFor(targetType),
    check: validateConnectionContract(sourceType, targetType),
  }
})
</script>

<template>
  <property-panel title="连线属性" tab-title="连线属性">
    <el-form :model="model" label-position="top">
      <property-section title="基础信息" :reset-key="model.id">
        <el-form-item label="名称">
          <el-input v-model="model.data.name" />
        </el-form-item>
        <el-form-item label="描述">
          <el-input type="textarea" v-model="model.data.description" />
        </el-form-item>
      </property-section>
      <property-section v-if="edgeContract" title="数据格式" :reset-key="model.id">
        <div class="edge-contract">
          <div>
            <strong>{{ edgeContract.sourceName }}</strong>
            <span>{{ edgeContract.sourceType }}</span>
            <el-tag v-if="edgeContract.source" size="small">
              输出：{{ shapeLabel(edgeContract.source.output) }}
            </el-tag>
          </div>
          <div class="edge-contract__arrow">→</div>
          <div>
            <strong>{{ edgeContract.targetName }}</strong>
            <span>{{ edgeContract.targetType }}</span>
            <el-tag v-if="edgeContract.target" size="small" type="info">
              输入：{{ shapeLabel(edgeContract.target.input) }}
            </el-tag>
          </div>
        </div>
        <el-alert
          v-if="!edgeContract.check.valid"
          :title="edgeContract.check.message"
          type="error"
          :closable="false"
          show-icon>
          <template #default>
            <ul v-if="edgeContract.check.suggestions?.length">
              <li v-for="item in edgeContract.check.suggestions" :key="item">{{ item }}</li>
            </ul>
          </template>
        </el-alert>
      </property-section>
    </el-form>
  </property-panel>
</template>

<style lang="scss" scoped>
.edge-contract {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto minmax(0, 1fr);
  align-items: center;
  gap: 8px;
  margin-bottom: 10px;

  > div:not(.edge-contract__arrow) {
    display: flex;
    flex-direction: column;
    align-items: flex-start;
    gap: 4px;
    min-width: 0;
  }

  strong,
  span {
    max-width: 100%;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  span {
    color: var(--el-text-color-secondary);
    font-size: 11px;
  }

  &__arrow {
    color: var(--el-text-color-placeholder);
  }
}

:deep(.el-alert__description ul) {
  margin: 4px 0 0;
  padding-left: 16px;
}
</style>
