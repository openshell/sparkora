-- =============================================================================
-- 11-28-car-dict-scoring 修正：RANGE/POWER 只收数值型长尾键
--
-- V34 + 规则归类后暴露的问题：中文参数名的「有/无」功能项会被关键词误抓进续航/动力维度，
-- 例如「前排USB充电接口」「23kW直流充电」「分布式动力电池管理」进 RANGE，
-- 「车速感应自动上锁」「驱动总成下护板」进 POWER。这些是营销功能项，不是续航/动力差异，
-- 且常以「某功率档有 / 另一档无」互斥形式出现，会把噪音算成维度分。
--
-- 规则：RANGE/POWER 的差异化应来自数值（续航/电池/功率/扭矩/加速/油耗/补能）；
-- 枚举类布尔指标只在 ADAS / COMFORT 两个维度参与评分（由 ParamDictClassifier 保证），
-- 策展键（tier1/2，如「驱动型式」「iTAC」）不受影响。
-- =============================================================================

update sparkora_car_param_dict
   set dimension = 'NONE',
       decision_weight = 0,
       higher_better = null,
       updated_at = now()
 where deleted = 0
   and scoring_tier = 3
   and dimension in ('RANGE', 'POWER')
   and parse_mode is null;
