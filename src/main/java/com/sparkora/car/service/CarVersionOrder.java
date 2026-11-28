package com.sparkora.car.service;

import com.sparkora.domain.entity.CarVersionEntity;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;

/**
 * 车型版本展示顺序：**价格从低到高**（11-28 修复）。
 *
 * <p>{@code sort_order} 的语义是数据源 goodsParams「车型」行的**列顺序**（参数清洗按列名对齐的兜底依据），
 * 与价格无关——官网列顺序可能是「卓越型、领先型、超越型」，详情页版本条若直接按 {@code sort_order}
 * 展示就会显得乱序。展示层统一走本比较器：价格升序 → 无价格排最后 → 同价按 {@code sort_order} → {@code id}
 * （保证稳定、可复现）。
 */
public final class CarVersionOrder {

    public static final Comparator<CarVersionEntity> BY_PRICE_ASC = (a, b) -> {
        BigDecimal pa = a.getPrice();
        BigDecimal pb = b.getPrice();
        if (pa != null && pb != null) {
            int c = pa.compareTo(pb);
            if (c != 0) return c;
        } else if (pa != null) {
            return -1;   // 有价格在前
        } else if (pb != null) {
            return 1;
        }
        int c = Integer.compare(nz(a.getSortOrder()), nz(b.getSortOrder()));
        if (c != 0) return c;
        return Long.compare(nz(a.getId()), nz(b.getId()));
    };

    private CarVersionOrder() {
    }

    /** 原地按价格升序排序并返回同一列表（便于链式使用）。 */
    public static List<CarVersionEntity> sortByPrice(List<CarVersionEntity> versions) {
        if (versions == null || versions.size() < 2) return versions;
        versions.sort(BY_PRICE_ASC);
        return versions;
    }

    private static int nz(Integer v) {
        return v == null ? Integer.MAX_VALUE : v;
    }

    private static long nz(Long v) {
        return v == null ? Long.MAX_VALUE : v;
    }
}
