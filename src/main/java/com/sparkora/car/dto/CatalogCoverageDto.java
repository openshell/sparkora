package com.sparkora.car.dto;

import java.util.List;

/**
 * 车型目录覆盖率(10-27-car-catalog-coverage):
 * 官网在售目录与库内 goodsId 的只读差集,供知识中心提示 + 一键补缺。
 *
 * @param catalogCount 官网目录条数
 * @param modelCount   库内车型行数(未逻辑删除)
 * @param missingCount 目录有、库内无的车型数
 * @param missing      未入库明细(保持目录顺序;goodsId 为空的行不参与差集)
 */
public record CatalogCoverageDto(
        int catalogCount,
        int modelCount,
        int missingCount,
        List<MissingItem> missing
) {
    /** 未入库车型明细(字段缺失时为空,不阻断统计)。 */
    public record MissingItem(String goodsId, String name, String salesNetworkName,
                              String price, String img) {
    }
}
