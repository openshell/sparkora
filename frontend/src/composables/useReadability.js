/**
 * 10-27-ai-flavor-writing P1a(R11/D9.5):正文「可读性/去 AI 味」确定性检查。
 *
 * 纯函数:只统计与定位,不修改正文、不发起请求。词表与后端
 * `prompts/shared/prose-rules.st` / `WriterBriefProjector.META_SECTION` 保持同步维护;
 * 前端只做展示提示(删除/改写),不做自动清理。
 */

/** 模板句/信息状态词(与 prose-rules 同步;含「而不是 / A,不是B」对仗变体)。 */
export const TEMPLATE_WORDS = Object.freeze([
  '换句话说',
  '说到底',
  '先说结论',
  '一句话',
  '值得注意的是',
  '这意味着',
  '本质上',
  '核心在于',
  '打个折',
  '而不是',
  '目前能确认',
  '尚未公布',
  '还悬着',
  '没有确定答案',
  '只能给出判断规则',
  '站不住'
])

/** 元叙述小标题词(与 WriterBriefProjector.META_SECTION 的标题口径同步)。 */
export const META_HEADING_WORDS = Object.freeze([
  '边界',
  '还缺',
  '行动清单',
  '三种预算',
  '不确定',
  '资料',
  '证据缺口',
  // 与后端 WriterBriefProjector.META_SECTION 对齐(10-27 P1a Check):元叙述标题判定口径一致
  '未给出',
  '判断规则',
  '证实',
  '推翻'
])

const TEMPLATE_PATTERNS = [
  // 「A,不是B」/「不是 A 而是 B」对仗模板;限制长度避免跨段误命中
  { word: '不是…而是…', re: /不是[^。！？\n]{0,24}而是/g }
]

const MAX_HITS = 30

const contextOf = (text, index, length) => {
  const start = Math.max(0, index - 14)
  const end = Math.min(text.length, index + length + 14)
  return text
    .slice(start, end)
    .replace(/\s+/g, ' ')
    .replace(/[*#>`]/g, '')
    .trim()
}

const collectWordHits = (text) => {
  const hits = []
  for (const word of TEMPLATE_WORDS) {
    let from = 0
    while (hits.length < MAX_HITS) {
      const i = text.indexOf(word, from)
      if (i < 0) break
      hits.push({ word, context: contextOf(text, i, word.length), index: i })
      from = i + word.length
    }
    if (hits.length >= MAX_HITS) break
  }
  for (const { word, re } of TEMPLATE_PATTERNS) {
    re.lastIndex = 0
    let m
    while (hits.length < MAX_HITS && (m = re.exec(text)) !== null) {
      hits.push({ word, context: contextOf(text, m.index, m[0].length), index: m.index })
      if (re.lastIndex === m.index) re.lastIndex++
    }
  }
  return hits
    .sort((a, b) => a.index - b.index)
    .map(({ word, context }) => ({ word, context }))
}

const collectMetaHeadings = (text) => {
  const out = []
  const re = /^##\s+(.+)$/gm
  let m
  while ((m = re.exec(text)) !== null) {
    const heading = String(m[1] || '').replace(/[*_`]/g, '').trim()
    if (!heading) continue
    const word = META_HEADING_WORDS.find((w) => heading.includes(w))
    if (word) out.push({ heading, word })
  }
  return out
}

const parseFactRisks = (raw) => {
  let arr = raw
  if (typeof raw === 'string') {
    try { arr = JSON.parse(raw) } catch { arr = [] }
  }
  if (!Array.isArray(arr)) return []
  return arr
    .map((r) => {
      if (r == null) return null
      if (typeof r === 'string') return { claim: r, riskLevel: '', suggestion: '' }
      if (typeof r !== 'object') return null
      return {
        claim: r.claim || '',
        riskLevel: r.riskLevel || '',
        suggestion: r.suggestion || ''
      }
    })
    .filter(Boolean)
}

/**
 * @param {string} contentMd 版本正文 Markdown
 * @param {string|Array} factRisks 版本 `fact_risks`(JSON 字符串或数组)
 * @returns {{sections:number,bold:number,emdash:number,templateHits:Array,metaHeadings:Array,factRisks:Array,issueCount:number,hasIssues:boolean}}
 */
export function analyzeReadability(contentMd, factRisks) {
  const text = typeof contentMd === 'string' ? contentMd : ''
  const sections = (text.match(/^##\s+/gm) || []).length
  const bold = (text.match(/\*\*[^*\n]+\*\*/g) || []).length
  const emdash = (text.match(/——/g) || []).length
  const templateHits = collectWordHits(text)
  const metaHeadings = collectMetaHeadings(text)
  const risks = parseFactRisks(factRisks)
  const issueCount = templateHits.length + metaHeadings.length + risks.length
  return {
    sections,
    bold,
    emdash,
    templateHits,
    metaHeadings,
    factRisks: risks,
    issueCount,
    hasIssues: issueCount > 0
  }
}
