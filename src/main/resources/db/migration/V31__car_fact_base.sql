-- =============================================================================
-- 11-28-car-facts-p0：车辆事实知识底座 P0（版本语义 / 价格类型 / 参数字典）
--
-- 全部为增量列与新建表：不改既有列、不动既有数据，旧代码不读这些列时行为不变。
-- 事实口径见 docs/design/structured-facts-rag-narrative.md §2/§10。
-- =============================================================================

-- 1) 车型：车辆类型（规则分类 + 人工覆盖）
alter table sparkora_car_model
    add column if not exists vehicle_class varchar(20),
    add column if not exists vehicle_class_override varchar(20);

comment on column sparkora_car_model.vehicle_class is
    '车辆类型规则分类：SUV/MPV/SEDAN/PERFORMANCE/BUSINESS/OFFROAD（NULL=未分类）';
comment on column sparkora_car_model.vehicle_class_override is
    '人工覆盖的车辆类型；非空时优先于 vehicle_class';

-- 2) 版本：配置款/选装包/停售语义
alter table sparkora_car_version
    add column if not exists trim_type varchar(20) not null default 'TRIM',
    add column if not exists status varchar(20) not null default 'ACTIVE';

comment on column sparkora_car_version.trim_type is
    'TRIM=配置款 / OPTION_PACK=选装包 / SPECIAL=特别版；选装包不参与版本对比与推荐';
comment on column sparkora_car_version.status is
    'ACTIVE=在售 / DISCONTINUED=停售（保留可查，不参与推荐）';

-- 3) 价格事实（类型 + 生效区间；version.price 保留为指导价冗余快照）
create table if not exists sparkora_car_price (
    id             bigserial primary key,
    version_id     bigint not null references sparkora_car_version(id),
    price_type     varchar(20) not null,          -- GUIDE/LIMITED/SUBSIDIZED
    amount         numeric(12,2) not null,
    effective_from date,
    effective_to   date,
    source         varchar(200),
    created_at     timestamp not null default now(),
    updated_at     timestamp not null default now(),
    deleted        smallint  not null default 0
);

create unique index if not exists uk_car_price_version_type
    on sparkora_car_price(version_id, price_type);
create index if not exists idx_car_price_version on sparkora_car_price(version_id);

-- 4) 参数字典：规范键 / 别名 / 单位 / 维度 / 决策权重
create table if not exists sparkora_car_param_dict (
    id              bigserial primary key,
    canonical_key   varchar(200) not null,        -- 与 car_param_clean.param_key 对齐
    display_name    varchar(200) not null,
    aliases         text,                         -- JSON 字符串数组（同义键/带单位后缀变体）
    unit            varchar(20),
    value_type      varchar(20),
    dimension       varchar(20) not null default 'NONE',  -- PRICE/RANGE/POWER/SPACE/ADAS/COMFORT/NONE
    decision_weight numeric(4,3),                 -- 0~1，维度内加权
    applies_to      varchar(20),                  -- EV/DM/ALL
    created_at      timestamp not null default now(),
    updated_at      timestamp not null default now(),
    deleted         smallint  not null default 0
);

create unique index if not exists uk_car_param_dict_key on sparkora_car_param_dict(canonical_key);

-- 5) 版本级参数查询索引（事实服务按 model+version 取全量清洗行）
create index if not exists idx_car_clean_model_version
    on sparkora_car_param_clean(model_id, version_id);
