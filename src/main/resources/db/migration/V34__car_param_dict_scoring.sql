-- =============================================================================
-- 11-28-car-dict-scoring：参数字典三层治理（核心/次要/长尾）+ 评分方向与解析口径数据化
--
-- 背景：V33 只策展了 101 个键，回填时其余 1,678 个键以 dimension=NONE 占位，
-- 数值型参数（发动机功率/扭矩、油箱、快充、整备质量…）全部不进评分，导致
-- 唐DM-i 的 POWER 维度只靠电机与 0-100，且车系内三版本同分无区分度。
--
-- 本次做法：
--  1) 新增列：higher_better（越小越好）、parse_mode（复合值解析口径）、
--     scoring_tier（1 核心 / 2 次要 / 3 长尾 / 0 排除）、excluded_reason；
--  2) 已有 100 个策展键回填 tier=1 + 方向 + 解析口径；
--  3) 补 20+ 条高价值新键（tier1/tier2）并合并同义别名（避免同一事实重复计分）；
--  4) 显式排除非决策键（车型列头/价格/质保/排量），不再反复出现在缺口清单；
--  5) 其余长尾键由 ParamDictClassifier 规则归类为 tier=3（权重预算 10%，不稀释核心项）。
--
-- 权重语义：decision_weight 为 **同 tier 内** 相对权重；实际权重由
-- DictWeights 按「维度 × tier」预算归一（0.70 / 0.20 / 0.10），与键数量无关。
-- =============================================================================

-- 1) 结构 ------------------------------------------------

alter table sparkora_car_param_dict
    add column if not exists higher_better   boolean,
    add column if not exists parse_mode      varchar(20),
    add column if not exists scoring_tier    smallint not null default 3,
    add column if not exists excluded_reason varchar(100);

comment on column sparkora_car_param_dict.higher_better is '数值指标是否越大越好；null=非数值（枚举按 有/可选装/无 计分）';
comment on column sparkora_car_param_dict.parse_mode is 'DIRECT/FIRST_NUMBER/MAX_NUMBER/DIGIT_SUM；复合值解析口径';
comment on column sparkora_car_param_dict.scoring_tier is '1 核心/2 次要/3 长尾/0 排除；维度内按 tier 预算归一权重';
comment on column sparkora_car_param_dict.excluded_reason is 'tier=0 时的排除原因（非决策项）';

-- 2) 已有策展键：tier=1 + 方向 + 解析口径 ---------------------------------

update sparkora_car_param_dict
   set scoring_tier = 1,
       updated_at = now()
 where dimension <> 'NONE'
   and (scoring_tier is null or scoring_tier = 3)
   and deleted = 0;

-- 数值指标默认「越大越好」，随后逐项修正「越小越好」与复合值口径。
update sparkora_car_param_dict
   set higher_better = true
 where dimension <> 'NONE' and value_type = 'NUMBER';

update sparkora_car_param_dict
   set higher_better = false
 where canonical_key in ('0~100km/h加速时间', 'NEDC亏电油耗', '最小转弯半径');

update sparkora_car_param_dict set parse_mode = 'FIRST_NUMBER' where canonical_key = '长×宽×高';
update sparkora_car_param_dict set parse_mode = 'MAX_NUMBER'   where canonical_key = '后备厢容积';
update sparkora_car_param_dict set parse_mode = 'DIGIT_SUM'    where canonical_key = '座椅布局';

-- 3) 别名合并（同一事实的命名变体，不新增维度） ---------------------------

update sparkora_car_param_dict
   set aliases = (coalesce(aliases, '[]')::jsonb
        || '["CLTC综合工况纯电续驶里程","CLTC工况纯电续驶里程"]'::jsonb)::text, updated_at = now()
 where canonical_key = 'CLTC纯电续驶里程';
update sparkora_car_param_dict
   set aliases = (coalesce(aliases, '[]')::jsonb || '["电池容量","动力电池容量"]'::jsonb)::text,
       updated_at = now()
 where canonical_key = '电池电量';
update sparkora_car_param_dict
   set aliases = (coalesce(aliases, '[]')::jsonb || '["NEDC综合工况亏电油耗"]'::jsonb)::text,
       updated_at = now()
 where canonical_key = 'NEDC亏电油耗';
update sparkora_car_param_dict
   set aliases = (coalesce(aliases, '[]')::jsonb
        || '["0-100km/h加速时间","0～100km/h加速时间"]'::jsonb)::text, updated_at = now()
 where canonical_key = '0~100km/h加速时间';
update sparkora_car_param_dict
   set aliases = (coalesce(aliases, '[]')::jsonb || '["高感知激光雷达"]'::jsonb)::text, updated_at = now()
 where canonical_key = '激光雷达';
update sparkora_car_param_dict
   set aliases = (coalesce(aliases, '[]')::jsonb || '["高精毫米波雷达"]'::jsonb)::text, updated_at = now()
 where canonical_key = '毫米波雷达';
update sparkora_car_param_dict
   set aliases = (coalesce(aliases, '[]')::jsonb || '["智能驾驶摄像头"]'::jsonb)::text, updated_at = now()
 where canonical_key = '驾驶辅助摄像头';
update sparkora_car_param_dict
   set aliases = (coalesce(aliases, '[]')::jsonb || '["前备箱容积"]'::jsonb)::text, updated_at = now()
 where canonical_key = '前备厢容积';

-- 4) 新增高价值键（tier1 核心 / tier2 次要） --------------------------------

insert into sparkora_car_param_dict
    (canonical_key, display_name, aliases, unit, value_type, dimension, decision_weight,
     applies_to, higher_better, parse_mode, scoring_tier)
values
-- POWER：混动发动机与系统综合（当前完全缺席，唐DM-i/汉DM-i 的 POWER 只算电机）
('发动机最大功率','发动机最大功率',null,'kW','NUMBER','POWER',0.700,'DM',true,'DIRECT',1),
('发动机最大扭矩','发动机最大扭矩',null,'N·m','NUMBER','POWER',0.500,'DM',true,'DIRECT',1),
('系统综合最大功率','系统综合最大功率',null,'kW','NUMBER','POWER',0.600,'DM',true,'DIRECT',2),
('系统综合最大扭矩','系统综合最大扭矩',null,'N·m','NUMBER','POWER',0.400,'DM',true,'DIRECT',2),
('电机最大功率','电机最大功率','["驱动电机最大功率"]','kW','NUMBER','POWER',0.500,'ALL',true,'DIRECT',2),
('电机最大扭矩','电机最大扭矩','["驱动电机最大扭矩"]','N·m','NUMBER','POWER',0.300,'ALL',true,'DIRECT',3),
('0-50km/h加速时间','0-50km/h 加速','["0～50km/h加速时间"]','s','NUMBER','POWER',0.500,'ALL',false,'DIRECT',2),
('整备质量','整备质量',null,'kg','NUMBER','POWER',0.200,'ALL',false,'DIRECT',3),
-- RANGE：补能与油箱
('交流充电最大功率','交流充电最大功率','["交流充电最大功率（kW）"]','kW','NUMBER','RANGE',0.500,'ALL',true,'DIRECT',2),
('直流充电最大功率','直流充电最大功率','["直流快充最大功率"]','kW','NUMBER','RANGE',0.600,'ALL',true,'DIRECT',2),
('30%-80%快充时间','30%-80% 快充时间','["10%-70%直流快充充电时间","10%-97%直流快充充电时间","快充时间(min)","直流快充时间（min)"]','min','NUMBER','RANGE',0.500,'ALL',false,'DIRECT',2),
('油箱容积','油箱容积',null,'L','NUMBER','RANGE',0.400,'DM',true,'DIRECT',2),
-- ADAS：硬件数量与高频安全项
('超声波雷达','超声波雷达',null,'个','NUMBER','ADAS',0.300,'ALL',true,'DIRECT',2),
('前向碰撞提醒','前向碰撞提醒',null,null,'ENUM','ADAS',0.300,'ALL',null,null,2),
('限速标志识别','限速标志识别',null,null,'ENUM','ADAS',0.200,'ALL',null,null,2),
('全场景环境模拟显示','全场景环境模拟显示',null,null,'ENUM','ADAS',0.150,'ALL',null,null,3),
-- COMFORT：座舱硬件
('扬声器数量','扬声器数量',null,'个','NUMBER','COMFORT',0.300,'ALL',true,'DIRECT',2),
('中控屏尺寸','中控屏尺寸','["高清悬浮Pad尺寸"]','inch','NUMBER','COMFORT',0.200,'ALL',true,'DIRECT',3),
('主驾座椅调节向数','主驾座椅调节向数',null,'向','NUMBER','COMFORT',0.200,'ALL',true,'DIRECT',3),
('副驾座椅调节向数','副驾座椅调节向数',null,'向','NUMBER','COMFORT',0.150,'ALL',true,'DIRECT',3)
on conflict (canonical_key) do update set
    display_name    = excluded.display_name,
    aliases         = excluded.aliases,
    unit            = excluded.unit,
    value_type      = excluded.value_type,
    dimension       = excluded.dimension,
    decision_weight = excluded.decision_weight,
    applies_to      = excluded.applies_to,
    higher_better   = excluded.higher_better,
    parse_mode      = excluded.parse_mode,
    scoring_tier    = excluded.scoring_tier,
    excluded_reason = null,
    updated_at      = now();

-- 5) 显式排除（tier=0）：不是「缺口」，而是不该进评分的键 ------------------

insert into sparkora_car_param_dict
    (canonical_key, display_name, aliases, unit, value_type, dimension, decision_weight,
     applies_to, higher_better, parse_mode, scoring_tier, excluded_reason)
values
('车型','车型',null,null,'STRING','NONE',null,'ALL',null,null,0,'参数列头，非配置项'),
('建议零售价','建议零售价',null,'元','NUMBER','NONE',null,'ALL',null,'DIRECT',0,'价格由 sparkora_car_price 计算，避免重复计分'),
('权益后价格','权益后价格',null,'元','NUMBER','NONE',null,'ALL',null,'DIRECT',0,'价格由 sparkora_car_price 计算，避免重复计分'),
('限时超级优享价','限时超级优享价',null,'元','NUMBER','NONE',null,'ALL',null,'DIRECT',0,'价格由 sparkora_car_price 计算，避免重复计分'),
('整车质保','整车质保',null,null,'LIST','NONE',null,'ALL',null,null,0,'售后政策，非配置项'),
('排量','排量','["发动机排量"]','L','NUMBER','NONE',null,'DM',null,'DIRECT',0,'排量无单调优劣（混动以效率为导向）')
on conflict (canonical_key) do update set
    dimension       = 'NONE',
    scoring_tier    = 0,
    excluded_reason = excluded.excluded_reason,
    higher_better   = excluded.higher_better,
    parse_mode      = excluded.parse_mode,
    updated_at      = now();
