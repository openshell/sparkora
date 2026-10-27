<template>
  <div class="pane byd-draft-preview">
    <div class="pane-head">
      <span>小程序草稿预览</span>
      <el-icon v-if="loading" class="spin"><Loading /></el-icon>
      <el-tag v-if="error" type="danger" size="small" effect="plain" class="err-tag" :title="error">
        {{ error }}
      </el-tag>
    </div>

    <div class="preview-body">
      <!-- 首次加载且尚无成功预览：骨架，避免空态闪烁 -->
      <el-skeleton v-if="loading && !hasContent && !error" :rows="6" animated class="preview-skeleton" />

      <div v-else-if="!hasContent" class="empty-wrap">
        <el-icon :size="32" color="var(--faint)"><WarningFilled v-if="error" /><Picture v-else /></el-icon>
        <p>{{ error || '正文为空，输入内容后这里会显示草稿消息' }}</p>
      </div>

      <div v-else class="phone">
        <div class="phone-top">王朝小程序 · 草稿</div>
        <div class="phone-body">
          <div class="draft-title">{{ displayTitle }}</div>
          <div v-if="!items.length" class="body-empty">正文为空</div>

          <template v-for="item in items" :key="item.key">
            <div v-if="item.kind === 'text'" class="msg msg-text">{{ item.text }}</div>

            <div v-else-if="item.kind === 'image'" class="msg msg-image">
              <img v-if="item.info.kind === 'url' || item.info.kind === 'blob'"
                   :src="item.info.src" alt="草稿图片" loading="lazy"
                   @error="onImageError(item.info.key)" />
              <div v-else class="media-placeholder" :class="{ 'is-loading': item.info.kind === 'loading' }">
                <el-icon :size="20"><Loading v-if="item.info.kind === 'loading'" class="spin" /><Picture v-else /></el-icon>
                <span>{{ item.info.reason || '图片暂不可用' }}</span>
              </div>
            </div>

            <div v-else-if="item.kind === 'video'" class="msg msg-video">
              <div class="video-icon"><el-icon :size="20"><VideoCamera /></el-icon></div>
              <div class="video-meta">
                <div class="video-name" :title="item.info.name">{{ item.info.name }}</div>
                <div class="video-sub">
                  <span>{{ item.info.duration }}</span>
                  <span class="video-dot">·</span>
                  <span class="video-state" :class="item.info.tone">{{ item.info.status }}</span>
                </div>
              </div>
            </div>

            <div v-else class="msg media-placeholder">
              <el-icon :size="20"><WarningFilled /></el-icon>
              <span>暂不支持的消息类型</span>
            </div>
          </template>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { Loading, Picture, VideoCamera, WarningFilled } from '@element-plus/icons-vue'
import { bydMediaApi } from '../../api'
import { bydMediaTypeMatches, isBydMediaExpired, mediaStorageState } from '../../utils/bydMediaRefs'

/**
 * 王朝小程序草稿预览（10-27-byd-draft-preview）。
 *
 * 只消费后端 `BydDynastyPlainTextRenderer` 的编译结果，不在前端解析 Markdown；
 * 文本消息纯文本渲染（绝不 v-html），图片按需鉴权读取 blob，视频只读元数据。
 * 非 READY / 过期 / 类型不符的媒体显示中文占位，不阻塞编辑。
 */
const props = defineProps({
  projectId: { type: [String, Number], default: null },
  title: { type: String, default: '' },
  blocks: { type: Array, default: () => [] },
  mediaStatus: { type: Object, default: () => ({}) },
  loading: { type: Boolean, default: false },
  error: { type: String, default: '' }
})

const blobUrls = ref({})     // mediaId -> object URL（仅本组件、仅当前项目）
const failedIds = ref({})    // mediaId -> true（内容接口失败，不无限重试）
const brokenImages = ref({}) // `${index}:${src}` -> true（公网图/object URL 加载失败）
const inflight = new Map()
let session = 0 // 项目切换/卸载时递增，丢弃旧请求的迟到响应

const stateOf = (media) => String(mediaStorageState(media) || '').toUpperCase()
const isReady = (media) => stateOf(media) === 'READY' && !isBydMediaExpired(media)

/** 需要走鉴权内容接口的图片：当前项目、图片类型、READY、未过期、暂存来源。 */
const stagedImageIds = computed(() => {
  const ids = []
  const seen = new Set()
  for (const block of props.blocks || []) {
    if (block?.type !== 'image' || !block.mediaId) continue
    const id = String(block.mediaId)
    if (seen.has(id)) continue
    const media = props.mediaStatus?.[id]
    if (!media) continue
    if (!bydMediaTypeMatches(media, 'image') || !isReady(media)) continue
    if (String(media.sourceType || media.sourceKind || '').toUpperCase() === 'URL') continue
    seen.add(id)
    ids.push(id)
  }
  return ids
})

const releaseBlob = (id) => {
  const url = blobUrls.value[id]
  if (url) URL.revokeObjectURL(url)
  if (!(id in blobUrls.value)) return
  const next = { ...blobUrls.value }
  delete next[id]
  blobUrls.value = next
}

const releaseAll = () => {
  for (const url of Object.values(blobUrls.value)) {
    try { URL.revokeObjectURL(url) } catch (e) { /* 已释放/不支持时忽略 */ }
  }
  blobUrls.value = {}
}

const ensureBlob = (id) => {
  if (!id || blobUrls.value[id] || failedIds.value[id]) return
  const key = `${props.projectId}:${id}`
  if (inflight.has(key)) return
  const token = session
  const task = (async () => {
    try {
      const blob = await bydMediaApi.content(props.projectId, id)
      if (token !== session) return
      // 请求期间媒体可能已被移除/降级：不再保留无引用的 object URL。
      if (!stagedImageIds.value.includes(id)) return
      if (!(blob instanceof Blob)) throw new Error('图片内容无效')
      const url = URL.createObjectURL(blob)
      if (token !== session) {
        URL.revokeObjectURL(url)
        return
      }
      blobUrls.value = { ...blobUrls.value, [id]: url }
      if (failedIds.value[id]) {
        const next = { ...failedIds.value }
        delete next[id]
        failedIds.value = next
      }
    } catch (e) {
      // 已移除/降级的媒体不再记失败，避免重新插入同一媒体时被旧失败状态挡住。
      if (token === session && stagedImageIds.value.includes(id)) {
        failedIds.value = { ...failedIds.value, [id]: true }
      }
    } finally {
      inflight.delete(key)
    }
  })()
  inflight.set(key, task)
}

const syncBlobs = (ids) => {
  const active = new Set(ids)
  for (const id of Object.keys(blobUrls.value)) {
    if (!active.has(id)) releaseBlob(id)
  }
  for (const id of Object.keys(failedIds.value)) {
    if (!active.has(id)) {
      const next = { ...failedIds.value }
      delete next[id]
      failedIds.value = next
    }
  }
  ids.forEach(ensureBlob)
}

watch([() => props.projectId, stagedImageIds], ([pid, ids], previous) => {
  if (!previous || String(pid) !== String(previous[0])) {
    session += 1
    releaseAll()
    failedIds.value = {}
    brokenImages.value = {}
    inflight.clear()
  }
  syncBlobs(ids)
}, { immediate: true })

const displayTitle = computed(() => String(props.title || '').trim() || '无标题')
const hasMeaningfulTitle = computed(() => displayTitle.value !== '无标题')
const hasContent = computed(() => (props.blocks?.length || 0) > 0 || hasMeaningfulTitle.value)

const chineseMessage = (value) => {
  const text = String(value || '').trim()
  return /[\u4e00-\u9fff]/.test(text) ? text : ''
}

const placeholderReason = (media) => {
  if (!media) return '媒体状态检查中…'
  if (isBydMediaExpired(media)) return '媒体已过期，请重新插入'
  const state = stateOf(media)
  if (state === 'PENDING') return '媒体准备中，完成后可预览'
  if (state === 'FAILED') return '媒体处理失败，请重新插入'
  // MISSING 的 errorMessage 是后端中文原因；ERROR/未知状态可能来自传输层英文串，
  // 统一给中文可执行提示，避免把 axios 内部错误透给用户。
  if (state === 'MISSING') return chineseMessage(media.errorMessage) || '媒体缺失或已失效，请重新插入'
  if (state === 'ERROR' || !state) return '媒体状态未知，请刷新后重试'
  return chineseMessage(media.errorMessage) || '媒体缺失或已失效，请重新插入'
}

const imageInfo = (block, index) => {
  if (!block) return { kind: 'placeholder', reason: '图片消息数据缺失' }

  // 历史正文兼容：直接使用 http(s) 公网图。
  if (block.url) {
    const src = String(block.url)
    if (!/^https?:\/\//i.test(src)) return { kind: 'placeholder', reason: '图片地址不受支持' }
    const key = `${index}:${src}`
    if (brokenImages.value[key]) return { kind: 'failed', key, reason: '图片加载失败' }
    return { kind: 'url', src, key }
  }

  const id = String(block.mediaId || '')
  if (!id) return { kind: 'placeholder', reason: '图片媒体标识缺失' }
  const media = props.mediaStatus?.[id]
  if (!media) return { kind: 'loading', reason: '媒体状态检查中…' }
  const state = stateOf(media)
  if (isBydMediaExpired(media)) return { kind: 'placeholder', reason: '媒体已过期，请重新插入' }
  if (state === 'READY' && !bydMediaTypeMatches(media, 'image')) {
    return { kind: 'placeholder', reason: '媒体类型不匹配，请重新插入' }
  }
  if (state !== 'READY') return { kind: 'placeholder', reason: placeholderReason(media) }

  // 图库来源（URL）媒体直接使用公网地址。
  if (media.url) {
    const src = String(media.url)
    if (!/^https?:\/\//i.test(src)) return { kind: 'placeholder', reason: '图片地址不受支持' }
    const key = `${index}:${src}`
    if (brokenImages.value[key]) return { kind: 'failed', key, reason: '图片加载失败' }
    return { kind: 'url', src, key }
  }

  const blob = blobUrls.value[id]
  if (blob) {
    const key = `${index}:${blob}`
    if (brokenImages.value[key]) return { kind: 'failed', key, reason: '图片加载失败' }
    return { kind: 'blob', src: blob, key }
  }
  if (failedIds.value[id]) return { kind: 'failed', reason: '图片加载失败' }
  return { kind: 'loading', reason: '图片加载中…' }
}

const durationLabel = (value) => {
  const duration = Number(value)
  if (!Number.isFinite(duration) || duration <= 0) return '--'
  return `${duration.toFixed(1).replace(/\.0$/, '')} 秒`
}

const videoInfo = (block) => {
  const id = String(block?.mediaId || '')
  if (!id) return { name: '视频', duration: '--', status: '数据缺失', tone: 'bad' }
  const media = props.mediaStatus?.[id]
  if (!media) return { name: '视频', duration: '--', status: '检查中', tone: 'pending' }

  const state = stateOf(media)
  let status = '已准备'
  let tone = 'ok'
  if (isBydMediaExpired(media)) {
    status = '已过期'
    tone = 'bad'
  } else if (state === 'READY' && !bydMediaTypeMatches(media, 'video')) {
    status = '类型不匹配'
    tone = 'bad'
  } else if (state === 'PENDING') {
    status = '准备中'
    tone = 'pending'
  } else if (state !== 'READY') {
    status = state === 'MISSING' ? '缺失' : '不可用'
    tone = 'bad'
  }
  return {
    name: media.fileName || '视频',
    duration: durationLabel(media.durationSeconds),
    status,
    tone
  }
}

/** 一次遍历生成消息视图模型；图片/视频只读 mediaStatus，不请求视频字节。 */
const items = computed(() => (props.blocks || []).map((block, index) => {
  if (block?.type === 'text') {
    return { kind: 'text', key: `text-${index}`, text: block.text || '' }
  }
  if (block?.type === 'image') {
    return { kind: 'image', key: `image-${index}`, info: imageInfo(block, index) }
  }
  if (block?.type === 'video') {
    return { kind: 'video', key: `video-${index}`, info: videoInfo(block) }
  }
  return { kind: 'unknown', key: `unknown-${index}` }
}))

const onImageError = (key) => {
  if (!key) return
  brokenImages.value = { ...brokenImages.value, [key]: true }
}

onBeforeUnmount(() => {
  session += 1
  inflight.clear()
  releaseAll()
})
</script>

<style scoped>
.byd-draft-preview {
  display: flex; flex-direction: column; min-height: 0;
  border: 1px solid var(--line); border-radius: var(--radius-md);
  background: var(--card); overflow: hidden;
}
.pane-head {
  display: flex; align-items: center; gap: var(--sp-3);
  padding: var(--sp-3) var(--sp-4); border-bottom: 1px solid var(--line);
  font-size: var(--fs-12); font-weight: 600; color: var(--muted);
  background: var(--n-50); flex: none;
}
.err-tag { margin-left: auto; max-width: 62%; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }

.preview-body { flex: 1; min-height: 0; display: flex; padding: var(--sp-3); overflow: hidden; }
.preview-skeleton { width: 100%; padding: var(--sp-3); }

.empty-wrap {
  flex: 1; min-height: 0; display: flex; flex-direction: column;
  align-items: center; justify-content: center; gap: var(--sp-2);
  color: var(--muted); font-size: var(--fs-13); text-align: center;
}
.empty-wrap p { margin: 0; line-height: var(--lh-13); max-width: 280px; }

/* 手机拟真框：占满右栏高度，消息区内部滚动 */
.phone {
  flex: 1; min-width: 0; min-height: 0; display: flex; flex-direction: column;
  border: 1px solid var(--line); border-radius: var(--radius-md);
  background: var(--card); overflow: hidden; box-shadow: var(--shadow-1);
}
.phone-top {
  flex: none; padding: var(--sp-2) var(--sp-4);
  border-bottom: 1px solid var(--line); background: var(--n-50);
  font-size: var(--fs-11); color: var(--muted);
}
.phone-body {
  flex: 1; min-height: 0; overflow-y: auto; overflow-x: hidden;
  display: flex; flex-direction: column; gap: var(--sp-3);
  padding: var(--sp-4);
  background: var(--paper);
}
.draft-title {
  font-size: var(--fs-18); font-weight: 700; line-height: var(--lh-18);
  color: var(--ink); word-break: break-word;
}
.body-empty { font-size: var(--fs-12); color: var(--faint); }

.msg { border-radius: var(--radius-sm); font-size: var(--fs-13); line-height: var(--lh-13); }
.msg-text {
  white-space: pre-wrap; word-break: break-word;
  padding: var(--sp-3) var(--sp-4);
  background: var(--n-50); color: var(--ink);
}

.msg-image { overflow: hidden; border: 1px solid var(--line); background: var(--n-50); }
.msg-image img { display: block; width: 100%; max-height: 280px; object-fit: cover; }

.media-placeholder {
  min-height: 88px; display: flex; flex-direction: column;
  align-items: center; justify-content: center; gap: var(--sp-2);
  padding: var(--sp-4); border: 1px dashed var(--line-strong);
  border-radius: var(--radius-sm); color: var(--muted);
  font-size: var(--fs-12); line-height: var(--lh-12); text-align: center;
}
.media-placeholder.is-loading { border-style: solid; }

.msg-video {
  display: flex; align-items: center; gap: var(--sp-3);
  padding: var(--sp-3) var(--sp-4);
  border: 1px solid var(--line); background: var(--n-50);
}
.video-icon {
  flex: none; width: 40px; height: 40px; border-radius: var(--radius-sm);
  display: flex; align-items: center; justify-content: center;
  color: var(--brand); background: var(--brand-weak);
}
.video-meta { min-width: 0; display: flex; flex-direction: column; gap: 2px; }
.video-name { font-weight: 600; color: var(--ink); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.video-sub { display: flex; align-items: center; gap: var(--sp-1); font-size: var(--fs-11); color: var(--muted); }
.video-dot { color: var(--faint); }
.video-state.ok { color: var(--ok); }
.video-state.pending { color: var(--warn); }
.video-state.bad { color: var(--err); }

.spin { animation: spin 1s linear infinite; }
@keyframes spin { to { transform: rotate(360deg); } }
@media (prefers-reduced-motion: reduce) {
  .spin { animation: none; }
}
</style>
