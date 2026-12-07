import { defineStore } from 'pinia'
import { ref } from 'vue'
import AgenticApi from '@/api/agent/AgenticApi'
import ApiUtil from '@/utils/ApiUtil'

/**
 * 智能体沙箱功能开关。
 *
 * 默认按关闭处理，配置返回前不展示任何沙箱入口；接口异常时同样保持关闭。
 * 开关由服务端 `fs.agent.sandbox.enabled` 决定，前端不提供修改入口。
 */
export const useSandboxStore = defineStore('sandbox', () => {
  const enabled = ref(false)
  const ready = ref(false)
  let pending: Promise<boolean> | null = null

  const load = (): Promise<boolean> => {
    if (pending) return pending
    pending = AgenticApi.config({ warning: false, error: false })
      .then((result: any) => {
        enabled.value = ApiUtil.data(result)?.sandboxEnabled === true
        ready.value = true
        return enabled.value
      })
      .catch(() => {
        enabled.value = false
        ready.value = true
        return false
      })
      .finally(() => {
        pending = null
      })
    return pending
  }

  const ensure = (): Promise<boolean> => {
    return ready.value ? Promise.resolve(enabled.value) : load()
  }

  const reset = () => {
    enabled.value = false
    ready.value = false
    pending = null
  }

  return { enabled, ready, load, ensure, reset }
})
