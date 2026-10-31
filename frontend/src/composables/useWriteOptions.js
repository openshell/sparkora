import { computed, ref, shallowRef, unref, watch } from 'vue'
import { projectApi } from '../api'

/**
 * 10-27-ai-flavor-writing P1a(R11/design D9.2):深度写作选项的前端状态。
 *
 * 约定:
 * - 默认 `{materialMode:'compact', fewShot:true, fewShotSet:'auto'}`,与后端 WriteOptions.DEFAULT 同口径。
 * - 按项目存 sessionStorage(key 含 projectId):同一项目刷新/追加生成复用,不写项目/风格库。
 * - 加载 `/deep/write-options` 只补充 caps/可用套/全局开关;失败保留默认值,不阻断生成。
 * - `fewShotAvailable=false`(全局 DEEP_FEWSHOT_ENABLED=false)时强制 fewShot=false,UI 同源禁用。
 * - 模块级缓存:同一项目在蓝图评审页与版本页共享同一份 options/meta,避免两处设置不一致。
 */

export const WRITE_OPTIONS_DEFAULT = Object.freeze({
  materialMode: 'compact',
  fewShot: true,
  fewShotSet: 'auto'
})

const MATERIAL_MODES = ['compact', 'standard', 'legacy']
const FEW_SHOT_SETS = ['auto', 'A', 'B']

const defaultMeta = () => ({
  defaults: { ...WRITE_OPTIONS_DEFAULT },
  materialModes: ['compact', 'standard'],
  caps: { compact: 6, standard: 10 },
  // 未知时按「可用」处理:后端未返回不阻断 UI,加载成功后以真实值为准。
  fewShotAvailable: true,
  fewShotSets: ['auto', 'A', 'B']
})

const normalizeId = (id) => (id == null || id === '' ? 'default' : String(id))
const storageKey = (projectId) => `sparkora:write-options:${normalizeId(projectId)}`

/** 规范化任意来源的选项;非法值回退默认值(不抛,不阻断页面)。 */
const sanitize = (raw, fewShotAvailable = true) => {
  const out = { ...WRITE_OPTIONS_DEFAULT }
  if (raw && typeof raw === 'object') {
    const mode = String(raw.materialMode || '').trim().toLowerCase()
    if (MATERIAL_MODES.includes(mode)) out.materialMode = mode
    if (typeof raw.fewShot === 'boolean') out.fewShot = raw.fewShot
    else if (raw.fewShot === 'true' || raw.fewShot === 'false') out.fewShot = raw.fewShot === 'true'
    const set = String(raw.fewShotSet || '').trim()
    if (FEW_SHOT_SETS.includes(set)) out.fewShotSet = set
    else {
      const hit = FEW_SHOT_SETS.find((s) => s.toLowerCase() === set.toLowerCase())
      if (hit) out.fewShotSet = hit
    }
  }
  if (fewShotAvailable === false) out.fewShot = false
  return out
}

const readStored = (projectId) => {
  try {
    const raw = sessionStorage.getItem(storageKey(projectId))
    return raw ? JSON.parse(raw) : null
  } catch {
    return null
  }
}

const writeStored = (projectId, options) => {
  try {
    sessionStorage.setItem(storageKey(projectId), JSON.stringify(options))
  } catch {
    /* 隐私模式/配额满:忽略,内存态仍生效 */
  }
}

/** 按项目复用的模块级状态(同一项目多组件共享)。 */
const states = new Map()

const stateOf = (projectId) => {
  const key = normalizeId(projectId)
  let s = states.get(key)
  if (!s) {
    s = {
      options: ref(sanitize(readStored(projectId))),
      meta: ref(defaultMeta()),
      loaded: false
    }
    states.set(key, s)
  }
  return s
}

/**
 * @param {string|number|import('vue').Ref|(() => string|number)} projectId 项目 id(支持 ref/getter,允许初始为空)
 */
export function useWriteOptions(projectId) {
  const resolveId = () => {
    const v = typeof projectId === 'function' ? projectId() : unref(projectId)
    return v == null || v === '' ? null : v
  }

  // 当前生效的项目状态;id 变化时整体切换,computed 读写都落到当前项目。
  const activeState = shallowRef(stateOf(resolveId()))
  const loading = ref(false)
  const loaded = ref(activeState.value.loaded)

  const options = computed({
    get: () => activeState.value.options.value,
    set: (v) => {
      const next = sanitize(v, fewShotAvailable.value)
      activeState.value.options.value = next
      // 用户修改即落 sessionStorage(写失败不抛);放在 setter 而非组件作用域 watch,
      // 避免首个使用方卸载后持久化随之失效。
      writeStored(resolveId(), next)
    }
  })
  const meta = computed({
    get: () => activeState.value.meta.value,
    set: (v) => { activeState.value.meta.value = v }
  })

  const caps = computed(() => {
    const c = meta.value?.caps || {}
    return {
      compact: Number(c.compact) > 0 ? Number(c.compact) : 6,
      standard: Number(c.standard) > 0 ? Number(c.standard) : 10
    }
  })
  const perSectionCap = computed(() =>
    options.value.materialMode === 'standard' ? caps.value.standard : caps.value.compact)
  const fewShotAvailable = computed(() => meta.value?.fewShotAvailable !== false)
  const materialModes = computed(() => {
    const modes = Array.isArray(meta.value?.materialModes) ? meta.value.materialModes : []
    return modes.length ? modes : ['compact', 'standard']
  })
  const fewShotSets = computed(() => {
    const sets = Array.isArray(meta.value?.fewShotSets) ? meta.value.fewShotSets : []
    return sets.length ? sets : ['auto', 'A', 'B']
  })

  const applyMeta = (data) => {
    const next = defaultMeta()
    if (data && typeof data === 'object') {
      if (data.defaults && typeof data.defaults === 'object') {
        next.defaults = { ...next.defaults, ...data.defaults }
      }
      if (Array.isArray(data.materialModes) && data.materialModes.length) {
        const modes = data.materialModes.filter((m) => MATERIAL_MODES.includes(m))
        if (modes.length) next.materialModes = modes
      }
      if (data.caps && typeof data.caps === 'object') {
        next.caps = {
          compact: Number(data.caps.compact) > 0 ? Number(data.caps.compact) : next.caps.compact,
          standard: Number(data.caps.standard) > 0 ? Number(data.caps.standard) : next.caps.standard
        }
      }
      if (typeof data.fewShotAvailable === 'boolean') next.fewShotAvailable = data.fewShotAvailable
      if (Array.isArray(data.fewShotSets) && data.fewShotSets.length) {
        const sets = data.fewShotSets.filter((s) => FEW_SHOT_SETS.includes(s))
        if (sets.length) next.fewShotSets = sets
      }
    }
    meta.value = next
    // 全局样本关闭 → 强制关闭并回写(避免 UI 显示开启但后端不注入)
    if (next.fewShotAvailable === false && options.value.fewShot) {
      options.value = { ...options.value, fewShot: false }
    }
  }

  /** 拉取写作选项元信息;失败保留默认值(不阻断生成,页面可再次进入重试)。 */
  const loadMeta = async (opts = {}) => {
    const id = resolveId()
    if (id == null) return null
    if (activeState.value !== stateOf(id)) {
      activeState.value = stateOf(id)
      loaded.value = activeState.value.loaded
    }
    if (loading.value) return null
    if (activeState.value.loaded && !opts.force) return meta.value
    loading.value = true
    try {
      const res = await projectApi.getWriteOptions(id)
      if (res?.code === 0) {
        applyMeta(res.data)
        activeState.value.loaded = true
        loaded.value = true
      }
    } catch {
      /* 失败保留默认值,不阻断生成 */
    } finally {
      loading.value = false
    }
    return meta.value
  }

  /** 手动整体替换选项(仍会 sanitize,防止非法值打到后端)。 */
  const setOptions = (next) => {
    options.value = { ...options.value, ...(next || {}) }
  }

  // 支持 projectId 由空变有值(StepBrief 异步就位)时切状态并加载。
  if (typeof projectId === 'function' || (projectId && typeof projectId === 'object' && 'value' in projectId)) {
    watch(resolveId, (id) => {
      if (id == null) return
      activeState.value = stateOf(id)
      loaded.value = activeState.value.loaded
      loadMeta()
    })
  }

  return {
    options,
    meta,
    caps,
    perSectionCap,
    fewShotAvailable,
    materialModes,
    fewShotSets,
    loaded,
    loading,
    loadMeta,
    setOptions,
    defaults: WRITE_OPTIONS_DEFAULT
  }
}
