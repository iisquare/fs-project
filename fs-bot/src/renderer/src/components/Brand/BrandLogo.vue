<script setup lang="ts">
import LayoutIcon from '@renderer/components/Layout/LayoutIcon.vue'

withDefaults(
  defineProps<{
    size?: number
  }>(),
  {
    size: 28
  }
)
</script>

<template>
  <LayoutIcon name="layout.icon" class="brand-logo" :style="{ fontSize: `${size}px` }" />
</template>

<style lang="scss" scoped>
/* 与桌面图标同一枚标志（方形 icon 版，四周留白，放进方形图标位不贴边），去掉深色圆角底；
   颜色随主题取 --brand-logo-color（见 _base.scss） */
.brand-logo {
  display: block;
  flex-shrink: 0;
  color: var(--brand-logo-color);
  user-select: none;
  pointer-events: none;
}
</style>
