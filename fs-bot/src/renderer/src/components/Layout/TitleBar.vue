<script setup lang="ts">
import { ref, nextTick, onMounted } from 'vue'
import { useWindowStore } from '@renderer/stores/window'

withDefaults(
  defineProps<{
    showMaximize?: boolean
    showPin?: boolean
  }>(),
  {
    showMaximize: true,
    showPin: true
  }
)

const ipc = window.ipc
const isMaximized = ref(false)
const platform = window.electron.process.platform
const isMac = platform === 'darwin'
const win = useWindowStore()
/** 置顶切换期间锁住按钮，避免窗口尺寸与面板状态被连续点击打乱 */
let pinSwitching = false

onMounted(async () => {
  isMaximized.value = await ipc.isMaximized()
  ipc.onMaximizeChange((maximized) => {
    isMaximized.value = maximized
  })
})

async function togglePin(): Promise<void> {
  if (pinSwitching) return
  const pinned = !win.pinned
  pinSwitching = true
  try {
    // 左右面板只切换显隐、保持组件挂载。这样取消置顶时不用重新构建侧边栏与文件区，
    // 既不会先放大窗口再等面板出现，也不会在恢复时产生明显的停顿。
    if (pinned) {
      win.pinned = true
      await nextTick()
      await ipc.togglePin(true)
    } else {
      win.pinned = false
      await nextTick()
      await ipc.togglePin(false)
    }
  } finally {
    pinSwitching = false
  }
}
</script>

<template>
  <div class="title-bar" :class="{ 'title-bar--mac': isMac, 'title-bar--win': !isMac }">
    <!-- macOS: traffic lights on the left -->
    <div v-if="isMac" class="title-bar__mac-controls">
      <button class="mac-btn mac-btn--close" title="关闭" @click="ipc.close()">
        <svg width="6" height="6" viewBox="0 0 6 6">
          <path d="M0 0L6 6M6 0L0 6" stroke="currentColor" stroke-width="1" fill="none" />
        </svg>
      </button>
      <button class="mac-btn mac-btn--minimize" title="最小化" @click="ipc.minimize()">
        <svg width="6" height="1" viewBox="0 0 6 1">
          <rect width="6" height="1" fill="currentColor" />
        </svg>
      </button>
      <button
        v-if="showMaximize"
        class="mac-btn mac-btn--maximize"
        :title="isMaximized ? '还原' : '最大化'"
        @click="ipc.maximize()"
      >
        <svg v-if="isMaximized" width="6" height="6" viewBox="0 0 6 6">
          <rect
            x="0.5"
            y="1.5"
            width="4"
            height="4"
            stroke="currentColor"
            stroke-width="1"
            fill="none"
          />
          <path d="M1.5 0.5V1.5H0.5" stroke="currentColor" stroke-width="1" fill="none" />
        </svg>
        <svg v-else width="6" height="6" viewBox="0 0 6 6">
          <rect
            x="0.5"
            y="0.5"
            width="5"
            height="5"
            stroke="currentColor"
            stroke-width="1"
            fill="none"
          />
        </svg>
      </button>
      <span v-if="showPin" class="mac-controls-divider" />
      <button
        v-if="showPin"
        class="mac-pin-btn"
        :class="{ 'mac-pin-btn--active': win.pinned }"
        :title="win.pinned ? '取消置顶' : '置顶'"
        @click="togglePin"
      >
        <svg
          width="12"
          height="12"
          viewBox="0 0 24 24"
          :fill="win.pinned ? 'currentColor' : 'none'"
          stroke="currentColor"
          stroke-width="2"
          stroke-linecap="round"
          stroke-linejoin="round"
        >
          <path d="M12 2L15 9H21L16 14V22H8V14L3 9H9L12 2Z" />
        </svg>
      </button>
    </div>

    <!-- drag region fills remaining space -->
    <div class="title-bar__drag-region" />

    <!-- Windows/Linux: standard window controls on the right -->
    <div v-if="!isMac" class="title-bar__win-controls">
      <button
        v-if="showPin"
        class="win-btn win-btn--pin"
        :class="{ 'win-btn--pin-active': win.pinned }"
        :title="win.pinned ? '取消置顶' : '置顶'"
        @click="togglePin"
      >
        <svg
          width="12"
          height="12"
          viewBox="0 0 24 24"
          :fill="win.pinned ? 'currentColor' : 'none'"
          stroke="currentColor"
          stroke-width="2"
        >
          <path d="M12 2L15 9H21L16 14V22H8V14L3 9H9L12 2Z" stroke-linejoin="round" />
        </svg>
      </button>
      <button class="win-btn win-btn--minimize" title="最小化" @click="ipc.minimize()">
        <svg width="10" height="10" viewBox="0 0 10 10">
          <rect y="4.5" width="10" height="1" fill="currentColor" />
        </svg>
      </button>
      <button
        v-if="showMaximize"
        class="win-btn win-btn--maximize"
        :title="isMaximized ? '还原' : '最大化'"
        @click="ipc.maximize()"
      >
        <svg v-if="isMaximized" width="10" height="10" viewBox="0 0 10 10">
          <rect
            x="1.5"
            y="0.5"
            width="7"
            height="7"
            stroke="currentColor"
            stroke-width="1"
            fill="none"
          />
          <path d="M1 1.5V2.5H0" stroke="currentColor" stroke-width="1" fill="none" />
        </svg>
        <svg v-else width="10" height="10" viewBox="0 0 10 10">
          <rect
            x="0.5"
            y="0.5"
            width="9"
            height="9"
            stroke="currentColor"
            stroke-width="1"
            fill="none"
          />
        </svg>
      </button>
      <button class="win-btn win-btn--close" title="关闭" @click="ipc.close()">
        <svg width="10" height="10" viewBox="0 0 10 10">
          <path d="M0 0L10 10M10 0L0 10" stroke="currentColor" stroke-width="1" fill="none" />
        </svg>
      </button>
    </div>
  </div>
</template>

<style lang="scss" scoped>
.title-bar {
  display: flex;
  align-items: center;
  /* 高度见 --title-bar-height：按钮组贴着条高；上沿留一点边距，下沿不留 */
  height: var(--title-bar-height);
  margin: var(--title-bar-offset) 0 0;
  padding: 0;
  width: 100%;
  flex-shrink: 0;
  user-select: none;
}

.title-bar__drag-region {
  flex: 1;
  height: 100%;
  -webkit-app-region: drag;
}

// ── macOS traffic light buttons (left side) ──────────────

.title-bar__mac-controls {
  display: flex;
  align-items: center;
  gap: 8px;
  padding-left: 12px;
  -webkit-app-region: no-drag;
}

.mac-btn {
  width: 12px;
  height: 12px;
  border-radius: 50%;
  border: none;
  padding: 0;
  cursor: pointer;
  display: flex;
  align-items: center;
  justify-content: center;

  svg {
    opacity: 0;
    transition: opacity 0.15s;
    color: rgba(0, 0, 0, 0.55);
  }

  &--close {
    background: #ff5f57;
  }

  &--minimize {
    background: #fdbc40;
  }

  &--maximize {
    background: #34c749;
  }
}

.title-bar__mac-controls:hover .mac-btn svg {
  opacity: 1;
}

.mac-btn:hover {
  filter: brightness(0.9);
}

.mac-controls-divider {
  width: 1px;
  height: 14px;
  background: var(--el-border-color);
  /* 不额外加左右边距：与红绿灯、图钉各留一个 gap（8px）就够，再加 4px 会把图钉推远 */
  margin: 0;
}

/**
 * 置顶（钉住）：与 Windows 那一枚同一套样式 —— 平时只有一枚图钉（不再画灰色实心圆），
 * 悬停给一层浅底，钉住后图标转主色。尺寸按 mac 的红绿灯排布收窄（24×24，与标题栏同高），
 * 不铺满 Windows 那 46px 的宽按钮；12px 的图钉只占 6px 内边，贴着圆点也不显突兀。
 */
.mac-pin-btn {
  width: 24px;
  height: var(--title-bar-height);
  border-radius: 4px;
  border: none;
  padding: 0;
  cursor: pointer;
  display: flex;
  align-items: center;
  justify-content: center;
  background: transparent;
  color: var(--el-text-color-secondary);
  transition:
    background 0.15s,
    color 0.15s;

  svg {
    width: 12px;
    height: 12px;
  }

  &:hover {
    background: var(--el-fill-color-darker);
  }

  &--active {
    color: var(--el-color-primary);
  }
}

// ── Windows/Linux standard buttons (right side) ──────────

.title-bar__win-controls {
  display: flex;
  height: 100%;
  -webkit-app-region: no-drag;
}

.win-btn {
  width: 46px;
  height: 100%;
  border: none;
  border-radius: 0;
  padding: 0;
  cursor: pointer;
  display: flex;
  align-items: center;
  justify-content: center;
  background: transparent;
  color: var(--el-text-color-primary);
  transition: background 0.15s;

  &:hover {
    background: var(--el-fill-color-darker);
  }

  &--close:hover {
    background: #e81123;
    color: #fff;
  }

  &--pin {
    color: var(--el-text-color-secondary);
  }

  &--pin-active {
    color: var(--el-color-primary);
  }
}
</style>
