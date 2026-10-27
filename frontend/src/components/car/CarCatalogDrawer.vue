<template>
  <el-drawer :model-value="modelValue" title="同步官网车型" size="760px"
    :close-on-click-modal="false" destroy-on-close
    @update:model-value="$emit('update:modelValue', $event)">
    <div class="drawer-body">
      <div v-if="loading" class="loading"><el-skeleton :rows="5" animated /></div>

      <div v-else-if="error" class="state-error">
        <el-icon :size="36" color="var(--faint)"><WarningFilled /></el-icon>
        <div class="state-title">车型目录加载失败</div>
        <div class="state-msg">{{ error }}</div>
        <el-button type="primary" plain @click="loadCatalog">重试</el-button>
      </div>

      <CarCatalogGrid v-else v-model="selected" :catalog="catalog" :synced-ids="syncedIds"
        :initial-status="'not'" />
    </div>

    <template #footer>
      <div class="drawer-footer">
        <el-button :loading="loading" @click="loadCatalog">
          <el-icon class="btn-icon"><Refresh /></el-icon>刷新目录
        </el-button>
        <span v-if="busy && canWrite" class="busy-hint">已有任务运行中，完成后再发起</span>
        <div v-if="canWrite" class="footer-right">
          <!-- 「请求在途也算忙」：一键补缺 createJob 在途时同步禁用其余建任务入口，避免并发建任务（后端 409 兜底） -->
          <el-button :loading="backfilling" :disabled="busy || creating || syncingAll" @click="onBackfill">
            <el-icon class="btn-icon"><Picture /></el-icon>图片补入库
          </el-button>
          <!-- 10-27 一键补缺：官网有、库内无的车型（超过单次上限 100 时提示分批，不静默截断） -->
          <el-button type="warning" plain :loading="syncingAll"
            :disabled="busy || creating || syncingAll || !missingIds.length" @click="onSyncAllMissing">
            <el-icon class="btn-icon"><Refresh /></el-icon>同步全部未入库 ({{ missingIds.length }})
          </el-button>
          <el-button type="primary" :loading="creating" :disabled="busy || creating || syncingAll || !selected.length" @click="onCreate">
            <el-icon class="btn-icon"><Refresh /></el-icon>同步选中
          </el-button>
        </div>
      </div>
    </template>
  </el-drawer>
</template>

<script setup>
import { computed, ref, watch } from 'vue'
import { carApi } from '../../api'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Refresh, Picture, WarningFilled } from '@element-plus/icons-vue'
import CarCatalogGrid from './CarCatalogGrid.vue'

const props = defineProps({
  modelValue: { type: Boolean, default: false },
  syncedIds: { type: [Set, Array], default: () => [] },
  /** 外部任务运行中时禁止再创建任务。 */
  busy: { type: Boolean, default: false },
  /** 只读角色(VIEWER)可查看目录但不可发起同步/补入库。 */
  canWrite: { type: Boolean, default: true }
})

const emit = defineEmits(['update:modelValue', 'created'])

const loading = ref(false)
const error = ref('')
const catalog = ref([])
const selected = ref([])
const creating = ref(false)
const backfilling = ref(false)
const syncingAll = ref(false)
/** 与后端 CarSyncJobService.MAX_BATCH 同口径；超限时前端提示分批并中止。 */
const MAX_BATCH = 100

// 官网目录 − 库内 goodsId（String 归一，避免数字/字符串 id 误判）；保持目录顺序
const missingIds = computed(() => {
  const synced = props.syncedIds instanceof Set
    ? new Set([...props.syncedIds].map(String))
    : new Set((props.syncedIds || []).map(String))
  return (catalog.value || [])
    .filter(c => c && c.id != null && !synced.has(String(c.id)))
    .map(c => String(c.id))
})

const loadCatalog = async () => {
  loading.value = true
  error.value = ''
  try {
    const res = await carApi.catalog()
    if (res.code === 0) catalog.value = res.data || []
    else error.value = res.msg || '车型目录加载失败'
  } catch (e) {
    error.value = e.response?.data?.msg || e.message || '网络异常，请稍后重试'
  } finally {
    loading.value = false
  }
}

watch(() => props.modelValue, (visible) => {
  if (visible) {
    selected.value = []
    loadCatalog()
  }
}, { immediate: true })

const finish = (jobId, type) => {
  if (!jobId) {   // 后端成功码但缺任务号：不关闭抽屉、不上抛，避免父级空轮询
    ElMessage.warning('任务创建响应缺少任务号，请刷新任务列表确认')
    return
  }
  selected.value = []
  emit('created', { jobId, type })
  emit('update:modelValue', false)
}

const onCreate = async () => {
  if (props.busy) { ElMessage.warning('已有任务在运行，请等待完成后再发起'); return }
  if (creating.value) return
  if (!selected.value.length) { ElMessage.warning('请选择要同步的车型'); return }
  creating.value = true
  try {
    const res = await carApi.createJob(selected.value)
    if (res.code === 0) {
      ElMessage.success('同步任务已创建')
      finish(res.data.jobId, res.data.jobType || 'SELECTED')
    } else ElMessage.error(res.msg || '创建任务失败')
  } catch (e) {
    ElMessage.error(e?.response?.data?.msg || '创建任务失败，请稍后重试')
  } finally {
    creating.value = false
  }
}

// 同步全部未入库：复用 SELECTED 任务；缺失数超过单次上限时明确提示分批并中止
const onSyncAllMissing = () => {
  if (props.busy) { ElMessage.warning('已有任务在运行，请等待完成后再发起'); return }
  if (syncingAll.value || creating.value) return
  const ids = missingIds.value
  if (!ids.length) { ElMessage.warning('没有未入库车型'); return }
  if (ids.length > MAX_BATCH) {
    ElMessage.warning(`未入库 ${ids.length} 款，超过单次上限 ${MAX_BATCH} 款，请按网络/关键词筛选后分批同步`)
    return
  }
  ElMessageBox.confirm(
    `将同步官网有、库内无的 ${ids.length} 款车型：创建选中同步任务，完成后这些车型全部入库。确认执行？`,
    '同步全部未入库', { type: 'info', confirmButtonText: '开始同步', cancelButtonText: '取消' }
  ).then(async () => {
    if (syncingAll.value || props.busy) return   // 确认弹层期间双击/任务已起：防重复创建
    syncingAll.value = true
    try {
      const res = await carApi.createJob(ids)
      if (res.code === 0) {
        ElMessage.success(`同步任务已创建（${ids.length} 款未入库车型）`)
        finish(res.data?.jobId, res.data?.jobType || 'SELECTED')
      } else ElMessage.error(res.msg || '创建任务失败')
    } catch (e) {
      ElMessage.error(e?.response?.data?.msg || '创建任务失败，请稍后重试')
    } finally {
      syncingAll.value = false
    }
  }).catch(() => {})
}

// 图片补入库：只动图片域（封面+详情图集），哈希去重；不重跑参数清洗/向量
const onBackfill = () => {
  if (props.busy) { ElMessage.warning('已有任务在运行，请等待完成后再发起'); return }
  if (backfilling.value) return
  ElMessageBox.confirm(
    '只补缺失/失败/过期的车型图片（封面 + 详情图集）：仅处理图片域（下载/哈希去重/图床/打标），不重跑参数清洗与向量化；已有图片凭内容哈希去重，不会重复占图床。确认执行？',
    '图片补入库', { type: 'info', confirmButtonText: '开始补入库', cancelButtonText: '取消' }
  ).then(async () => {
    backfilling.value = true
    try {
      const res = await carApi.createBackfillJob()
      if (res.code === 0) {
        ElMessage.success('图片补入库任务已创建')
        finish(res.data, 'IMAGE_BACKFILL')
      } else ElMessage.error(res.msg || '创建任务失败')
    } catch (e) {
      if (e?.response?.status === 403) ElMessage.error('无权限：仅管理员/编辑可创建补入库任务')
      else ElMessage.error(e?.response?.data?.msg || '创建任务失败，请稍后重试')
    } finally {
      backfilling.value = false
    }
  }).catch(() => {})
}
</script>

<style scoped>
.drawer-body { min-height: 220px; }
.btn-icon { margin-right: 4px; }
.drawer-footer { display: flex; align-items: center; gap: 10px; }
.footer-right { margin-left: auto; display: flex; gap: var(--sp-3); }
.busy-hint { color: var(--warn); font-size: 12px; }
</style>
