package com.sparkora.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 参数字典（11-28-car-facts-p0）。对应 sparkora_car_param_dict。
 *
 * <p>职责：跨年款/跨版本的参数规范化——规范键（canonical_key，与清洗表 param_key 对齐）、
 * 别名（同义键/带单位后缀变体）、单位、值类型、评分维度（dimension）与维度内决策权重。
 * 未收录键仍可查询/展示，只是不参与性价比评分（coverage 暴露字典缺口）。
 */
@Data
@TableName("sparkora_car_param_dict")
public class CarParamDictEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String canonicalKey;
    private String displayName;
    /** JSON 字符串数组。 */
    private String aliases;
    private String unit;
    private String valueType;
    /** PRICE / RANGE / POWER / SPACE / ADAS / COMFORT / NONE */
    private String dimension;
    private BigDecimal decisionWeight;
    /** EV / DM / ALL */
    private String appliesTo;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    @TableLogic
    private Integer deleted;
}
