<script setup lang="ts">
const props = withDefaults(
  defineProps<{
    zoom: number
    fontSize: number
    lineHeight: number
    limitMaxWidth: boolean
    maxWidth: number
    zoomMin?: number
    zoomMax?: number
    fontSizeMin?: number
    fontSizeMax?: number
    lineHeightMin?: number
    lineHeightMax?: number
    maxWidthMin?: number
    maxWidthMax?: number
  }>(),
  {
    zoomMin: 75,
    zoomMax: 200,
    fontSizeMin: 13,
    fontSizeMax: 24,
    lineHeightMin: 1.4,
    lineHeightMax: 2.4,
    maxWidthMin: 320,
    maxWidthMax: 2400
  }
)

const emit = defineEmits<{
  zoomStep: [delta: number]
  fontSizeStep: [delta: number]
  lineHeightStep: [delta: number]
  limitMaxWidthChange: [value: boolean]
  maxWidthChange: [value: number]
}>()

function updateLimitMaxWidth(value: boolean | string | number): void {
  emit('limitMaxWidthChange', Boolean(value))
}

function commitMaxWidth(event: Event): void {
  const input = event.target as HTMLInputElement
  const parsed = '' === input.value.trim() ? Number.NaN : Number(input.value)
  const fallback = props.maxWidth
  const bounded = Number.isFinite(parsed)
    ? Math.min(props.maxWidthMax, Math.max(props.maxWidthMin, Math.round(parsed)))
    : fallback
  input.value = String(bounded)
  emit('maxWidthChange', bounded)
}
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

    <div class="chat-display-setting chat-display-setting--width">
      <div class="chat-display-setting__width-head">
        <span class="chat-display-setting__label">
          限制最大宽度
          <small>消息与输入框</small>
        </span>
        <el-switch
          :model-value="limitMaxWidth"
          size="small"
          aria-label="是否限制对话最大宽度"
          @change="updateLimitMaxWidth"
        />
      </div>
      <label class="chat-display-setting__width-field" :class="{ 'is-disabled': !limitMaxWidth }">
        <span>最大宽度</span>
        <span class="chat-display-setting__width-input">
          <input
            type="number"
            :value="maxWidth"
            :min="maxWidthMin"
            :max="maxWidthMax"
            :disabled="!limitMaxWidth"
            step="10"
            inputmode="numeric"
            aria-label="对话最大宽度"
            @change="commitMaxWidth"
          />
          <span aria-hidden="true">px</span>
        </span>
      </label>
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

.chat-display-setting--width {
  flex-direction: column;
  align-items: stretch;
  gap: 6px;
  padding-top: 7px;
  padding-bottom: 7px;
}

.chat-display-setting__width-head {
  display: flex;
  align-items: center;
  gap: 10px;

  :deep(.el-switch) {
    flex: none;
  }
}

.chat-display-setting__width-field {
  display: flex;
  min-height: 28px;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding-left: 2px;
  color: var(--el-text-color-secondary);
  font-size: 11.5px;
  cursor: pointer;
  transition: opacity 0.15s;

  &.is-disabled {
    opacity: 0.48;
    cursor: default;
  }
}

.chat-display-setting__width-input {
  display: inline-flex;
  width: 98px;
  height: 28px;
  overflow: hidden;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 7px;
  background: var(--el-bg-color);
  transition: border-color 0.15s;

  &:focus-within {
    border-color: var(--el-color-primary);
  }

  input {
    min-width: 0;
    flex: 1;
    padding: 0 2px 0 8px;
    border: 0;
    outline: 0;
    background: transparent;
    color: var(--el-text-color-primary);
    font: inherit;
    font-size: 11.5px;
    font-variant-numeric: tabular-nums;
    text-align: right;

    &:disabled {
      color: var(--el-text-color-disabled);
      cursor: default;
    }
  }

  > span {
    display: inline-flex;
    width: 25px;
    align-items: center;
    justify-content: center;
    color: var(--el-text-color-placeholder);
    font-size: 10.5px;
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
