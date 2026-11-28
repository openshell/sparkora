package com.sparkora.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 车型价格事实。对应 sparkora_car_price（11-28-car-facts-p0）。
 *
 * <p>{@code sparkora_car_version.price} 保留为指导价冗余快照；本表承载价格类型
 * （指导价/限时价/补贴后）与生效区间，是「性价比」与「当前有效价」的权威来源。
 */
@Data
@TableName("sparkora_car_price")
public class CarPriceEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long versionId;
    /** GUIDE / LIMITED / SUBSIDIZED */
    private String priceType;
    private BigDecimal amount;
    private LocalDate effectiveFrom;
    private LocalDate effectiveTo;
    private String source;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    @TableLogic
    private Integer deleted;
}
