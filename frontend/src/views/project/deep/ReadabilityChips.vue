<template>
  <div class="rd-chips">
    <el-tag size="small" effect="plain" round class="rd-tag">{{ a.sections }} 节</el-tag>
    <el-tag size="small" :type="a.bold > 4 ? 'warning' : 'success'" effect="plain" round class="rd-tag">
      加粗 {{ a.bold }}
    </el-tag>
    <el-tag size="small" :type="a.emdash > 2 ? 'warning' : 'success'" effect="plain" round class="rd-tag">
      破折号 {{ a.emdash }}
    </el-tag>

    <!-- 模板词:命中时弹层列短语 + 上下文(只提示删除/改写,不自动改文) -->
    <el-popover v-if="a.templateHits.length" placement="top" trigger="click" :width="320">
      <template #reference>
        <el-tag size="small" type="warning" effect="plain" round class="rd-tag rd-clickable">
          模板词 {{ a.templateHits.length }}
        </el-tag>
      </template>
      <div class="rd-pop">
        <div class="rd-pop-title">模板句/信息状态命中</div>
        <ul class="rd-pop-list">
          <li v-for="(h, i) in a.templateHits" :key="i">
            <b>{{ h.word }}</b>
            <span class="rd-ctx">{{ h.context }}</span>
          </li>
        </ul>
        <p class="rd-pop-hint">建议删除或改写为具体判断；本工具不会自动修改正文。</p>
      </div>
    </el-popover>
    <el-tag v-else size="small" type="success" effect="plain" round class="rd-tag">模板词 0</el-tag>

    <el-popover v-if="a.metaHeadings.length" placement="top" trigger="click" :width="320">
      <template #reference>
        <el-tag size="small" type="warning" effect="plain" round class="rd-tag rd-clickable">
          元标题 {{ a.metaHeadings.length }}
        </el-tag>
      </template>
      <div class="rd-pop">
        <div class="rd-pop-title">元叙述小标题</div>
        <ul class="rd-pop-list">
          <li v-for="(h, i) in a.metaHeadings" :key="i">{{ h.heading }}</li>
        </ul>
        <p class="rd-pop-hint">建议改为面向读者的具体小标题；本工具不会自动修改正文。</p>
      </div>
    </el-popover>

    <el-popover v-if="a.factRisks.length" placement="top" trigger="click" :width="340">
      <template #reference>
        <el-tag size="small" type="warning" effect="plain" round class="rd-tag rd-clickable">
          事实风险 {{ a.factRisks.length }}
        </el-tag>
      </template>
      <div class="rd-pop">
        <div class="rd-pop-title">数值未在白名单内</div>
        <ul class="rd-pop-list">
          <li v-for="(r, i) in a.factRisks" :key="i">
            <span v-if="r.riskLevel" class="rd-risk">{{ r.riskLevel }}</span>
            {{ r.claim || '未给出断言' }}
            <div v-if="r.suggestion" class="rd-risk-sug">{{ r.suggestion }}</div>
          </li>
        </ul>
        <p class="rd-pop-hint">建议人工核实或删除对应数字;本工具不会自动修改正文。</p>
      </div>
    </el-popover>

    <span v-if="!a.hasIssues" class="rd-ok">未发现明显模板句</span>
  </div>
</template>

<script setup>
import { computed } from 'vue'
import { analyzeReadability } from '../../../composables/useReadability'

const props = defineProps({
  contentMd: { type: String, default: '' },
  /** 版本 fact_risks(JSON 字符串或数组) */
  factRisks: { type: [String, Array], default: null }
})

const a = computed(() => analyzeReadability(props.contentMd, props.factRisks))
</script>

<style scoped>
.rd-chips { display: flex; align-items: center; gap: var(--sp-1); flex-wrap: wrap; margin: var(--sp-1) 0 var(--sp-2); }
.rd-tag { font-size: var(--fs-11); }
.rd-clickable { cursor: pointer; }
.rd-ok { font-size: var(--fs-11); color: var(--faint); }
.rd-pop { font-size: var(--fs-12); line-height: 1.6; }
.rd-pop-title { font-weight: 700; color: var(--ink); margin-bottom: var(--sp-1); }
.rd-pop-list { margin: 0; padding-left: var(--sp-5); max-height: 240px; overflow-y: auto; }
.rd-pop-list li { margin-bottom: var(--sp-1); color: var(--muted); word-break: break-word; }
.rd-pop-list b { color: var(--ink); }
.rd-ctx { margin-left: var(--sp-1); color: var(--faint); }
.rd-pop-hint { margin: var(--sp-2) 0 0; font-size: var(--fs-11); color: var(--faint); }
.rd-risk { display: inline-block; padding: 0 var(--sp-1); border-radius: var(--radius-xs); background: var(--el-color-warning-light-9); color: var(--warn); font-size: var(--fs-11); margin-right: var(--sp-1); }
.rd-risk-sug { color: var(--faint); font-size: var(--fs-11); margin-top: 2px; }
</style>
