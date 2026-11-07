/**
 * 王朝小程序标题长度规则（11-07-byd-title-length-limit）。
 *
 * 与后端 `BydDynastyTitleRules` 同口径：先去首尾空白，再按 Unicode code point 计数
 * （`Array.from` 与 Java `codePointCount` 等价，emoji 计 1）。仅用于 `byd_miniapp`；
 * 公众号保持 200 字上限。
 */
export const BYD_TITLE_MIN = 5
export const BYD_TITLE_MAX = 25

export function countBydTitleChars(value) {
  return Array.from(String(value ?? '').trim()).length
}

/** 合法返回空串，不合法返回中文提示。label 用「项目名」/「标题」。 */
export function bydTitleError(value, label = '标题') {
  const n = countBydTitleChars(value)
  return n < BYD_TITLE_MIN || n > BYD_TITLE_MAX
    ? `${label}需为 ${BYD_TITLE_MIN}-${BYD_TITLE_MAX} 字`
    : ''
}
