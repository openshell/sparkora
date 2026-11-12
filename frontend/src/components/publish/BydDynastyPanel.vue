<template>
  <section class="panel byd-panel">
    <div class="panel-head">
      <span class="panel-title">BYD 王朝小程序本地推送</span>
      <span class="panel-hint">任务由服务端编排，写入由本机 Windows Agent 完成</span>
    </div>

    <el-alert v-if="loadError" type="error" :closable="false" show-icon title="BYD 推送状态加载失败" :description="loadError" />
    <el-alert v-else-if="loaded && !state.agentConfigured" type="warning" :closable="false" show-icon
              title="BYD 推送通道未启用" :description="state.agentDisabledReason || '服务端缺少 BYD Agent 配置'" />
    <el-alert v-else-if="loaded && !state.agentOnline" type="warning" :closable="false" show-icon
              title="本机 Agent 离线" description="请在微信所在 Windows 电脑启动 Local Agent；Agent 不在线时无法创建推送任务。" />
    <el-alert v-else-if="loaded && !preflightReady" type="error" :closable="false" show-icon
              title="本机预检未通过" :description="preflightErrors.join('；')" />

    <el-alert v-if="!mediaReady" type="warning" :closable="false" show-icon
              title="媒体尚未准备完成，推送已禁用" :description="mediaBlockReason || '请回到编辑步检查正文媒体。'" />

    <el-alert v-if="!titleReady" type="warning" :closable="false" show-icon
              title="标题不符合小程序要求，推送已禁用" :description="titleBlockReason || '标题需为 5-25 字'" />

    <el-alert v-if="state.lastError" type="error" :closable="false" show-icon title="最近一次 BYD 推送失败" :description="state.lastError" />

    <div v-if="state.publishedAt" class="state-success">
      <el-icon color="var(--ok)"><SuccessFilled /></el-icon>
      <span>已推送到王朝小程序草稿箱：{{ shortTime(state.publishedAt) }}</span>
    </div>

    <div v-else-if="preflightReady" class="state-ready">
      <el-icon color="var(--ok)"><SuccessFilled /></el-icon>
      <span>Agent 已在线且本地预检通过，可以创建推送任务。</span>
    </div>

    <div class="media-summary">
      <el-tag size="small" effect="plain" :type="Number(mediaSummary.imageCount) ? 'success' : 'info'">图片 {{ Number(mediaSummary.imageCount) || 0 }}</el-tag>
      <el-tag size="small" effect="plain" :type="Number(mediaSummary.videoCount) ? 'success' : 'info'">视频 {{ Number(mediaSummary.videoCount) || 0 }}</el-tag>
      <el-tag v-if="Number(mediaSummary.pendingCount)" size="small" type="warning" effect="plain">待准备 {{ Number(mediaSummary.pendingCount) }}</el-tag>
      <el-tag v-if="Number(mediaSummary.unresolvedCount)" size="small" type="danger" effect="plain">失效 {{ Number(mediaSummary.unresolvedCount) }}</el-tag>
    </div>

    <div class="agent-grid">
      <div><span>Agent</span><code>{{ state.agentId || '未连接' }}</code></div>
      <div><span>机器</span><span>{{ state.agentMachineName || '-' }}</span></div>
      <div><span>Agent 版本</span><span>{{ state.agentVersion || '-' }}</span></div>
      <div><span>草稿数量</span><span>{{ draftCount }}</span></div>
      <div><span>微信进程</span><span>{{ wechatRunning ? '运行中' : '已退出' }}</span></div>
      <div><span>预检</span><span>{{ preflightReady ? '通过' : '未通过' }}</span></div>
    </div>

    <div class="circle-form">
      <el-form label-width="96px" @submit.prevent>
        <el-form-item label="圈子">
          <div class="circle-control">
            <el-switch v-model="includeCircle" active-text="携带圈子"
                       :disabled="!editor || submitting || !circleConfigured" @change="onCircleChange" />
            <span v-if="circleConfigured" class="circle-name">圈子：{{ state.circleTitle }}</span>
            <span v-else class="circle-missing-tip">{{ circleDisabledReason }}</span>
          </div>
        </el-form-item>
      </el-form>
      <p class="safety-tip">
        推送前必须完全退出微信电脑端（包括托盘），否则本机 Agent 会拒绝写入 MMKV。任务写入的是小程序草稿箱，不会修改公众号发布字段。
      </p>
      <el-button type="primary" :loading="submitting" :disabled="!canCreate" @click="createJob">
        推送到王朝小程序草稿箱
      </el-button>
      <el-button plain :loading="loading" :disabled="submitting" @click="reload">刷新状态</el-button>
    </div>

    <div v-if="job" class="job-status" :class="{ 'job-failed': job.status === 'FAILED' }">
      <div class="job-head">
        <span>最近任务：{{ statusLabel(job.status) }}</span>
        <code>{{ job.jobId }}</code>
      </div>
      <div class="job-meta">
        <span v-if="job.status === 'RUNNING'">本机 Agent 正在执行，请保持微信完全退出。</span>
        <span v-else-if="job.status === 'PENDING'">等待本机 Agent 领取。</span>
        <span v-else-if="job.status === 'SUCCESS'">草稿 ID：<code>{{ successDraftId }}</code></span>
        <span v-else-if="job.status === 'FAILED'">{{ job.errorMessage || '本机执行失败' }}</span>
      </div>
    </div>

    <div class="history">
      <div class="history-head">
        <span class="panel-title">推送历史</span>
        <span class="panel-hint">每次推送都会新增记录，草稿箱会被覆盖</span>
      </div>
      <el-alert v-if="historyError" type="error" :closable="false" show-icon
                title="推送历史加载失败" :description="historyError" />
      <template v-else>
        <el-table v-if="historyLoading || historyRows.length" v-loading="historyLoading"
                  :data="historyRows" size="small" class="history-table">
          <el-table-column label="时间" width="150">
            <template #default="{ row }">{{ shortTime(row.createdAt) }}</template>
          </el-table-column>
          <el-table-column label="状态" width="90">
            <template #default="{ row }">
              <el-tag size="small" effect="plain" :type="historyTagType(row.status)">
                {{ statusLabel(row.status) }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="草稿数" width="80">
            <template #default="{ row }">{{ row.result?.draftCount ?? '-' }}</template>
          </el-table-column>
          <el-table-column label="结果 / 错误" min-width="180">
            <template #default="{ row }">
              <span :class="{ 'history-error': row.status === 'FAILED' }">
                {{ row.errorMessage || (row.status === 'SUCCESS' ? '已写入草稿箱' : '-') }}
              </span>
            </template>
          </el-table-column>
          <el-table-column label="任务 ID" width="110">
            <template #default="{ row }"><code>{{ (row.jobId || '').slice(0, 8) }}</code></template>
          </el-table-column>
        </el-table>
        <el-empty v-else description="暂无推送记录" :image-size="60" />
        <el-pagination v-if="historyTotal > historySize" class="history-pager" small background
                       layout="prev, pager, next, total"
                       :total="historyTotal" :page-size="historySize"
                       :current-page="historyPage"
                       @current-change="(p) => loadHistory(p, { notify: true })" />
      </template>
    </div>
  </section>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { SuccessFilled } from '@element-plus/icons-vue'
import { bydApi } from '../../api'
import { useUserStore } from '../../store/user'

const props = defineProps({
  projectId: { type: [Number, String], required: true },
  editorOrAbove: { type: Boolean, default: false },
  mediaReady: { type: Boolean, default: false },
  mediaBlockReason: { type: String, default: '' },
  titleReady: { type: Boolean, default: true },
  titleBlockReason: { type: String, default: '' },
  mediaSummary: { type: Object, default: () => ({ imageCount: 0, videoCount: 0, pendingCount: 0, unresolvedCount: 0, unreadyCount: 0 }) }
})

const userStore = useUserStore()
const editor = computed(() => props.editorOrAbove === true || userStore.isEditorOrAbove === true)
const mediaReady = computed(() => props.mediaReady === true)
const titleReady = computed(() => props.titleReady !== false)
const loaded = ref(false)
const loading = ref(false)
const loadError = ref('')
const submitting = ref(false)
const includeCircle = ref(false)
const circleSelectionTouched = ref(false)
// 推送历史：只读分页摘要，不含 payload/媒体清单/本机路径
const historyRows = ref([])
const historyTotal = ref(0)
const historyPage = ref(1)
const historySize = 10
const historyLoading = ref(false)
const historyError = ref('')
const state = ref({
  agentConfigured: false,
  agentOnline: false,
  agentId: null,
  agentMachineName: null,
  agentVersion: null,
  agentPreflightReady: false,
  agentPreflight: null,
  agentDisabledReason: null,
  circleConfigured: false,
  circleId: null,
  circleTitle: null,
  circleDisabledReason: null,
  publishedAt: null,
  lastError: null,
  lastJobId: null,
  lastDraftCount: null,
  latestJob: null
})
let pollTimer = null

const preflight = computed(() => state.value.agentPreflight || {})
const checks = computed(() => preflight.value.checks || {})
const draftCount = computed(() => checks.value.mmkvDraftCount ?? state.value.lastDraftCount ?? '-')
const preflightReady = computed(() => !!state.value.agentOnline && !!state.value.agentPreflightReady)
const preflightErrors = computed(() => {
  const errors = preflight.value.errors
  if (Array.isArray(errors) && errors.length) return errors
  if (preflight.value.ready === false) return ['本机环境暂不可用，请查看 Local Agent 日志后重新心跳']
  return []
})
const wechatRunning = computed(() => (checks.value.wechatProcessesRunning || []).length > 0)
const circleConfigured = computed(() => state.value.circleConfigured === true && !!state.value.circleId && !!state.value.circleTitle)
const circleDisabledReason = computed(() => state.value.circleDisabledReason
  || '服务端未配置完整的 BYD 小程序圈子 ID 和圈子名称')
const job = computed(() => state.value.latestJob)
// 成功态优先使用任务回传结果；旧响应可能只在项目状态中原子保存了同任务 draftId。
const successDraftId = computed(() => {
  const resultDraftId = job.value?.result?.draftId
  if (resultDraftId) return resultDraftId
  const sameJob = !!job.value?.jobId && job.value.jobId === state.value.lastJobId
  return sameJob && state.value.lastDraftId ? state.value.lastDraftId : '-'
})
const canCreate = computed(() => editor.value && preflightReady.value && mediaReady.value && titleReady.value && !job.value?.status?.match?.(/^(PENDING|RUNNING)$/))

const shortTime = (value) => value ? new Date(value).toLocaleString('zh-CN', { hour12: false }) : '-'
const statusLabel = (value) => ({
  PENDING: '待领取', RUNNING: '执行中', SUCCESS: '成功', FAILED: '失败'
}[value] || value || '-')
const historyTagType = (value) => ({
  SUCCESS: 'success', FAILED: 'danger', RUNNING: 'warning', PENDING: 'info'
}[value] || 'info')

function onCircleChange(value) {
  circleSelectionTouched.value = true
  if (value && !circleConfigured.value) includeCircle.value = false
}

async function loadState(showError = false) {
  loading.value = loading.value || !loaded.value
  try {
    const res = await bydApi.state(props.projectId)
    if (res.code !== 0 || !res.data) throw new Error(res.msg || '查询 BYD 推送状态失败')
    const data = res.data
    state.value = { ...state.value, ...data }
    if (data.circleConfigured !== true || !data.circleId || !data.circleTitle) {
      // 配置失效时绝不保留“携带圈子”的待提交状态。
      includeCircle.value = false
    } else if (!circleSelectionTouched.value) {
      includeCircle.value = true
    }
    loaded.value = true
    loadError.value = ''
  } catch (error) {
    loadError.value = error.response?.data?.msg || error.message || '请求失败'
    if (showError) ElMessage.error(loadError.value)
  } finally {
    loading.value = false
  }
}

async function createJob() {
  submitting.value = true
  try {
    const res = await bydApi.createJob(props.projectId, {
      useCircle: circleConfigured.value && includeCircle.value
    })
    if (res.code !== 0 || !res.data) throw new Error(res.msg || '创建 BYD 推送任务失败')
    const data = res.data
    ElMessage.success('BYD 推送任务已创建，等待本机 Agent 领取')
    state.value = { ...state.value, ...data, publishedAt: null, latestJob: data }
    await loadHistory(1)
    startPolling()
  } catch (error) {
    ElMessage.error(error.response?.data?.msg || error.message || '创建 BYD 推送任务失败')
  } finally {
    submitting.value = false
  }
}

async function loadHistory(page = historyPage.value, { notify = false } = {}) {
  historyLoading.value = true
  historyError.value = ''
  try {
    const res = await bydApi.listJobs(props.projectId, { page, size: historySize })
    if (res.code !== 0 || !res.data) throw new Error(res.msg || '查询推送历史失败')
    historyRows.value = res.data.rows || []
    historyTotal.value = res.data.total || 0
    historyPage.value = res.data.page || page
  } catch (error) {
    // 历史加载失败只影响历史区块，不阻塞推送面板其它功能。
    historyError.value = error.response?.data?.msg || error.message || '查询推送历史失败'
    if (notify) ElMessage.error(historyError.value)
  } finally {
    historyLoading.value = false
  }
}

function startPolling() {
  stopPolling()
  pollTimer = setInterval(async () => {
    await loadState(false)
    if (job.value && ['SUCCESS', 'FAILED'].includes(job.value.status)) {
      stopPolling()
      loadHistory()
    }
  }, 3000)
}

function stopPolling() {
  if (pollTimer) clearInterval(pollTimer)
  pollTimer = null
}

function reload() {
  loadState(true)
  loadHistory(historyPage.value)
}

onMounted(() => {
  loadState(true)
  loadHistory(1)
  startPolling()
})

onBeforeUnmount(stopPolling)
</script>

<style scoped>
.byd-panel { margin-top: 18px; }
.panel { background: var(--panel, #fff); border: 1px solid var(--line, #e8e8e8); border-radius: 12px; padding: 16px; }
.panel-head { display: flex; justify-content: space-between; align-items: baseline; margin-bottom: 14px; }
.panel-title { font-size: 16px; font-weight: 600; }
.panel-hint { color: var(--faint, #8a8f98); font-size: 12px; }
.byd-panel .el-alert + .el-alert { margin-top: 10px; }
.media-summary { display: flex; flex-wrap: wrap; gap: 8px; margin: 12px 0; }
.state-success, .state-ready { display: flex; gap: 8px; align-items: center; margin: 12px 0; }
.agent-grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 10px; margin-bottom: 14px; }
.agent-grid > div { padding: 10px; border: 1px solid var(--line, #ededed); border-radius: 8px; background: var(--soft, #fafafa); }
.agent-grid span:first-child { display: block; color: var(--faint, #8a8f98); font-size: 12px; margin-bottom: 4px; }
.circle-form { border-top: 1px solid var(--line, #ededed); padding-top: 14px; }
.circle-control { display: flex; flex-wrap: wrap; align-items: center; gap: 12px; }
.circle-name { color: var(--text, #303133); font-weight: 500; }
.circle-missing-tip { color: var(--warning, #e6a23c); font-size: 12px; line-height: 1.5; }
.safety-tip { color: var(--faint, #8a8f98); font-size: 12px; line-height: 1.5; margin: 8px 0 10px; }
.job-status { margin-top: 14px; padding: 10px 12px; border-radius: 8px; background: var(--soft, #f6fff8); border: 1px solid var(--ok, #67c23a); }
.job-status.job-failed { background: #fff6f6; border-color: var(--danger, #f56c6c); }
.job-head { display: flex; align-items: center; gap: 10px; margin-bottom: 4px; }
.job-meta { color: var(--faint, #606266); font-size: 13px; }
.history { margin-top: 16px; border-top: 1px solid var(--line, #ededed); padding-top: 14px; }
.history-head { display: flex; justify-content: space-between; align-items: baseline; margin-bottom: 10px; }
.history-table { width: 100%; }
.history-error { color: var(--danger, #f56c6c); }
.history-pager { margin-top: 10px; justify-content: flex-end; }
@media (max-width: 900px) { .agent-grid { grid-template-columns: 1fr; } }
</style>
