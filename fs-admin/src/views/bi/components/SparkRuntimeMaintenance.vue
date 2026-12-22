<script setup lang="ts">
import { ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import RuntimeApi from '@/api/bi/RuntimeApi'

const restarting = ref(false)

const restartSpark = async () => {
  try {
    const { value } = await ElMessageBox.prompt(
      '此操作仅重建本地内嵌的 SparkContext，用于释放已加载的节点 JAR 和类缓存，远程集群不受影响。存在运行中的本地批处理、流查询或请求时会被拒绝。请输入 RESTART 确认。',
      '重启本地 SparkContext',
      {
        confirmButtonText: '确认重启',
        cancelButtonText: '取消',
        type: 'warning',
        inputPlaceholder: 'RESTART',
        inputPattern: /^RESTART$/,
        inputErrorMessage: '请输入 RESTART',
      },
    )
    restarting.value = true
    await RuntimeApi.restartSpark({ confirm: value })
    ElMessage.success('本地 SparkContext 已重启')
  } catch (error: any) {
    if (error === 'cancel' || error === 'close') return
    // 请求错误由统一 API 通知展示。
  } finally {
    restarting.value = false
  }
}
</script>

<template>
  <div class="spark-maintenance">
    <div class="spark-maintenance__head">
      <div>
        <h3>重启本地 SparkContext</h3>
        <p>
          仅作用于当前 web:spark 的内嵌 Spark。更新同名节点 JAR 后可在此重建运行环境，
          释放已加载的类缓存；远程 Spark 集群作业不在此操作范围内。
        </p>
      </div>
      <el-button
        v-permit="'bi:maintain:restart'"
        type="danger"
        plain
        :loading="restarting"
        @click="restartSpark"
      >
        重启本地 SparkContext
      </el-button>
    </div>
    <el-alert
      type="warning"
      :closable="false"
      show-icon
      title="操作前请确认没有本地 Spark 作业正在运行"
    >
      此操作不会自动取消作业。存在活动批处理、流查询或其他 Spark 请求时会拒绝重启；
      重建完成后需要重新提交作业才能加载新的同名 JAR 版本。
    </el-alert>
  </div>
</template>

<style lang="scss" scoped>
.spark-maintenance {
  display: flex;
  flex-direction: column;
  gap: 16px;
  padding: 8px 4px 8px 0;

  &__head {
    display: flex;
    align-items: flex-start;
    justify-content: space-between;
    gap: 24px;

    h3 {
      margin: 0;
      color: var(--el-text-color-primary);
      font-size: 15px;
      font-weight: 600;
    }

    p {
      max-width: 680px;
      margin: 8px 0 0;
      color: var(--el-text-color-regular);
      font-size: 12px;
      line-height: 1.7;
    }

    :deep(.el-button) {
      flex: none;
    }
  }
}

@media (max-width: 720px) {
  .spark-maintenance__head {
    flex-direction: column;
  }
}
</style>
