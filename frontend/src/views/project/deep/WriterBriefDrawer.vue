<template>
  <el-drawer
    :model-value="modelValue"
    title="预览写作简报"
    size="720px"
    :close-on-click-modal="false"
    destroy-on-close
    @update:model-value="$emit('update:modelValue', $event)"
  >
    <div class="wb-drawer">
      <div v-if="loading" class="wb-loading">
        <el-skeleton :rows="8" animated />
      </div>

      <el-alert
        v-else-if="error"
        type="error"
        :closable="false"
        show-icon
        :title="error"
        class="wb-error"
      >
        <template #default>
          <el-button size="small" type="primary" plain @click="load">重试</el-button>
        </template>
      </el-alert>

      <template v-else-if="data">
        <!-- 顶部统计:这份简报就是写作模型实际拿到的素材 -->
        <div class="wb-stats">
          <div class="wb-stat"><span class="k">保留节数</span><span class="v">{{ stats.keptSections ?? '—' }}</span></div>
          <div class="wb-stat"><span class="k">合并</span><span class="v">{{ stats.mergedSections ?? 0 }}</span></div>
          <div class="wb-stat"><span class="k">删除</span><span class="v">{{ stats.droppedSections ?? 0 }}</span></div>
          <div class="wb-stat"><span class="k">进入写作事实</span><span class="v">{{ stats.usedFacts ?? '—' }}</span></div>
          <div class="wb-stat"><span class="k">未进入事实</span><span class="v">{{ stats.omittedFacts ?? 0 }}</span></div>
          <div class="wb-stat"><span class="k">每节上限</span><span class="v">{{ stats.perSectionCap > 0 ? stats.perSectionCap + ' 条' : '不限' }}</span></div>
          <div class="wb-stat"><span class="k">语感样本</span><span class="v">{{ sampleLabel }}</span></div>
        </div>

        <div v-if="data.readerQuestion" class="wb-reader">读者问题：{{ data.readerQuestion }}</div>
        <div v-if="data.thesis" class="wb-thesis"><span class="wb-thesis-k">全文主张</span>{{ data.thesis }}</div>

        <div v-if="!sections.length" class="wb-empty">本次投影没有可写作的节,请回到蓝图补充 claim 或证据绑定。</div>
        <section v-for="(s, i) in sections" :key="s.sectionId || i" class="wb-section">
          <div class="wb-section-head">
            <span class="wb-index">{{ s.sectionId || `S${i + 1}` }}</span>
            <span class="wb-heading">{{ s.heading || '(无建议主题)' }}</span>
            <el-tag size="small" :type="covType(s.coverage)" effect="plain" round>{{ covLabel(s.coverage) }}</el-tag>
            <span class="wb-role">{{ roleLabel(s.role) }}</span>
          </div>
          <div v-if="s.takeaway" class="wb-takeaway"><span class="wb-k">本节要讲清</span>{{ s.takeaway }}</div>
          <div class="wb-facts">
            <div v-if="!(s.facts || []).length" class="wb-fact-empty">本节无绑定事实</div>
            <div v-for="(f, j) in (s.facts || [])" :key="(f.key || 'f') + '-' + j" class="wb-fact">
              <span class="wb-fact-key">{{ f.key }}</span>
              <span v-if="f.value" class="wb-fact-value">{{ f.value }}</span>
              <el-tag v-if="f.kind" size="small" effect="plain" round class="wb-kind">{{ kindLabel(f.kind) }}</el-tag>
              <p v-if="f.snippet" class="wb-fact-snippet">{{ f.snippet }}</p>
            </div>
          </div>
        </section>

        <el-collapse v-if="(warnings || []).length || stats.omittedFacts > 0" class="wb-extra">
          <el-collapse-item v-if="stats.omittedFacts > 0" :title="`未进入写作的事实 ${stats.omittedFacts} 条`">
            <p class="wb-extra-text">
              超出一节 {{ stats.perSectionCap }} 条上限或未绑定到任何节的事实不会进入写作 prompt;
              如需保留,请回到蓝图补充 entryKeys 或改用「标准」素材密度。
            </p>
          </el-collapse-item>
          <el-collapse-item v-if="(warnings || []).length" :title="`投影提示 ${warnings.length} 条`">
            <ul class="wb-warnings"><li v-for="(w, i) in warnings" :key="i">{{ w }}</li></ul>
          </el-collapse-item>
        </el-collapse>

        <p class="wb-note">这份预览就是写作模型看到的素材，不会修改蓝图或事实手册。</p>
      </template>
    </div>
  </el-drawer>
</template>

<script setup>
import { computed, ref, watch } from 'vue'
import { projectApi } from '../../../api'

const props = defineProps({
  modelValue: { type: Boolean, default: false },
  projectId: { type: [String, Number], default: null },
  briefId: { type: [String, Number], default: null },
  /** 当前蓝图(对象或 JSON 字符串;可未保存/未确认) */
  blueprint: { type: [Object, String], default: null },
  /** 写作选项 {materialMode, fewShot, fewShotSet} */
  writeOptions: { type: Object, default: null }
})
const emit = defineEmits(['update:modelValue'])

const loading = ref(false)
const error = ref('')
const data = ref(null)

const sections = computed(() => Array.isArray(data.value?.sections) ? data.value.sections : [])
const stats = computed(() => data.value?.stats || {})
const warnings = computed(() => Array.isArray(data.value?.warnings) ? data.value.warnings : [])
const sampleLabel = computed(() => {
  const fs = data.value?.fewShot
  if (!fs || fs.enabled === false) return '不使用'
  const set = fs.set || 'auto'
  return set === 'auto' ? '按风格自动' : `样本 ${set}`
})

const toJson = (v) => {
  if (v == null) return null
  if (typeof v === 'string') return v
  try { return JSON.stringify(v) } catch { return null }
}

const load = async () => {
  if (props.projectId == null || props.briefId == null) {
    error.value = '缺少项目或简报信息，请刷新页面后重试'
    data.value = null
    return
  }
  loading.value = true
  error.value = ''
  try {
    const res = await projectApi.previewWriterBrief(
      props.projectId,
      props.briefId,
      toJson(props.blueprint),
      props.writeOptions || null
    )
    if (res?.code === 0) {
      data.value = res.data || null
    } else {
      error.value = res?.msg || '写作简报预览失败'
      data.value = null
    }
  } catch (e) {
    error.value = e?.response?.data?.msg || e?.message || '网络异常，请稍后重试'
    data.value = null
  } finally {
    loading.value = false
  }
}

watch(() => props.modelValue, (visible) => {
  if (visible) load()
})

const covLabel = (c) => ({ COVERED: '已覆盖', PARTIAL: '部分覆盖', MISSING: '未覆盖' }[c] || c || '—')
const covType = (c) => ({ COVERED: 'success', PARTIAL: 'warning', MISSING: 'danger' }[c] || 'info')
const roleLabel = (r) => ({ HOOK: '开篇', CONTEXT: '背景', ARGUMENT: '论证', EVIDENCE: '证据', COUNTER: '反方', CONCLUSION: '结论' }[r] || r || '')
const kindLabel = (k) => (k === 'param' ? '参数' : '背景')
</script>

<style scoped>
.wb-drawer { display: flex; flex-direction: column; gap: var(--sp-4); }
.wb-loading { padding: var(--sp-3) 0; }
.wb-error :deep(.el-alert__content) { display: flex; flex-direction: column; gap: var(--sp-2); }

.wb-stats { display: grid; grid-template-columns: repeat(auto-fit, minmax(110px, 1fr)); gap: var(--sp-2) var(--sp-4); padding: var(--sp-3) var(--sp-4); background: var(--el-fill-color-lighter); border-radius: var(--radius-sm); }
.wb-stat { display: flex; flex-direction: column; gap: 2px; }
.wb-stat .k { font-size: var(--fs-12); color: var(--faint); line-height: var(--lh-12); }
.wb-stat .v { font-size: var(--fs-16); font-weight: 700; color: var(--ink); line-height: var(--lh-16); }

.wb-reader { font-size: var(--fs-13); color: var(--muted); }
.wb-thesis { font-size: var(--fs-14); line-height: var(--lh-16); color: var(--ink); padding: var(--sp-3) var(--sp-4); border-left: 3px solid var(--brand); background: var(--brand-weak); border-radius: var(--radius-xs); }
.wb-thesis-k { font-weight: 700; margin-right: var(--sp-2); color: var(--brand-strong); }
.wb-empty { padding: var(--sp-5); color: var(--faint); font-size: var(--fs-13); text-align: center; }

.wb-section { border: 1px solid var(--line); border-radius: var(--radius-sm); padding: var(--sp-3) var(--sp-4); }
.wb-section-head { display: flex; align-items: center; gap: var(--sp-2); flex-wrap: wrap; margin-bottom: var(--sp-2); }
.wb-index { display: inline-flex; align-items: center; justify-content: center; min-width: 24px; height: 22px; padding: 0 var(--sp-1); border-radius: var(--radius-xs); background: var(--brand-weak); color: var(--brand-strong); font-size: var(--fs-12); font-weight: 700; }
.wb-heading { font-weight: 700; font-size: var(--fs-14); color: var(--ink); }
.wb-role { font-size: var(--fs-12); color: var(--faint); }
.wb-takeaway { font-size: var(--fs-13); line-height: var(--lh-14); color: var(--ink); margin-bottom: var(--sp-2); }
.wb-k { color: var(--faint); margin-right: var(--sp-2); font-size: var(--fs-12); }

.wb-facts { display: flex; flex-direction: column; gap: var(--sp-1); padding-top: var(--sp-2); border-top: 1px dashed var(--line); }
.wb-fact { display: flex; align-items: baseline; gap: var(--sp-2); flex-wrap: wrap; }
.wb-fact-key { font-size: var(--fs-12); font-weight: 600; color: var(--muted); }
.wb-fact-value { font-size: var(--fs-13); font-weight: 700; color: var(--ink); }
.wb-kind { flex-shrink: 0; }
.wb-fact-snippet { flex-basis: 100%; margin: 0 0 var(--sp-1); font-size: var(--fs-12); line-height: 1.6; color: var(--faint); }
.wb-fact-empty { font-size: var(--fs-12); color: var(--faint); }

.wb-extra { margin-top: var(--sp-1); }
.wb-extra-text { margin: 0; font-size: var(--fs-12); line-height: 1.7; color: var(--muted); }
.wb-warnings { margin: 0; padding-left: var(--sp-6); }
.wb-warnings li { font-size: var(--fs-12); line-height: 1.7; color: var(--muted); }

.wb-note { margin: 0; padding-top: var(--sp-3); border-top: 1px solid var(--line); font-size: var(--fs-12); color: var(--faint); line-height: 1.7; }
</style>
