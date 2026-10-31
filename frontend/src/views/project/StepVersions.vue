<template>
  <!-- 批 2:去掉 el-card 包裹与页内页头(标题并入上下文条),改为 ProjectLayout 内全幅步骤主体 -->
  <div class="step-body versions-step">
    <!-- 生成中:以 project.status 为唯一事实源(刷新/切页返回也能恢复),轮询直至状态翻转 -->
    <div v-if="generatingVersions" class="generating">
      <el-skeleton :rows="8" animated />
      <p class="gen-tip">
        <el-icon class="spin"><Loading /></el-icon>
        AI 正在按所选风格逐版生成正文（共 {{ estVersions }} 版，约 {{ estMinutes }} 分钟）{{ isImitation ? '，生成后自动自检与原文相似度' : (writeModeLabel ? ' · ' + writeModeLabel : '') }}，请勿关闭页面…
      </p>
    </div>

    <template v-else>
      <!-- 版本列表加载失败:可见化 + 重试,不再静默退化成风格选择区 -->
      <div v-if="versionsError && !appending" class="state-error">
        <el-icon :size="36" color="var(--faint)"><WarningFilled /></el-icon>
        <div class="state-title">版本列表加载失败</div>
        <div class="state-msg">{{ versionsError }}</div>
        <el-button type="primary" plain @click="loadVersions">重试</el-button>
      </div>

      <!-- 风格选择区:首次生成 / 追加生成共用 -->
      <div v-else-if="!versions.length || appending" class="style-pick">
        <!-- 仿写:原文摘要卡(可折叠) -->
        <el-collapse v-if="isImitation" class="imitation-src">
          <el-collapse-item title="参考原文摘要（点开查看全文）">
            <div class="src-text">{{ project?.imitationText }}</div>
          </el-collapse-item>
        </el-collapse>
        <div class="pick-hero">
          <div class="pick-icon"><el-icon :size="26"><MagicStick /></el-icon></div>
          <div class="pick-text">
            <div class="pick-title serif">{{ versions.length ? '追加生成更多风格' : (isImitation ? '选择风格，仿写生成多版正文' : '选择风格，生成多版正文') }}</div>
            <p class="muted">
              {{ versions.length
                ? '再选择风格，将在现有版本基础上追加生成（不会清空已有版本）。'
                : (isImitation
                  ? '从风格库选择 1~N 个风格仿写，每版一种风格；带「推荐」角标的风格是 AI 按原文匹配的。'
                  : '从风格库选择 1~N 个风格，每个选中的风格生成一版正文用于对比。') }}
            </p>
          </div>
        </div>
        <div v-if="stylesError" class="empty-style">
          风格库加载失败：{{ stylesError }} <el-button size="small" text type="primary" @click="loadStyles">重试</el-button>
        </div>
        <div v-else-if="!styleOptions.length" class="empty-style">
          风格库为空，请先到 <router-link to="/styles">风格库</router-link> 提炼入库。
        </div>
        <el-checkbox-group v-else v-model="selectedStyleIds" class="style-grid">
          <el-checkbox v-for="s in styleOptions" :key="s.id" :label="s.id" border class="style-cb">
            <el-tag v-if="recommendedIds.includes(s.id)" size="small" type="warning" effect="plain" round class="rec-tag">推荐</el-tag>
            <span class="style-name">{{ s.name }}</span>
            <span class="style-desc">{{ s.description }}</span>
          </el-checkbox>
        </el-checkbox-group>
        <!-- 10-27-ai-flavor-writing P1a(R11):写作设置只作用于深度链路;仿写正文源自原文,不套语感样本 -->
        <WriterSettings v-if="!isImitation" v-model="writeOptions" :meta="writeMeta" :disabled="submitting" />
        <div class="gen-actions">
          <!-- 上下文条只承载页级动作(去预览/再生成);生成 CTA 文案随勾选数变化,留在此处就近可读 -->
          <span class="gen-count">已选 {{ selectedStyleIds.length }} 个风格 · 每个风格生成一版</span>
          <el-button v-if="appending && versions.length" @click="appending = false">取消</el-button>
          <el-button type="primary" :disabled="!selectedStyleIds.length" :loading="submitting" @click="onGenerate">
            <el-icon class="btn-icon"><MagicStick /></el-icon>生成 {{ selectedStyleIds.length || '' }} 版
          </el-button>
        </div>
      </div>

      <!-- 版本对比区 -->
      <div v-else class="versions-stage">
        <!-- 汇总条:全部版本一览 + 对比模式入口 + 计数 meta(原 el-card 头部 meta 下沉至此) -->
        <div class="summary-bar">
          <div class="s-chips">
            <button v-for="v in versions" :key="v.id" type="button" class="s-chip"
                    :class="{ active: v.id === project?.currentVersionId, picked: compareIds.includes(v.id) }"
                    @click="onChipClick(v)">
              <!-- 09-10-versions-page-fix:label/styleTag/wordCount 空(存量深度版本为 NULL)时兜底,不渲染 undefined/null -->
              <span class="chip-label">{{ v.versionLabel || '—' }}</span>{{ v.styleTag || '深度' }} · {{ v.wordCount || '—' }}字
            </button>
          </div>
          <span class="s-meta">共 {{ versions.length }} 版 · 当前:{{ currentVersionLabel }}</span>
          <el-select v-model="compareIds" multiple collapse-tags collapse-tags-tooltip
                     placeholder="选 2 版对比" size="small" class="compare-select">
            <!-- 09-10-versions-page-fix:label/styleTag 空值兜底 -->
            <el-option v-for="v in versions" :key="v.id" :label="`${v.versionLabel || '—'}·${v.styleTag || '深度'}`" :value="v.id" />
          </el-select>
        </div>
        <p v-if="compareIds.length === 1" class="compare-hint">再勾选 1 版即可并排对比</p>

        <div class="version-grid" :class="{ compare: compareIds.length >= 2 }">
          <div v-for="v in displayedVersions" :key="v.id" class="version-card"
               :class="{ active: v.id === project?.currentVersionId }">
            <div class="version-head">
              <el-tag size="small" effect="dark" round class="v-label">{{ v.versionLabel || '—' }}</el-tag>
              <el-tag size="small" type="info" effect="plain" round>{{ v.styleTag || '深度' }}</el-tag>
              <!-- S6.1:本版生成时的知识库检索状态(FAILED/LOW_CONFIDENCE 时提示参数未经知识库核实) -->
              <el-tag v-if="v.ragStatus === 'FAILED' || v.ragStatus === 'LOW_CONFIDENCE'"
                      size="small" type="warning" effect="plain" round>参数未经知识库核实</el-tag>
              <!-- 10-27 P1a:本版写作档案(生成时快照);旧版本/仿写版本为空 → 显示「旧版」 -->
              <el-tag v-if="!isImitation" size="small" type="info" effect="plain" round class="profile-tag">
                {{ profileLabel(v) }}
              </el-tag>
              <!-- R3:知识库引用明细(本版检索注入的命中块) -->
              <el-tag v-if="citationCount(v)" size="small" type="success" effect="plain" round
                      @click="toggleCites(v.id)">引用 {{ citationCount(v) }}</el-tag>
              <!-- 09-10-versions-page-fix:wordCount 空值兜底 -->
              <span class="version-meta">{{ v.wordCount || '—' }}字 · {{ v.aiModel }}</span>
            </div>
            <!-- 10-27 P1a:确定性可读性检查(节数/加粗/破折号/模板词/元标题/事实风险),只展示与定位 -->
            <ReadabilityChips :content-md="v.contentMd || ''" :fact-risks="v.factRisks" />
            <!-- 仿写:相似度行(阈值色 + 重复片段明细,可折叠;仅警示不阻断) -->
            <div v-if="isImitation && v.similarityScore != null" class="sim-row" :class="simClass(v.similarityScore)">
              <span class="sim-score">与原文相似度 {{ (v.similarityScore * 100).toFixed(1) }}%</span>
              <span class="sim-hint">{{ simHint(v.similarityScore) }}</span>
              <el-button v-if="simRuns(v).length" size="small" text type="primary" class="sim-toggle" @click="toggleSim(v.id)">
                重复片段({{ simRuns(v).length }})
              </el-button>
            </div>
            <div v-if="isImitation && simOpen[v.id] && simRuns(v).length" class="sim-detail">
              <div v-for="(r, i) in simRuns(v)" :key="i" class="sim-run">
                <span class="sim-run-len">{{ r.length }} 字</span>
                <span class="sim-run-text">「{{ r.text }}」</span>
              </div>
              <div v-if="simMaxRun(v) >= 13" class="sim-run max">最长连续片段 {{ simMaxRun(v) }} 字(≥13 字,过度贴近)</div>
            </div>
            <div v-if="citesOpen[v.id]" class="version-cites">
              <CitationList :citations="v.ragCitations" :rag-status="v.ragStatus" />
            </div>
            <div class="version-title-row">
              <div class="version-title serif">{{ v.title }}</div>
              <el-button size="small" text type="primary" class="edit-title-btn" @click="openTitleEdit(v)">
                <el-icon><Edit /></el-icon>改标题
              </el-button>
            </div>
            <div v-if="editingTitleId === v.id" class="title-edit">
              <el-input v-model="titleDraft" maxlength="200" show-word-limit placeholder="输入标题" @keyup.enter="saveTitle(v)" />
              <div class="title-edit-actions">
                <el-button size="small" text @click="editingTitleId = null">取消</el-button>
                <el-button size="small" type="primary" :loading="savingTitle" @click="saveTitle(v)">保存</el-button>
              </div>
            </div>
            <div class="version-content markdown-body" v-html="renderMd(v.contentMd)"></div>
            <div class="version-actions">
              <el-button size="small" :type="v.id === project?.currentVersionId ? 'success' : 'default'" @click="onSetCurrent(v.id)">
                {{ v.id === project?.currentVersionId ? '✓ 当前版本' : '设为当前' }}
              </el-button>
            </div>
          </div>
        </div>
      </div>
    </template>
  </div>
</template>

<script setup>
import { ref, computed, watch, onMounted } from 'vue'
import { useRoute, useRouter, onBeforeRouteLeave } from 'vue-router'
import MarkdownIt from 'markdown-it'
import { projectApi } from '../../api'
import { ElMessage } from 'element-plus'
import { isGeneratingVersions } from '../../constants/project'
import { useProjectDetailStore } from '../../store/project-detail'
import { usePageHeader } from '../../composables/usePageHeader'
import { Loading, WarningFilled, Edit, MagicStick } from '@element-plus/icons-vue'
import CitationList from './deep/CitationList.vue'
import WriterSettings from './deep/WriterSettings.vue'
import ReadabilityChips from './deep/ReadabilityChips.vue'
import { useWriteOptions } from '../../composables/useWriteOptions'
import { reactive } from 'vue'

// 数据全部来自 project-detail store(布局层已负责项目详情与轮询,这里只读 + 触发动作)
const props = defineProps({ project: Object })
const store = useProjectDetailStore()

const md = new MarkdownIt({ html: false, breaks: true, linkify: true })
const renderMd = (src) => { try { return md.render(src || '') } catch { return '' } }

const route = useRoute()
const router = useRouter()
const versions = computed(() => props.project ? store.versions(route.params.id) : [])
const styleOptions = computed(() => props.project ? store.styles(route.params.id) : [])
const versionsError = computed(() => props.project ? store.versionsError(route.params.id) : '')
const stylesError = computed(() => props.project ? store.stylesError(route.params.id) : '')
const selectedStyleIds = ref([])
const lastStyleIds = ref([])      // 上次实际用于生成的风格 id(供追加面板预选)
const appending = ref(false)      // 追加生成面板展开
const compareIds = ref([])        // 对比模式选中的版本(>=2 生效)
const submitting = ref(false)     // 本轮会话内主动点击的 loading
const editingTitleId = ref(null)  // S6:正在编辑标题的版本 id
const titleDraft = ref('')        // S6:标题编辑草稿
const savingTitle = ref(false)    // S6:标题保存中

// R3:知识库引用展开状态(按版本 id;默认收起,点「引用 N」标签展开)
const citesOpen = reactive({})
const citationCount = (v) => {
  if (Array.isArray(v?.ragCitations)) return v.ragCitations.length
  if (typeof v?.ragCitations === 'string' && v.ragCitations) {
    try { const a = JSON.parse(v.ragCitations); return Array.isArray(a) ? a.length : 0 } catch { return 0 }
  }
  return 0
}
const toggleCites = (id) => { citesOpen[id] = !citesOpen[id] }

// ==================== 文章仿写(09-09-article-imitation) ====================
const isImitation = computed(() => props.project?.genSource === 'IMITATION')
const imitationData = computed(() => props.project ? store.imitation(route.params.id) : null)
// 推荐风格 id(推荐角标;brief.styleRecommendations 中的 styleId)
const recommendedIds = computed(() => (imitationData.value?.recommendations || []).map(r => Number(r.styleId)))
// 相似度展开状态(按版本 id;默认收起)
const simOpen = reactive({})
const toggleSim = (id) => { simOpen[id] = !simOpen[id] }
// 阈值色映射:≥0.60 红 / 0.40~0.60 黄 / <0.40 绿(与后端 ImitationService 常量一致)
const simClass = (score) => (score >= 0.6 ? 'sim-high' : score >= 0.4 ? 'sim-warn' : 'sim-ok')
const simHint = (score) => score >= 0.6 ? '与原文过度相似，建议修改' : score >= 0.4 ? '存在较明显的字面重合，建议检查' : '与原文区分度良好'
// similarity_report JSON 解析(重复片段明细)
const parseReport = (v) => {
  if (!v?.similarityReport) return null
  try { return JSON.parse(v.similarityReport) } catch { return null }
}
const simRuns = (v) => parseReport(v)?.repeatedRuns || []
const simMaxRun = (v) => parseReport(v)?.maxRunLength || 0

// ==================== 10-27-ai-flavor-writing P1a:写作设置 / 版本档案 / 可读性 ====================
// 设置按项目存 sessionStorage(composable 内),刷新/追加生成复用;仿写链路不带 writeOptions。
const {
  options: writeOptions,
  meta: writeMeta,
  loadMeta: loadWriteOptions
} = useWriteOptions(route.params.id)
// 生成中 selectedStyleIds 已清空,用「本轮实际提交的选项」保持提示/档案语义稳定
const lastWriteOptions = ref(null)
const activeWriteOptions = computed(() => lastWriteOptions.value || writeOptions.value)
const writeModeLabel = computed(() => {
  if (isImitation.value) return ''
  const o = activeWriteOptions.value || {}
  const density = o.materialMode === 'standard' ? '标准素材' : '精简素材'
  const sample = writeMeta.value?.fewShotAvailable === false || o.fewShot === false
    ? '无语感样本'
    : (o.fewShotSet === 'A' || o.fewShotSet === 'B' ? `语感样本 ${o.fewShotSet}` : '语感样本自动')
  return `${density} · ${sample}`
})

/** 解析版本写作档案 write_profile(JSON 字符串);旧版本/畸形 → null */
const profileOf = (v) => {
  if (!v?.writeProfile) return null
  if (typeof v.writeProfile === 'object') return v.writeProfile
  try {
    const p = JSON.parse(v.writeProfile)
    return p && typeof p === 'object' ? p : null
  } catch { return null }
}
/** 版本卡档案标签(design D9.5):「去味 A · 精简」/「标准素材」/「旧版」;legacy 标「旧投影」 */
const profileLabel = (v) => {
  const p = profileOf(v)
  if (!p) return '旧版'
  if (p.materialMode === 'standard') return '标准素材'
  if (p.materialMode === 'legacy') return '旧投影'
  if (p.fewShot === false) return '无语感样本 · 精简'
  const set = p.fewShotSet === 'A' || p.fewShotSet === 'B' ? p.fewShotSet : '自动'
  return `去味 ${set} · 精简`
}

// 生成中状态:以 project.status 为唯一事实源,刷新/切页返回均能恢复视图
const generatingVersions = computed(() => isGeneratingVersions(props.project?.status))

// 生成进度提示(按风格数粗估:每版约 1 分钟,总时长 = 版数 × 1 分钟;追加模式同样按本次所选风格数估;
// 09-27-gen-async:触发即清空 selectedStyleIds,生成中改用 lastStyleIds 兜底,避免骨架屏显示陈旧版数)
const estVersions = computed(() =>
  selectedStyleIds.value.length || lastStyleIds.value.length || recommendedIds.value.length || 1)
const estMinutes = computed(() => Math.max(1, estVersions.value))

// 头部「当前:」meta(09-10-versions-page-fix:label/styleTag 空值兜底,不再渲染 undefined/null)
const currentVersionLabel = computed(() => {
  const cur = versions.value.find(v => v.id === props.project?.currentVersionId)
  return cur ? `${cur.versionLabel || '—'}·${cur.styleTag || '深度'}` : '未选'
})

// 对比模式(勾选 >=2)只显示选中版本并排全高;平时显示全部版本
const displayedVersions = computed(() => {
  if (compareIds.value.length >= 2) {
    const picked = new Set(compareIds.value)
    return versions.value.filter(v => picked.has(v.id))
  }
  return versions.value
})

const onChipClick = (v) => {
  const i = compareIds.value.indexOf(v.id)
  if (i >= 0) compareIds.value.splice(i, 1)
  else compareIds.value.push(v.id)
}

const loadVersions = () => store.ensureVersions(route.params.id, { force: true })
const loadStyles = () => store.ensureStyles(route.params.id, { force: true })

const doGenerate = async (styleIds) => {
  submitting.value = true
  try {
    // 仿写模式(09-09-article-imitation):复用 POST /generate/versions(多版一次生成,
    // VersionService IMITATION 分支产出仿写正文+相似度自检),不走深度单版接口
    if (isImitation.value) {
      // 09-27-gen-async 异步化:接口毫秒级返回占位标记,后台逐版生成;
      // ensureProject 拉回 GENERATING_VERSIONS → 布局层 watch(status) 启轮询,
      // VERSIONS_READY 翻转时 store.startPolling 统一 ensureVersions(版本列表含相似度数据)。
      const res = await projectApi.generateVersions(route.params.id, styleIds)
      if (res.code === 0) {
        ElMessage.success(`已开始生成 ${styleIds.length} 版，生成完成后自动刷新`)
        lastStyleIds.value = [...styleIds]   // 记录本次风格,供追加面板预选
        selectedStyleIds.value = []
        await store.ensureProject(route.params.id, { force: true })
      } else {
        ElMessage.error(res.msg || '仿写生成失败')
        openAppendWith([...styleIds])   // 失败(含 claim 409/400):预选本次风格便于重试
        await store.ensureProject(route.params.id, { force: true })
      }
      return
    }
    // 2026-09-09 模式收敛(09-09-brief-gen-redesign R2):快速多版本接口已封死,
    // 深度版本批量生成走 /deep/generate(09-27-gen-async 由逐风格串行改为单次传 styleIds[],
    // 后端一次 claim + 后台逐风格生成,避免串行多次撞 409)。
    const entry = store._entryOf(route.params.id)
    const briefId = entry?.brief?.id
    if (!briefId) { ElMessage.error('未找到当前简报,请先完成深度研究'); submitting.value = false; return }
    const res = await projectApi.generateDeep(route.params.id, briefId, styleIds, writeOptions.value)
    if (res.code === 0) {
      ElMessage.success(`已开始生成 ${styleIds.length} 版，生成完成后自动刷新`)
      lastStyleIds.value = [...styleIds]
      lastWriteOptions.value = { ...writeOptions.value }
      selectedStyleIds.value = []
      await store.ensureProject(route.params.id, { force: true })
    } else {
      ElMessage.error(res.msg || '深度写作失败')
      openAppendWith([...styleIds])   // 失败(含 claim 409/400):预选本次风格便于重试
      await store.ensureProject(route.params.id, { force: true })
    }
  } catch (e) {
    ElMessage.error('生成启动失败：' + (e?.response?.data?.msg || e.message || '网络异常'))
    openAppendWith([...styleIds])
    await store.ensureProject(route.params.id, { force: true })
  } finally { submitting.value = false }
}
const onGenerate = () => {
  if (!selectedStyleIds.value.length) { ElMessage.warning('请至少选择一个风格'); return }
  doGenerate(selectedStyleIds.value)
}

// 09-10-versions-page-fix:手动进入预览(规格 12 删除了 gotoPreview 自动跳转,用户经步骤条/此按钮自行去预览;
// 兜底存量 READY-with-versions 项目——历史深度生成未推状态机,版本已有但步骤导航锁在 READY)
const goPreview = () => {
  router.push({ name: 'project-preview', params: { id: route.params.id } })
}

// 追加生成:预选指定风格(缺省为上次实际用于生成的风格),微调后生成;不清空已有版本
const openAppend = () => openAppendWith([...lastStyleIds.value])
const openAppendWith = (ids) => {
  appending.value = true
  selectedStyleIds.value = ids
}
watch(appending, (on) => { if (on) compareIds.value = [] })

// ==== 上下文条(外壳 topbar):面包屑 + 「再生成其他风格 / 进入预览」主 CTA(取代原底部 next-row)====
// 声明放在 goPreview/openAppend 之后(action 直接引用它们,避免 TDZ);
// 风格选择态不挂动作:该态主 CTA 是「生成 N 版」,文案随勾选数变化,留在页内工具条。
const header = usePageHeader()
/** 仅版本对比态挂页级动作:风格选择态/生成中/加载失败态由页内自己给出口。 */
const showStageNav = computed(() => !!versions.value.length && !appending.value && !generatingVersions.value)
const syncHeader = () => {
  if (!header) return
  header.crumbs = [{ label: '项目' }, { label: '版本' }]
  const actions = []
  if (showStageNav.value) {
    // 「再生成其他风格」只在 VERSIONS_READY 可见:发布后属增量编辑,再触发会把状态机拉回 VERSIONS_READY
    if (props.project?.status === 'VERSIONS_READY') {
      actions.push({ key: 'append', label: '再生成其他风格', loading: submitting.value, onClick: () => openAppend() })
    }
    // 「进入预览」——后端已推 VERSIONS_READY(深度生成成功即推进),
    // 此处兜底服务存量 READY-with-versions 项目(历史深度生成未推状态机)与防御
    if (props.project?.status === 'VERSIONS_READY' || props.project?.status === 'READY') {
      actions.push({ key: 'preview', label: '进入预览 →', type: 'primary', onClick: () => goPreview() })
    }
  }
  header.actions = actions
}
syncHeader()
watch([showStageNav, () => props.project?.status, submitting], syncHeader)
onBeforeRouteLeave(() => { if (header) { header.crumbs = []; header.actions = [] } })

const onSetCurrent = async (versionId) => {
  const res = await projectApi.setCurrentVersion(route.params.id, versionId)
  if (res.code === 0) { await store.ensureProject(route.params.id, { force: true }); ElMessage.success('已设为当前版本') }
  else ElMessage.error(res.msg || '设置失败')
}

// S6:编辑版本标题
const openTitleEdit = (v) => { editingTitleId.value = v.id; titleDraft.value = v.title || '' }
const saveTitle = async (v) => {
  const t = titleDraft.value.trim()
  if (!t) { ElMessage.warning('标题不能为空'); return }
  savingTitle.value = true
  try {
    const res = await projectApi.saveTitle(route.params.id, v.id, t)
    if (res.code === 0) {
      v.title = t
      editingTitleId.value = null
      ElMessage.success('标题已更新')
    } else ElMessage.error(res.msg || '保存失败')
  } catch (e) {
    ElMessage.error('保存失败：' + (e.response?.data?.msg || e.message || '网络异常'))
  } finally { savingTitle.value = false }
}

// 挂载即装载版本列表与风格库;仿写分析仅仿写项目装载(主题创作项目不发 GET /imitation);
// project 详情由布局层异步加载,挂载时可能尚未就位——watch 兜底(见下)
onMounted(() => {
  store.ensureVersions(route.params.id); store.ensureStyles(route.params.id)
  // 10-27 P1a:写作选项元信息(失败保留默认值,不阻断生成)
  loadWriteOptions()
  // 仿写:装载分析+推荐(推荐角标数据源);仅仿写项目发请求,不以「store 无数据」为条件
  if (props.project?.genSource === 'IMITATION') store.ensureImitation(route.params.id)
  // ?adoptStyle= 为历史意图参数(简报页「采用」入口已移除),此处仅兼容清理防刷新残留
  if (route.query.adoptStyle) {
    const adoptId = Number(route.query.adoptStyle)
    if (!Number.isNaN(adoptId)) selectedStyleIds.value = [adoptId]
    router.replace({ query: { ...route.query, adoptStyle: undefined } })
  }
})
// 数据兜底(规格 10):project 首次就位时,若仿写项目则补装载分析(挂载时 props 可能尚未就位);
// 状态迁移驱动:仅 GENERATING_VERSIONS → VERSIONS_READY 翻转且版本列表为空时 force 兜底
// (store.startPolling 翻转回调已覆盖主路径;styles 不跟随 project 变化重拉)
let projectSeen = false
watch(() => props.project, (p) => {
  if (!p || projectSeen) return
  projectSeen = true
  if (p.genSource === 'IMITATION') store.ensureImitation(route.params.id)
})
watch(() => props.project?.status, (after, before) => {
  if (before === 'GENERATING_VERSIONS' && after === 'VERSIONS_READY' && !store.versions(route.params.id).length) {
    loadVersions()
  }
})
</script>

<style scoped>
/* 批 2:步骤主体全幅(纵向 flex),页头已并入上下文条 */
.versions-step { gap: var(--sp-6); }

.state-error { padding: var(--sp-8) var(--sp-4); }
.btn-icon { margin-right: var(--sp-1); }
.muted { color: var(--muted); font-size: var(--fs-13); line-height: 1.7; }

/* 风格选择 hero */
.pick-hero { display: flex; align-items: center; gap: var(--sp-5); margin-bottom: var(--sp-4); }
.pick-icon {
  flex-shrink: 0; display: inline-flex; align-items: center; justify-content: center;
  width: 52px; height: 52px; border-radius: var(--radius-lg);
  background: var(--brand-gradient); color: #fff; box-shadow: var(--shadow-hover);
}
.pick-text { min-width: 0; }
.pick-title { font-size: var(--fs-18); font-weight: 700; color: var(--ink); margin-bottom: var(--sp-1); }
.pick-text .muted { margin: 0; }

.generating { padding: var(--sp-1) 0; }
.gen-tip { display: flex; align-items: center; gap: var(--sp-2); margin: var(--sp-4) 0 0; font-size: var(--fs-13); color: var(--muted); line-height: 1.6; }
.spin { animation: spin 1.2s linear infinite; color: var(--brand); }
@keyframes spin { to { transform: rotate(360deg); } }
@media (prefers-reduced-motion: reduce) { .spin { animation: none; } }

/* 风格选择:全幅自适应网格(2560 下多列并排,不再单列长条) */
.style-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(300px, 1fr));
  gap: var(--sp-3);
  margin: var(--sp-4) 0;
  width: 100%;
}
.style-cb {
  display: flex; align-items: flex-start; height: auto; white-space: normal; margin-right: 0;
  padding: var(--sp-4) var(--sp-5); border-radius: var(--radius-sm);
  transition: border-color .2s, box-shadow .2s, background .2s;
}
.style-cb:hover { border-color: var(--brand); }
.style-cb :deep(.el-checkbox__label) { white-space: normal; line-height: 1.5; min-width: 0; }
.style-name { font-weight: 600; margin-right: var(--sp-2); }
.style-desc { color: var(--muted); font-size: var(--fs-12); }
.empty-style { font-size: var(--fs-13); color: var(--muted); margin: var(--sp-2) 0; }
.gen-actions { display: flex; align-items: center; gap: var(--sp-3); }
.gen-count { flex: 1; font-size: var(--fs-12); color: var(--muted); min-width: 0; }

/* 汇总条:版本 chip 一行铺满 + 计数 meta + 对比选择器 */
.summary-bar { display: flex; align-items: center; gap: var(--sp-3); flex-wrap: wrap; margin-bottom: var(--sp-3); }
.s-chips { display: flex; gap: var(--sp-2); flex-wrap: wrap; flex: 1; min-width: 0; }
.s-chip {
  display: inline-flex; align-items: center; gap: var(--sp-1);
  height: var(--control-h-sm); padding: 0 var(--sp-3);
  border: 1px solid var(--line); border-radius: 999px;
  background: var(--card); color: var(--muted); font-size: var(--fs-12); cursor: pointer;
}
.s-chip .chip-label { font-weight: 700; color: var(--ink); }
.s-chip.active { border-color: var(--ok); color: var(--ok); background: transparent; }
.s-chip.active .chip-label { color: var(--ok); }
.s-chip.picked { border-color: var(--brand); color: var(--brand); }
.s-meta { font-size: var(--fs-12); color: var(--muted); white-space: nowrap; }
.compare-select { width: 170px; flex-shrink: 0; }
.compare-hint { margin: 0 0 var(--sp-3); font-size: var(--fs-12); color: var(--faint); }

/* 版本卡网格:全幅自适应列(宽屏并排更多版本) */
.versions-stage { display: flex; flex-direction: column; gap: var(--sp-3); }
.version-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(340px, 1fr)); gap: var(--sp-5); }
.version-card {
  border: 1px solid var(--line); border-radius: var(--radius-sm); padding: var(--sp-5);
  background: var(--card); transition: box-shadow .2s, border-color .2s, transform .2s;
}
.version-card:hover { box-shadow: var(--shadow-hover); transform: translateY(-2px); }
.version-card.active { border-color: var(--ok); box-shadow: 0 0 0 2px color-mix(in srgb, var(--ok) 18%, transparent); }
/* 对比模式:等高铺开,长文完整滚动阅读 */
.version-grid.compare { grid-template-columns: repeat(auto-fit, minmax(320px, 1fr)); align-items: stretch; }
.version-grid.compare .version-card { display: flex; flex-direction: column; }
.version-grid.compare .version-content { flex: 1; max-height: none; }
.version-head { display: flex; align-items: center; gap: var(--sp-2); flex-wrap: wrap; margin-bottom: var(--sp-2); }
.v-label { font-weight: 600; }
.version-meta { font-size: var(--fs-12); color: var(--muted); margin-left: auto; }
.version-title { font-weight: 700; font-size: var(--fs-16); margin-bottom: var(--sp-2); line-height: 1.45; }
.version-title-row { display: flex; align-items: flex-start; gap: var(--sp-2); }
.version-title-row .version-title { flex: 1; margin-bottom: var(--sp-2); }
.edit-title-btn { flex-shrink: 0; margin-top: -2px; }
.title-edit { margin-bottom: var(--sp-2); }
.title-edit-actions { display: flex; justify-content: flex-end; gap: var(--sp-1); margin-top: var(--sp-2); }
.version-content { font-size: var(--fs-14); line-height: 1.8; max-height: 520px; overflow-y: auto; }
.version-content :deep(h1) { font-size: var(--fs-18); margin: var(--sp-4) 0 var(--sp-2); }
.version-content :deep(h2) { font-size: var(--fs-16); margin: var(--sp-3) 0 var(--sp-2); }
.version-content :deep(h3) { font-size: var(--fs-14); margin: var(--sp-3) 0 var(--sp-1); }
.version-content :deep(p) { margin: var(--sp-2) 0; }
.version-content :deep(ul), .version-content :deep(ol) { padding-left: var(--sp-6); margin: var(--sp-2) 0; }
.version-content :deep(code) { background: var(--el-fill-color-light); padding: 1px var(--sp-1); border-radius: var(--radius-xs); font-size: var(--fs-13); }
.version-actions { display: flex; gap: var(--sp-2); margin-top: var(--sp-4); }
.version-cites { margin: var(--sp-3) 0; padding: var(--sp-3) var(--sp-4); background: var(--el-fill-color-light, #f7f7f7); border-radius: var(--radius-sm); }

/* 仿写:原文摘要卡 + 推荐角标 + 相似度行 */
.imitation-src { margin-bottom: var(--sp-4); }
.imitation-src :deep(.el-collapse-item__header) { font-size: var(--fs-13); color: var(--muted); }
.src-text { font-size: var(--fs-13); line-height: 1.8; color: var(--muted); white-space: pre-wrap; max-height: 300px; overflow-y: auto; }
.rec-tag { margin-right: var(--sp-1); }
.sim-row { display: flex; align-items: center; gap: var(--sp-2); flex-wrap: wrap; margin: var(--sp-2) 0 var(--sp-1); padding: var(--sp-2) var(--sp-3); border-radius: var(--radius-sm); font-size: var(--fs-12); }
.sim-row.sim-ok { background: color-mix(in srgb, var(--el-color-success) 10%, transparent); color: var(--el-color-success); }
.sim-row.sim-warn { background: color-mix(in srgb, var(--el-color-warning) 12%, transparent); color: var(--el-color-warning); }
.sim-row.sim-high { background: color-mix(in srgb, var(--el-color-danger) 12%, transparent); color: var(--el-color-danger); }
.sim-score { font-weight: 700; }
.sim-hint { font-size: var(--fs-12); }
.sim-toggle { margin-left: auto; }
.sim-detail { margin: var(--sp-1) 0 var(--sp-2); padding: var(--sp-2) var(--sp-4); background: var(--el-fill-color-light); border-radius: var(--radius-sm); }
.sim-run { display: flex; align-items: baseline; gap: var(--sp-2); padding: var(--sp-1) 0; font-size: var(--fs-12); }
.sim-run-len { flex-shrink: 0; color: var(--faint); font-weight: 700; }
.sim-run-text { color: var(--muted); word-break: break-all; }
.sim-run.max { color: var(--el-color-danger); }
</style>