<template>
  <div class="page">
    <div class="page-body">
      <div class="settings-card">
        <h2 class="serif">系统设置</h2>
        <p class="muted">控制文章生成时的资料检索来源；变更仅影响之后的生成，已生成产物不追溯。</p>

        <el-skeleton v-if="loading" :rows="2" animated />

        <template v-else>
          <div class="setting-row">
            <div class="setting-info">
              <div class="setting-name">内部知识库（车型 + 通用知识）</div>
              <div class="setting-desc">
                启用后，深度研究的子代理会检索本地知识库（车型参数 / 通用汽车知识），命中块作为权威数据注入。
                知识库数据质量仍在治理中，停用期间生成将优先使用外部搜索资料。
              </div>
            </div>
            <el-switch v-model="form.kbEnabled" :disabled="!canEdit" />
          </div>

          <div class="setting-row">
            <div class="setting-info">
              <div class="setting-name">外部搜索（SearxNG / Tavily）</div>
              <div class="setting-desc">
                启用后，研究子代理可联网检索公开资料；按下方策略优先使用首选源，不可用时自动降级后备源；
                单一来源的资料会标记「待核实」。
              </div>
            </div>
            <el-switch v-model="form.webSearchEnabled" :disabled="!canEdit" />
          </div>

          <div class="setting-row">
            <div class="setting-info">
              <div class="setting-name">外部搜索策略</div>
              <div class="setting-desc">
                决定子代理优先调用哪个搜索源：<b>Tavily 优先</b>使用 Tavily、不可用时降级 SearxNG（默认）；
                <b>SearxNG 优先</b>则相反；含 <b>Serper</b> 的顺序在首选源不可用时经 Serper 兜底
                （Serper 需在 .env 配置密钥，否则自动跳过）。MVP 不做双源聚合，首选源命中即停止，不重复调用付费源。
              </div>
            </div>
            <el-select v-model="form.webProviderOrder" :disabled="!canEdit || !form.webSearchEnabled" style="min-width: 200px">
              <el-option label="Tavily 优先" value="TAVILY,SEARXNG" />
              <el-option label="SearxNG 优先" value="SEARXNG,TAVILY" />
              <el-option label="Tavily 优先（Serper 兜底）" value="TAVILY,SERPER,SEARXNG" />
              <el-option label="Serper 优先" value="SERPER,TAVILY,SEARXNG" />
            </el-select>
          </div>

          <el-alert v-if="!form.kbEnabled && !form.webSearchEnabled" type="warning" :closable="false" show-icon
                    title="两项均已停用"
                    description="生成将不使用任何外部资料，仅凭模型自身知识写作，事实风险会显著升高（factRisks 将标注数据未核实）。" />

          <!-- 车型库同步(10-15-car-image-backfill R3):运行时定时设置,免重启。读 ADMIN/EDITOR(编辑器只读可见),写仅 ADMIN -->
          <div class="section-divider" aria-hidden="true"></div>
          <div class="section-head">
            <h3 class="serif">车型库同步</h3>
            <p class="muted">定时增量同步：到点自动创建增量任务，仅对「新增 / 有变化 / 未回填指纹」的车型执行同步，其余跳过。</p>
          </div>

          <div class="setting-row">
            <div class="setting-info">
              <div class="setting-name">定时增量同步</div>
              <div class="setting-desc">
                开启后按下方频率自动运行，修改无需重启；指纹一致的车型直接跳过（零下载 / 零清洗 / 零嵌入），可随时关闭。
                已知限制：官网参数表独立变化不会触发增量，需要时请在车型库同步页手动全目录重跑兜底。
              </div>
            </div>
            <el-switch v-model="form.carSyncEnabled" :disabled="!canEdit" />
          </div>

          <div class="setting-row">
            <div class="setting-info">
              <div class="setting-name">执行计划</div>
              <div class="setting-desc">
                到点自动创建车型增量任务（北京时间），保存后下一周期生效，无需重启；
                增量任务仅对有变化 / 新增 / 未回填的车型执行全量同步，其余跳过。
              </div>
            </div>
            <div class="schedule-controls">
              <el-select v-model="plan.freq" :disabled="!canEdit" style="width: 110px" @change="plan.unparsed = false">
                <el-option label="每天" value="daily" />
                <el-option label="每周" value="weekly" />
                <el-option label="每小时" value="hourly" />
              </el-select>
              <el-time-select v-if="plan.freq !== 'hourly'" v-model="plan.time" :disabled="!canEdit"
                start="00:00" end="23:45" step="00:15" placeholder="时间" style="width: 130px"
                @change="plan.unparsed = false" />
              <el-select v-if="plan.freq === 'weekly'" v-model="plan.weekday" :disabled="!canEdit"
                style="width: 110px" @change="plan.unparsed = false">
                <el-option v-for="(label, i) in WEEKDAY_LABELS" :key="label" :label="label" :value="i" />
              </el-select>
              <el-tag type="info" effect="plain">{{ describePlan(plan) }}</el-tag>
            </div>
          </div>
          <el-alert v-if="plan.unparsed" type="warning" :closable="false" show-icon
            title="原为自定义计划，保存后按所选计划执行" />

          <div class="actions" v-if="canEdit">
            <el-button type="primary" :loading="saving" @click="onSave">保存设置</el-button>
          </div>
          <p v-if="updatedAt" class="muted updated-at">最近更新：{{ updatedAt }}</p>
        </template>
      </div>
    </div>
  </div>
</template>

<script setup>
// 系统检索设置页(09-09-brief-gen-redesign R1):控制内部知识库/外部搜索启用。
// 读 ADMIN/EDITOR;写仅 ADMIN(后端 @PreAuthorize 校验,前端按角色隐藏写入口)。
import { onMounted, reactive, ref, computed } from 'vue'
import { settingApi } from '../api'
import { useUserStore } from '../store/user'
import { ElMessage } from 'element-plus'
import { cronToPlan, planToCron, describePlan, WEEKDAY_LABELS } from '../utils/carSyncSchedule'

const user = useUserStore()
const canEdit = computed(() => user.isAdmin)

const loading = ref(true)
const saving = ref(false)
const updatedAt = ref('')
// 车型库同步(10-15-car-image-backfill R3):carSyncEnabled 开关 + carSyncCron 频率,运行时生效免重启
const DEFAULT_CAR_CRON = '0 0 3 * * ?'
const form = reactive({
  kbEnabled: false,
  webSearchEnabled: true,
  webProviderOrder: 'TAVILY,SEARXNG',
  carSyncEnabled: false
})
// 执行计划（结构化）为唯一前端真源；carSyncCron 仅保存时派生，页面不展示底层表达式
const plan = reactive({ ...cronToPlan(DEFAULT_CAR_CRON) })
const carSyncCron = computed(() => planToCron(plan))

onMounted(async () => {
  try {
    const res = await settingApi.get()
    if (res.data) {
      form.kbEnabled = !!res.data.kbEnabled
      form.webSearchEnabled = !!res.data.webSearchEnabled
      // 兼容历史行:webProviderOrder 为空时保持默认 Tavily 优先
      form.webProviderOrder = res.data.webProviderOrder || 'TAVILY,SEARXNG'
      // 兼容历史行:carSync* 为空时回默认;常见表达式反解为结构化控件,非常见由 alert 提示覆盖
      form.carSyncEnabled = !!res.data.carSyncEnabled
      Object.assign(plan, cronToPlan(res.data.carSyncCron || DEFAULT_CAR_CRON))
      updatedAt.value = res.data.updatedAt ? String(res.data.updatedAt).replace('T', ' ').slice(0, 19) : ''
    }
  } catch { /* 拦截器统一提示 */ } finally { loading.value = false }
})

const onSave = async () => {
  // 开关开着时执行计划必须完整（每小时无需时间；每天/每周必须选时间）
  if (form.carSyncEnabled && plan.freq !== 'hourly' && !plan.time) {
    ElMessage.error('定时增量同步已开启，请选择执行时间')
    return
  }
  saving.value = true
  try {
    const res = await settingApi.update({
      kbEnabled: form.kbEnabled,
      webSearchEnabled: form.webSearchEnabled,
      webProviderOrder: form.webProviderOrder,
      // 车型库同步字段随保存一并上送;执行计划在此转为存储用表达式,
      // 非法值仍由后端 CronExpression.parse 兜底 → R.fail(400,中文)
      carSyncEnabled: form.carSyncEnabled,
      carSyncCron: carSyncCron.value
    })
    if (res.code === 0 && res.data) {
      updatedAt.value = res.data.updatedAt ? String(res.data.updatedAt).replace('T', ' ').slice(0, 19) : ''
      Object.assign(plan, cronToPlan(res.data.carSyncCron || carSyncCron.value))
      ElMessage.success('设置已保存')
    } else {
      ElMessage.error(res.msg || '保存失败')
    }
  } catch { /* 拦截器统一提示 */ } finally { saving.value = false }
}
</script>

<style scoped>
.settings-card {
  max-width: 720px;
  margin: 24px auto;
  padding: 24px;
  background: var(--card);
  border: 1px solid var(--line);
  border-radius: var(--radius);
  box-shadow: var(--shadow-card);
}
h2 { margin: 0 0 4px; }
.muted { color: var(--muted, #909399); font-size: 13px; }
.setting-row {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  padding: 16px 0;
  border-bottom: 1px dashed var(--line);
}
.setting-name { font-weight: 600; margin-bottom: 4px; }
.setting-desc { font-size: 13px; color: var(--muted, #909399); line-height: 1.6; }
.schedule-controls { display: flex; align-items: center; gap: var(--sp-2); flex-wrap: wrap; }
.section-divider { margin-top: 20px; border-top: 1px solid var(--line); }
.section-head { padding-top: 16px; }
.section-head h3 { margin: 0 0 4px; font-size: 16px; }
.actions { margin-top: 20px; }
.updated-at { margin-top: 8px; }
@media (max-width: 640px) {
  .settings-card { margin: 12px; padding: 16px; }
  .setting-row { flex-direction: column; gap: 8px; }
}
</style>