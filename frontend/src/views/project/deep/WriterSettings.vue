<template>
  <div class="writer-settings" :class="{ disabled }">
    <div class="ws-row">
      <div class="ws-label">
        <el-switch
          :model-value="options.fewShot"
          :disabled="disabled || !fewShotAvailable"
          size="small"
          @update:model-value="patch('fewShot', $event)"
        />
        <span class="ws-name">去 AI 味语感样本</span>
        <el-tooltip placement="top" :show-after="300">
          <template #content>
            <div class="ws-tip">
              用示例教模型把参数写成叙述、把判断写具体；不替代事实、数值与结构规则。<br />
              系统级开关关闭时不可用。
            </div>
          </template>
          <el-icon class="ws-help"><QuestionFilled /></el-icon>
        </el-tooltip>
        <el-tag v-if="!fewShotAvailable" size="small" type="info" effect="plain" round>系统已关闭</el-tag>
      </div>

      <div class="ws-density">
        <span class="ws-name">素材密度</span>
        <el-radio-group
          :model-value="options.materialMode"
          :disabled="disabled"
          size="small"
          @update:model-value="patch('materialMode', $event)"
        >
          <el-radio-button value="compact">精简</el-radio-button>
          <el-radio-button value="standard">标准</el-radio-button>
        </el-radio-group>
        <span class="ws-cap">每节 ≤{{ currentCap }} 条事实{{ options.materialMode === 'compact' ? '（推荐）' : '' }}</span>
      </div>

      <el-popover placement="bottom-end" trigger="click" :width="250" :disabled="disabled">
        <template #reference>
          <el-button size="small" text type="primary" :disabled="disabled">高级</el-button>
        </template>
        <div class="ws-advanced">
          <div class="ws-adv-title">语感样本选择</div>
          <el-radio-group
            :model-value="options.fewShotSet"
            :disabled="!options.fewShot || !fewShotAvailable"
            size="small"
            @update:model-value="patch('fewShotSet', $event)"
          >
            <el-radio value="auto">自动</el-radio>
            <el-radio value="A">A</el-radio>
            <el-radio value="B">B</el-radio>
          </el-radio-group>
          <p class="ws-adv-hint">默认按风格自动轮换；显式 A/B 用于对比同一风格的两种语感。</p>
        </div>
      </el-popover>
    </div>

    <div class="ws-summary">本次：{{ summaryText }}</div>
  </div>
</template>

<script setup>
import { computed } from 'vue'
import { QuestionFilled } from '@element-plus/icons-vue'
import { WRITE_OPTIONS_DEFAULT } from '../../../composables/useWriteOptions'

const props = defineProps({
  /** v-model: {materialMode, fewShot, fewShotSet} */
  modelValue: { type: Object, default: () => ({ ...WRITE_OPTIONS_DEFAULT }) },
  /** /deep/write-options 元信息 {caps, fewShotAvailable, materialModes, fewShotSets, ...} */
  meta: { type: Object, default: () => ({}) },
  disabled: { type: Boolean, default: false }
})
const emit = defineEmits(['update:modelValue'])

const options = computed(() => ({ ...WRITE_OPTIONS_DEFAULT, ...(props.modelValue || {}) }))
const caps = computed(() => {
  const c = props.meta?.caps || {}
  return {
    compact: Number(c.compact) > 0 ? Number(c.compact) : 6,
    standard: Number(c.standard) > 0 ? Number(c.standard) : 10
  }
})
const fewShotAvailable = computed(() => props.meta?.fewShotAvailable !== false)
const currentCap = computed(() => options.value.materialMode === 'standard' ? caps.value.standard : caps.value.compact)

const patch = (key, value) => {
  if (props.disabled) return
  emit('update:modelValue', { ...options.value, [key]: value })
}

const densityLabel = computed(() => options.value.materialMode === 'standard' ? '标准素材' : '精简素材')
const sampleLabel = computed(() => {
  if (!fewShotAvailable.value) return '系统已关闭语感样本'
  if (!options.value.fewShot) return '不使用语感样本'
  if (options.value.fewShotSet === 'A' || options.value.fewShotSet === 'B') return `样本 ${options.value.fewShotSet}`
  return '样本按风格自动'
})
const summaryText = computed(() => `${densityLabel.value} · ${sampleLabel.value}`)
</script>

<style scoped>
.writer-settings {
  display: flex;
  flex-direction: column;
  gap: var(--sp-2);
  padding: var(--sp-4) var(--sp-5);
  border: 1px solid var(--line);
  border-radius: var(--radius-sm);
  background: var(--el-fill-color-lighter);
  margin: var(--sp-4) 0;
}
.writer-settings.disabled { opacity: .62; }
.ws-row { display: flex; align-items: center; gap: var(--sp-5); flex-wrap: wrap; }
.ws-label { display: flex; align-items: center; gap: var(--sp-2); min-width: 0; }
.ws-name { font-size: var(--fs-13); line-height: var(--lh-13); color: var(--ink); font-weight: 600; }
.ws-help { color: var(--faint); cursor: help; }
.ws-tip { font-size: var(--fs-12); line-height: 1.7; max-width: 260px; }
.ws-density { display: flex; align-items: center; gap: var(--sp-2); flex-wrap: wrap; }
.ws-cap { font-size: var(--fs-12); color: var(--muted); }
.ws-summary { font-size: var(--fs-12); color: var(--faint); }
.ws-row :deep(.el-button.is-text) { padding: 0 var(--sp-1); }
.ws-advanced .ws-adv-title { font-size: var(--fs-12); font-weight: 700; color: var(--ink); margin-bottom: var(--sp-2); }
.ws-adv-hint { margin: var(--sp-2) 0 0; font-size: var(--fs-12); line-height: 1.6; color: var(--muted); }
</style>
