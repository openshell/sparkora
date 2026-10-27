/**
 * 车型定时同步「可读计划 ↔ Quartz cron」纯函数(10-27-car-catalog-coverage R5)。
 *
 * 存储权威仍是 sparkora_setting.car_sync_cron(后端调度器/CronExpression 零改动):
 * - 每天  h:m  → `0 m h * * ?`
 * - 每周  h:m  → `0 m h ? * MON..SUN`(plan.weekday 0=周一)
 * - 每小时     → `0 0 * * * ?`
 * 反解只认这三种常见形态;其它历史自定义表达式回退「每天 03:00」并标记 unparsed,
 * 由页面提示「保存后按所选计划执行」,不再展示原始 cron。
 */

export const WEEKDAY_NAMES = ['MON', 'TUE', 'WED', 'THU', 'FRI', 'SAT', 'SUN']
export const WEEKDAY_LABELS = ['周一', '周二', '周三', '周四', '周五', '周六', '周日']

const DEFAULT_TIME = '03:00'
const HOURLY_CRON = '0 0 * * * ?'

const pad2 = (n) => String(n).padStart(2, '0')

/** 解析 HH:mm;非法/缺省返回 null。 */
const parseTime = (time) => {
  const m = /^(\d{1,2}):(\d{1,2})$/.exec(String(time || '').trim())
  if (!m) return null
  const h = Number(m[1])
  const min = Number(m[2])
  if (h < 0 || h > 23 || min < 0 || min > 59) return null
  return { h, min }
}

/** plan.weekday 归一到 0..6(0=周一)。 */
const normalizeWeekday = (weekday) => {
  const n = Number(weekday)
  return Number.isInteger(n) && n >= 0 && n <= 6 ? n : 0
}

/**
 * 结构化计划 → Quartz cron。
 * @param {{freq?: 'daily'|'weekly'|'hourly', time?: string, weekday?: number}} plan
 */
export function planToCron(plan) {
  const freq = plan?.freq === 'weekly' || plan?.freq === 'hourly' ? plan.freq : 'daily'
  if (freq === 'hourly') return HOURLY_CRON
  const parsed = parseTime(plan?.time) || parseTime(DEFAULT_TIME)
  const { h, min } = parsed
  if (freq === 'weekly') {
    return `0 ${min} ${h} ? * ${WEEKDAY_NAMES[normalizeWeekday(plan?.weekday)]}`
  }
  return `0 ${min} ${h} * * ?`
}

/**
 * Quartz cron → 结构化计划。仅识别每天/每周/每小时三种常见形态;
 * 其它返回 { freq:'daily', time:'03:00', weekday:0, unparsed:true }。
 */
export function cronToPlan(cron) {
  const raw = String(cron || '').trim()
  if (raw === HOURLY_CRON) {
    return { freq: 'hourly', time: DEFAULT_TIME, weekday: 0, unparsed: false }
  }
  let m = /^0 (\d{1,2}) (\d{1,2}) \* \* \?$/.exec(raw)
  if (m) {
    const h = Number(m[2])
    const min = Number(m[1])
    if (h <= 23 && min <= 59) {
      return { freq: 'daily', time: `${pad2(h)}:${pad2(min)}`, weekday: 0, unparsed: false }
    }
  }
  m = /^0 (\d{1,2}) (\d{1,2}) \? \* (MON|TUE|WED|THU|FRI|SAT|SUN)$/.exec(raw)
  if (m) {
    const h = Number(m[2])
    const min = Number(m[1])
    if (h <= 23 && min <= 59) {
      return { freq: 'weekly', time: `${pad2(h)}:${pad2(min)}`, weekday: WEEKDAY_NAMES.indexOf(m[3]), unparsed: false }
    }
  }
  return { freq: 'daily', time: DEFAULT_TIME, weekday: 0, unparsed: true }
}

/** 可读预览:「每天 03:00 执行」/「每周一 03:00 执行」/「每小时整点执行」。 */
export function describePlan(plan) {
  if (plan?.freq === 'hourly') return '每小时整点执行'
  const parsed = parseTime(plan?.time) || parseTime(DEFAULT_TIME)
  const time = `${pad2(parsed.h)}:${pad2(parsed.min)}`
  if (plan?.freq === 'weekly') {
    return `每${WEEKDAY_LABELS[normalizeWeekday(plan?.weekday)]} ${time} 执行`
  }
  return `每天 ${time} 执行`
}
