-- =============================================================================
-- 11-28-car-facts-p0：事实层只读视图
--
-- 说明：视图只做「关系库投影」，不参与向量化；参数字典的别名归一在应用层完成
-- （v_car_trim_fact 不 join 字典，避免别名缺失导致视图口径漂移）。
-- =============================================================================

-- 版本总览：有效价（价格表取最低在售价，缺省回退 version.price）+ 车辆类型 + 版本语义
create or replace view v_car_trim_overview as
select v.id                        as version_id,
       v.model_id,
       m.name                      as model_name,
       m.sales_network,
       coalesce(m.vehicle_class_override, m.vehicle_class) as vehicle_class,
       v.version_name,
       v.trim_type,
       v.status,
       v.sort_order,
       coalesce(p.amount, v.price) as effective_price,
       v.price                     as guide_price,
       v.price_remark
from sparkora_car_version v
join sparkora_car_model m on m.id = v.model_id and m.deleted = 0
left join lateral (
    select cp.amount
    from sparkora_car_price cp
    where cp.version_id = v.id
      and cp.deleted = 0
      and (cp.effective_from is null or cp.effective_from <= current_date)
      and (cp.effective_to   is null or cp.effective_to   >= current_date)
    order by cp.amount asc
    limit 1
) p on true
where v.deleted = 0;

-- 版本 × 清洗参数（原子事实行；重复键去重在应用层按「非空非 '-' > confidence > id」处理）
create or replace view v_car_trim_fact as
select c.id            as clean_id,
       c.model_id,
       c.version_id,
       c.param_key,
       c.param_value,
       c.value_type,
       c.numeric_value,
       c.unit,
       c.enum_value,
       c.list_values,
       c.raw_value,
       c.clean_method,
       c.confidence,
       c.param_id
from sparkora_car_param_clean c
where c.deleted = 0
  and c.version_id is not null;

-- 价格阶梯：仅配置款 + 在售；相邻价差供边际性价比判断
create or replace view v_car_price_ladder as
select o.model_id,
       o.version_id,
       o.version_name,
       o.effective_price,
       lag(o.effective_price) over (partition by o.model_id order by o.effective_price) as prev_price,
       o.effective_price - lag(o.effective_price) over (partition by o.model_id order by o.effective_price) as delta_price
from v_car_trim_overview o
where o.trim_type = 'TRIM'
  and o.status = 'ACTIVE'
  and o.effective_price is not null;

-- 覆盖率：每个版本是否有清洗数据、有意义值多少（P0 不含块维度，块维度属 P2）
create or replace view v_car_coverage as
select v.model_id,
       v.id                    as version_id,
       v.version_name,
       v.trim_type,
       v.status,
       count(c.id)             as param_count,
       count(c.id) filter (
           where nullif(btrim(coalesce(c.param_value, c.raw_value, '')), '') is not null
             and btrim(coalesce(c.param_value, c.raw_value, '')) <> '-'
       )                       as valued_count
from sparkora_car_version v
left join sparkora_car_param_clean c
       on c.model_id = v.model_id
      and c.version_id = v.id
      and c.deleted = 0
where v.deleted = 0
group by v.model_id, v.id, v.version_name, v.trim_type, v.status;
