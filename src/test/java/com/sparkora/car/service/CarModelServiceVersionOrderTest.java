package com.sparkora.car.service;

import com.sparkora.car.dto.GoodsAttrListDto;
import com.sparkora.car.dto.GoodsParamsDto;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 版本入库顺序：以 goodsParams「车型」列头为准（11-28 对齐修复）。 */
class CarModelServiceVersionOrderTest {

    private static GoodsAttrListDto.Version version(String name) {
        GoodsAttrListDto.Version v = new GoodsAttrListDto.Version();
        v.setName(name);
        return v;
    }

    private static GoodsParamsDto.ParamsData paramsWithColumns(List<String> columns) {
        GoodsParamsDto.ParamRow row = new GoodsParamsDto.ParamRow();
        row.setName("车型");
        row.setValue(columns);
        GoodsParamsDto.Config cfg = new GoodsParamsDto.Config();
        cfg.setName("基本参数");
        cfg.setValue(List.of(row));
        GoodsParamsDto.ParamsData data = new GoodsParamsDto.ParamsData();
        data.setConfigs(List.of(cfg));
        return data;
    }

    @Test
    void reordersVersionsByModelColumnHeader() {
        List<GoodsAttrListDto.Version> attrs = List.of(
                version("220KM卓越型"), version("140KM领先型"), version("220KM超越型"));
        List<String> columns = List.of("140KM领先型", "220KM超越型", "220KM卓越型");

        List<GoodsAttrListDto.Version> ordered = CarModelService.orderByModelColumns(attrs, columns);

        assertEquals(List.of("140KM领先型", "220KM超越型", "220KM卓越型"),
                ordered.stream().map(GoodsAttrListDto.Version::getName).toList());
    }

    @Test
    void keepsOriginalOrderWhenNoHeader() {
        List<GoodsAttrListDto.Version> attrs = List.of(version("A"), version("B"));
        assertEquals(attrs, CarModelService.orderByModelColumns(attrs, List.of()));
    }

    @Test
    void unmatchedVersionsStayAtEnd() {
        List<GoodsAttrListDto.Version> attrs = List.of(version("X"), version("B"), version("A"));
        List<GoodsAttrListDto.Version> ordered = CarModelService.orderByModelColumns(attrs, List.of("A", "B"));
        assertEquals(List.of("A", "B", "X"),
                ordered.stream().map(GoodsAttrListDto.Version::getName).toList());
    }

    @Test
    void readsColumnNamesFromParams() {
        assertEquals(List.of("140KM领先型", "220KM超越型"),
                CarModelService.modelColumnNames(paramsWithColumns(List.of("140KM领先型", "220KM超越型"))));
    }
}
