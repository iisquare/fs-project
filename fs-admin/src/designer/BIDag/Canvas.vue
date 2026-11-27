<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import ClusterApi from '@/api/bi/ClusterApi'
import ApiUtil from '@/utils/ApiUtil'
import PropertyPanel from './PropertyPanel.vue'
import PropertySection from '@/components/Layout/PropertySection.vue'

const model: any = defineModel()
const tips: any = defineModel('tips', { type: null })
const props = defineProps<{
  config: any,
  instance: any,
}>()

const clusters: any = ref([])
const clusterId = computed({
  get: () => Number(model.value?.clusterId) > 0 ? Number(model.value.clusterId) : undefined,
  set: (value: any) => {
    model.value.clusterId = value === undefined || value === null || value === ''
      ? 0 : Number(value)
  },
})
const resourceUnit = computed(() => model.value?.engine === 'flink' ? 'Slot' : 'Core')
const resourceAmount = computed({
  get: () => {
    const value = model.value?.resourceAmount
    return value === undefined || value === null
      ? 1
      : Math.max(0, Number(value) || 0)
  },
  set: (value: any) => {
    model.value.resourceAmount = Math.max(0, Number(value) || 0)
  },
})
const checkpointIntervalSeconds = computed({
  get: () => {
    const value = Number(model.value?.checkpointInterval) || 0
    return value > 0 ? Math.max(1, Math.round(value / 1000)) : 60
  },
  set: (value: any) => {
    model.value.checkpointInterval = Math.max(1, Number(value) || 60) * 1000
  },
})
const checkpointEnabled = computed({
  get: () => Boolean(model.value?.checkpointEnabled),
  set: (value: boolean) => {
    model.value.checkpointEnabled = value ? 1 : 0
  },
})
const checkpointRetentionOptions = [
  { value: 'RETAIN_ON_CANCELLATION', label: '取消时保留' },
  { value: 'DELETE_ON_CANCELLATION', label: '取消时删除' },
  { value: 'NO_EXTERNALIZED_CHECKPOINTS', label: '不外部化' },
]
const checkpointModeOptions = [
  { value: 'EXACTLY_ONCE', label: 'Exactly-Once（推荐）' },
  { value: 'AT_LEAST_ONCE', label: 'At-Least-Once' },
]
const handleClusters = () => {
  const engine = model.value?.engine
  if (!engine) { clusters.value = []; return }
  ClusterApi.options({ engine }).then((result: any) => {
    clusters.value = ApiUtil.data(result) ?? []
  }).catch(() => {})
}
watch(() => model.value?.engine, handleClusters)
watch(() => model.value?.checkpointMinPause, value => {
  if (Number(value) > 0) model.value.checkpointMaxConcurrent = 1
})
onMounted(handleClusters)
</script>

<template>
  <property-panel title="流程属性" tab-title="流程属性">
    <el-form :model="model" label-position="top">
      <property-section title="基础信息" :reset-key="model.id">
        <el-form-item label="流程标识" v-if="model.id">{{ model.id }}</el-form-item>
        <el-form-item label="流程名称">
          <el-input v-model="model.name" />
        </el-form-item>
        <el-form-item label="计算引擎">
          <el-select v-model="model.engine" placeholder="请选择">
            <el-option v-for="(value, key) in config.engines" :key="key" :value="key" :label="value" />
          </el-select>
        </el-form-item>
        <el-form-item label="处理模式">
          <el-select v-model="model.model" placeholder="请选择">
            <el-option v-for="(value, key) in config.models" :key="key" :value="key" :label="value" />
          </el-select>
        </el-form-item>
        <el-form-item label="计算集群">
          <el-select v-model="clusterId" placeholder="本地执行" clearable>
            <el-option v-for="item in clusters" :key="item.id" :value="item.id" :label="item.name" />
          </el-select>
        </el-form-item>
        <el-form-item label="排序">
          <el-input-number v-model="model.sort" :controls="false" />
        </el-form-item>
        <el-form-item label="状态">
          <el-select v-model="model.status" placeholder="请选择">
            <el-option v-for="(value, key) in config.status" :key="key" :value="key" :label="value" />
          </el-select>
        </el-form-item>
        <el-form-item label="描述">
          <el-input type="textarea" v-model="model.description" />
        </el-form-item>
      </property-section>

      <property-section title="资源申请" :reset-key="model.id">
        <div class="resource-amount-row">
          <label class="resource-amount-label" for="diagram-resource-amount">
            资源数量
          </label>
          <div class="resource-amount-control">
            <div class="resource-amount-field">
              <el-input-number
                id="diagram-resource-amount"
                v-model="resourceAmount"
                :min="0"
                :controls="false"
                aria-label="申请资源数量"
              >
                <template #suffix>
                  <span class="resource-amount-unit">{{ resourceUnit }}</span>
                </template>
              </el-input-number>
            </div>
          </div>
        </div>
        <div class="resource-amount-help">
          0 表示由引擎决定。远程提交时 Spark 按总 core 数限制，Flink 按 job 并行度/Slot 数限制；
          本地执行受计算服务运行环境限制，节点并行度不会超过此上限。
        </div>
      </property-section>

      <property-section title="定时调度" :reset-key="model.id">
        <el-form-item label="启用调度">
          <el-switch v-model="model.schedule" :active-value="1" :inactive-value="0" />
        </el-form-item>
        <el-form-item label="表达式">
          <form-cron v-model="model.expression" />
        </el-form-item>
        <el-form-item label="下次调度">
          <span>{{ model.nextTime ? new Date(model.nextTime).toLocaleString() : '暂无' }}</span>
        </el-form-item>
      </property-section>

      <property-section title="容错恢复" :reset-key="model.id">
        <el-form-item v-if="model.model !== 'stream'" label="自动恢复">
          <el-switch v-model="model.autoRecover" :active-value="1" :inactive-value="0" />
        </el-form-item>
        <el-form-item label="最大重试">
          <el-input-number v-model="model.maxRetry" :min="0" :controls="false" />
        </el-form-item>
        <div v-if="model.model === 'stream'" class="checkpoint-help">
          流任务进入管控后失败会自动拉起，手动移出管控后停止恢复。最大重试为 0 时不自动重试，
          直接标记异常并等待人工处理。
        </div>
      </property-section>

      <property-section v-if="model.model === 'stream'" title="检查点存储" :reset-key="model.id">
        <el-form-item v-if="model.engine === 'flink'" label="启用检查点">
          <el-switch v-model="checkpointEnabled" />
        </el-form-item>
        <el-form-item label="检查点目录">
          <el-input
            v-model="model.checkpointPath"
            clearable
            placeholder="例如 hdfs:///fs-bi/checkpoints"
          />
        </el-form-item>
        <el-form-item v-if="model.engine === 'flink'" label="检查点间隔">
          <el-input-number
            v-model="checkpointIntervalSeconds"
            :min="1"
            :controls="false"
          >
            <template #suffix>
              <span class="checkpoint-unit">秒</span>
            </template>
          </el-input-number>
        </el-form-item>
        <div v-if="model.engine === 'flink'" class="checkpoint-help">
          目录只负责持久化状态恢复，与启用开关互不联动。开启且目录为空时使用
          JobManager 临时检查点；关闭时即使配置了目录也不会创建或恢复检查点。
        </div>
        <div v-else class="checkpoint-help">
          Spark Structured Streaming 将使用该目录保存流查询检查点；按流程、集群和写入节点自动划分子目录。
          留空时使用 Spark Worker 本地临时目录，集群重建后无法恢复。
        </div>
      </property-section>

      <property-section
        v-if="model.model === 'stream' && model.engine === 'flink'"
        title="检查点高级参数"
        :reset-key="model.id"
      >
        <el-form-item label="检查点语义">
          <el-select v-model="model.checkpointMode">
            <el-option
              v-for="item in checkpointModeOptions"
              :key="item.value"
              :value="item.value"
              :label="item.label"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="超时时间(ms)">
          <el-input-number
            v-model="model.checkpointTimeout"
            :min="1000"
            :step="1000"
            :controls="false"
          />
        </el-form-item>
        <el-form-item label="最小间隔(ms)">
          <el-input-number
            v-model="model.checkpointMinPause"
            :min="0"
            :step="100"
            :controls="false"
          />
        </el-form-item>
        <el-form-item label="最大并发数">
          <el-input-number
            v-model="model.checkpointMaxConcurrent"
            :min="1"
            :controls="false"
            :disabled="Number(model.checkpointMinPause) > 0"
          />
        </el-form-item>
        <el-form-item label="容忍失败次数">
          <el-input-number
            v-model="model.checkpointTolerableFailures"
            :min="0"
            :controls="false"
          />
        </el-form-item>
        <el-form-item label="最大保留数">
          <el-input-number
            v-model="model.checkpointMaxRetained"
            :min="1"
            :controls="false"
          />
        </el-form-item>
        <el-form-item label="积压期间间隔(ms)">
          <el-input-number
            v-model="model.checkpointIntervalDuringBacklog"
            :min="0"
            :step="1000"
            :controls="false"
          />
        </el-form-item>
        <el-form-item label="外部化保留">
          <el-select v-model="model.checkpointRetention">
            <el-option
              v-for="item in checkpointRetentionOptions"
              :key="item.value"
              :value="item.value"
              :label="item.label"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="非对齐检查点">
          <el-switch v-model="model.checkpointUnaligned" :active-value="1" :inactive-value="0" />
        </el-form-item>
        <div v-if="model.checkpointMode === 'AT_LEAST_ONCE'" class="checkpoint-warning" role="alert">
          At-Least-Once 会降低快照一致性，故障恢复后可能重复处理数据；它也不代表下游已完成端到端 Exactly-Once。
        </div>
        <div class="checkpoint-help">
          默认使用 Exactly-Once。最小间隔大于 0 时最大并发数固定为 1；
          积压间隔为 0 时使用常规检查点间隔，否则不早于常规间隔。
          外部化保留策略仅在配置了检查点目录时生效。
          检查点未启用时，目录及高级参数均不生效。
        </div>
      </property-section>

      <property-section title="消息通知" :reset-key="model.id">
        <el-form-item label="失败通知" v-if="model.notify">
          <el-input type="textarea" v-model="model.notify.failure" :rows="4" placeholder="采用英文逗号分隔" />
        </el-form-item>
      </property-section>
    </el-form>
  </property-panel>
</template>

<style lang="scss" scoped>
.resource-amount-row {
  display: flex;
  align-items: flex-start;
  gap: 12px;
  width: 100%;
}
.resource-amount-label {
  flex: none;
  width: 88px;
  padding-top: 7px;
  color: var(--el-text-color-regular);
  font-size: 14px;
  line-height: 1.4;
  white-space: nowrap;
}
.resource-amount-control {
  flex: 1;
  min-width: 0;
}
.resource-amount-field {
  width: 100%;

  .el-input-number {
    width: 100%;
  }
}
.resource-amount-unit {
  color: var(--el-text-color-secondary);
  font-size: 12px;
}
.resource-amount-help {
  margin-top: 4px;
  color: var(--el-text-color-secondary);
  font-size: 12px;
  line-height: 1.5;
}
.checkpoint-unit {
  color: var(--el-text-color-secondary);
  font-size: 12px;
}
.checkpoint-help {
  margin-top: 4px;
  color: var(--el-text-color-secondary);
  font-size: 12px;
  line-height: 1.6;
}
.checkpoint-warning {
  margin: 4px 0 8px;
  padding: 8px 10px;
  border: 1px solid var(--el-color-warning-light-7);
  border-radius: 6px;
  background: var(--el-color-warning-light-9);
  color: var(--el-color-warning-dark-2);
  font-size: 12px;
  line-height: 1.6;
}
</style>
