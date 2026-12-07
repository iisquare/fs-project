import { ref } from 'vue'
import { defineStore } from 'pinia'

/**
 * 对话检索页离开后的滚动位置。
 *
 * 页面组件由 KeepAlive 保留，关键词、页码和命中结果都留在组件内部；
 * 这里只保存组件之外的主内容区滚动位置。状态仅在本次运行内有效。
 * 这是本次运行内的浏览状态，不落 localStorage；重启客户端从空检索开始。
 */
export const useHistorySearchStore = defineStore('historySearch', () => {
  const scrollTop = ref(0)

  function rememberScroll(nextScrollTop: number): void {
    if (Number.isFinite(nextScrollTop)) scrollTop.value = Math.max(0, nextScrollTop)
  }

  return { scrollTop, rememberScroll }
})
