<script setup lang="ts">
withDefaults(
  defineProps<{
    zoom: number
    fontSize: number
    lineHeight: number
    zoomMin?: number
    zoomMax?: number
    fontSizeMin?: number
    fontSizeMax?: number
    lineHeightMin?: number
    lineHeightMax?: number
  }>(),
  {
    zoomMin: 75,
    zoomMax: 200,
    fontSizeMin: 13,
    fontSizeMax: 24,
    lineHeightMin: 1.4,
    lineHeightMax: 2.4
  }
)

defineEmits<{
  zoomStep: [delta: number]
  fontSizeStep: [delta: number]
  lineHeightStep: [delta: number]
}>()
</script>

<template>
  <div class="chat-display-settings">
    <div class="chat-display-setting">
      <span class="chat-display-setting__label">
        缩放
        <small>Ctrl + 滚轮</small>
      </span>
      <span class="chat-display-setting__control">
        <button
          type="button"
          class="chat-display-setting__step"
          :disabled="zoom <= zoomMin"
          aria-label="缩小内容"
          @click="$emit('zoomStep', -5)"
        >
          <span aria-hidden="true">−</span>
        </button>
        <output>{{ zoom }}%</output>
        <button
          type="button"
          class="chat-display-setting__step"
          :disabled="zoom >= zoomMax"
          aria-label="放大内容"
          @click="$emit('zoomStep', 5)"
        >
          <span aria-hidden="true">+</span>
        </button>
      </span>
    </div>

    <div class="chat-display-setting">
      <span class="chat-display-setting__label">字号</span>
      <span class="chat-display-setting__control">
        <button
          type="button"
          class="chat-display-setting__step"
          :disabled="fontSize <= fontSizeMin"
          aria-label="减小字号"
          @click="$emit('fontSizeStep', -1)"
        >
          <span aria-hidden="true">−</span>
        </button>
        <output>{{ fontSize }} px</output>
        <button
          type="button"
          class="chat-display-setting__step"
          :disabled="fontSize >= fontSizeMax"
          aria-label="增大字号"
          @click="$emit('fontSizeStep', 1)"
        >
          <span aria-hidden="true">+</span>
        </button>
      </span>
    </div>

    <div class="chat-display-setting">
      <span class="chat-display-setting__label">行距</span>
      <span class="chat-display-setting__control">
        <button
          type="button"
          class="chat-display-setting__step"
          :disabled="lineHeight <= lineHeightMin"
          aria-label="减小行距"
          @click="$emit('lineHeightStep', -0.1)"
        >
          <span aria-hidden="true">−</span>
        </button>
        <output>{{ lineHeight.toFixed(1) }}</output>
        <button
          type="button"
          class="chat-display-setting__step"
          :disabled="lineHeight >= lineHeightMax"
          aria-label="增大行距"
          @click="$emit('lineHeightStep', 0.1)"
        >
          <span aria-hidden="true">+</span>
        </button>
      </span>
    </div>
  </div>
</template>

<style lang="scss" scoped>
.chat-display-settings {
  display: grid;
  gap: 2px;
  margin-bottom: 4px;
  padding: 2px;
  border-bottom: 1px solid var(--el-border-color-extra-light);
}

.chat-display-setting {
  display: flex;
  min-height: 40px;
  align-items: center;
  gap: 10px;
  padding: 4px 8px;
  border-radius: 8px;
  transition: background-color 0.16s;

  &:hover {
    background: var(--el-fill-color-lighter);
  }
}

.chat-display-setting__label {
  display: flex;
  min-width: 0;
  flex: 1;
  align-items: baseline;
  gap: 6px;
  color: var(--el-text-color-regular);
  font-size: 12.5px;
  font-weight: 550;
  line-height: 1.35;

  small {
    color: var(--el-text-color-placeholder);
    font-size: 10.5px;
    font-weight: 400;
  }
}

.chat-display-setting__control {
  display: inline-flex;
  flex: none;
  height: 30px;
  align-items: center;
  overflow: hidden;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 7px;
  background: var(--el-bg-color);

  output {
    display: inline-flex;
    min-width: 54px;
    height: 100%;
    align-items: center;
    justify-content: center;
    padding: 0 6px;
    color: var(--el-text-color-primary);
    font-size: 11.5px;
    font-variant-numeric: tabular-nums;
    line-height: 1;
  }
}

.chat-display-setting__step {
  display: grid;
  width: 30px;
  height: 30px;
  padding: 0;
  place-items: center;
  border: 0;
  color: var(--el-text-color-secondary);
  background: transparent;
  font-size: 15px;
  line-height: 1;
  cursor: pointer;
  transition:
    color 0.15s,
    background-color 0.15s;

  &:hover:not(:disabled) {
    color: var(--el-color-primary);
    background: var(--el-color-primary-light-9);
  }

  &:focus-visible {
    outline: 1px solid var(--el-color-primary);
    outline-offset: -2px;
  }

  &:disabled {
    color: var(--el-text-color-disabled);
    cursor: default;
  }
}
</style>
