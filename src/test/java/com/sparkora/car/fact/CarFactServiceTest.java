package com.sparkora.car.fact;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sparkora.car.service.CarRagService;
import com.sparkora.domain.entity.CarModelEntity;
import com.sparkora.domain.entity.CarParamCleanEntity;
import com.sparkora.domain.entity.CarParamDictEntity;
import com.sparkora.domain.entity.CarVersionEntity;
import com.sparkora.mapper.CarModelMapper;
import com.sparkora.mapper.CarParamCleanMapper;
import com.sparkora.mapper.CarParamDictMapper;
import com.sparkora.mapper.CarPriceMapper;
import com.sparkora.mapper.CarVersionMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;

/**
 * 事实服务单测（Mockito，不连库）：车名解析 / 差异 / 查值 / 排名 / 重复键去重 / 覆盖审计。
 * 夹具对齐真实库中第三代唐EV（61）三档在售 + 一个选装包（467）。
 */
@ExtendWith(MockitoExtension.class)
class CarFactServiceTest {

    @Mock CarModelMapper modelMapper;
    @Mock CarVersionMapper versionMapper;
    @Mock CarParamCleanMapper cleanMapper;
    @Mock CarPriceMapper priceMapper;
    @Mock CarParamDictMapper dictMapper;

    CarFactService service;
    CarModelEntity model;
    List<CarVersionEntity> versions;
    List<CarParamCleanEntity> cleans;
    List<CarParamDictEntity> dicts;
    long seq = 100;

    @BeforeEach
    void setUp() {
        service = new CarFactService(modelMapper, versionMapper, cleanMapper, priceMapper, dictMapper,
                new ObjectMapper());

        model = new CarModelEntity();
        model.setId(61L);
        model.setName("第三代唐EV");
        model.setSalesNetwork("王朝");
        model.setVehicleClass("SUV");

        versions = List.of(
                version(464L, "730KM后驱尊贵型", "187900", 0, "TRIM"),
                version(465L, "850KM后驱激光尊荣型", "207900", 1, "TRIM"),
                version(466L, "850KM后驱激光旗舰型", "219900", 2, "TRIM"),
                version(467L, "四驱线控选装包", "239900", 3, "OPTION_PACK"));

        cleans = new ArrayList<>();
        trim464();
        trim465();
        trim466();

        dicts = List.of(
                dict("CLTC纯电续驶里程", "RANGE", "1.0", "NUMBER"),
                dict("电池电量", "RANGE", "0.8", "NUMBER"),
                dict("0~100km/h加速时间", "POWER", "1.0", "NUMBER"),
                dict("驱动型式", "POWER", "0.8", "STRING"),
                dict("“天神之眼”辅助驾驶系统", "ADAS", "1.0", "ENUM"),
                dict("激光雷达", "ADAS", "1.0", "NUMBER"),
                dict("城市领航辅助", "ADAS", "0.9", "ENUM"),
                dict("云辇-A 智能空气车身控制系统", "COMFORT", "1.0", "ENUM"),
                dict("轴距", "SPACE", "0.8", "NUMBER"),
                dict("座椅布局", "SPACE", "0.6", "STRING"),
                dict("手机蓝牙无感车钥匙", "COMFORT", "0.2", "ENUM"));

        lenient().when(modelMapper.selectById(61L)).thenReturn(model);
        lenient().when(modelMapper.selectList(any())).thenReturn(List.of(model,
                modelOf(39L, "大唐EV"), modelOf(7L, "唐L EV")));
        lenient().when(versionMapper.selectList(any())).thenReturn(versions);
        lenient().when(cleanMapper.selectList(any())).thenReturn(cleans);
        lenient().when(priceMapper.selectList(any())).thenReturn(List.of());
        lenient().when(dictMapper.selectList(any())).thenReturn(dicts);
    }

    private static CarModelEntity modelOf(long id, String name) {
        CarModelEntity m = new CarModelEntity();
        m.setId(id);
        m.setName(name);
        return m;
    }

    private static CarVersionEntity version(long id, String name, String price, int sort, String type) {
        CarVersionEntity v = new CarVersionEntity();
        v.setId(id);
        v.setModelId(61L);
        v.setVersionName(name);
        v.setPrice(new BigDecimal(price));
        v.setSortOrder(sort);
        v.setTrimType(type);
        v.setStatus("ACTIVE");
        v.setPriceRemark(price + "起");
        return v;
    }

    private CarParamCleanEntity row(long versionId, String key, String value, String num,
                                    String unit, String type) {
        CarParamCleanEntity c = new CarParamCleanEntity();
        c.setId(seq++);
        c.setModelId(61L);
        c.setVersionId(versionId);
        c.setParamKey(key);
        c.setParamValue(value);
        c.setNumericValue(num != null && num.matches("-?\\d+(\\.\\d+)?") ? new BigDecimal(num) : null);
        c.setUnit(unit);
        c.setValueType(type);
        c.setParamId(seq + 1000);
        return c;
    }

    private void base(long v, String range, String battery, String accel, String adas,
                      String lidar, String city, String comfort, String bluetoothB) {
        cleans.add(row(v, "CLTC纯电续驶里程", range, range, "km", "NUMBER"));
        cleans.add(row(v, "电池电量", battery, battery, "kWh", "NUMBER"));
        cleans.add(row(v, "0~100km/h加速时间", accel, accel, "s", "NUMBER"));
        cleans.add(row(v, "驱动型式", "后驱", null, null, "STRING"));
        cleans.add(row(v, "“天神之眼”辅助驾驶系统", adas, null, null, "ENUM"));
        cleans.add(row(v, "激光雷达", lidar, lidar, null, "NUMBER"));
        cleans.add(row(v, "城市领航辅助", city, null, null, "ENUM"));
        cleans.add(row(v, "云辇-A 智能空气车身控制系统", comfort, null, null, "ENUM"));
        cleans.add(row(v, "轴距", "2950", "2950", "mm", "NUMBER"));
        cleans.add(row(v, "座椅布局", "2+3", null, null, "STRING"));
        cleans.add(row(v, "手机蓝牙无感车钥匙", bluetoothB, null, null, "ENUM"));
    }

    private void trim464() {
        base(464L, "730", "88.682", "6.4", "天神之眼C 辅助驾驶系统", "-", "-", "-", "无");
        // 重复键：有 与 无 并存 → 去重必须取「有」
        cleans.add(row(464L, "手机蓝牙无感车钥匙", "有", null, null, "ENUM"));
    }

    private void trim465() {
        base(465L, "850", "105.792", "7.2", "天神之眼B 辅助驾驶系统", "1", "有", "-", "有");
    }

    private void trim466() {
        base(466L, "850", "105.792", "7.2", "天神之眼B 辅助驾驶系统", "1", "有", "有", "无");
    }

    private static CarParamDictEntity dict(String key, String dim, String weight, String type) {
        CarParamDictEntity d = new CarParamDictEntity();
        d.setCanonicalKey(key);
        d.setDisplayName(key);
        d.setDimension(dim);
        d.setDecisionWeight(new BigDecimal(weight));
        d.setValueType(type);
        return d;
    }

    // ------------------------------------------------------------------

    @Test
    void resolvesLongestModelName() {
        assertEquals(61L, service.resolveModelId("比亚迪第三代唐EV不同版本有何区别").orElseThrow());
        assertEquals(39L, service.resolveModelId("大唐EV 的续航").orElseThrow());
        assertEquals(7L, service.resolveModelId("唐L EV 和唐EV怎么选？").orElseThrow());
    }

    @Test
    void compareReturnsOnlyDifferingRowsWithUnits() {
        List<FactModels.DiffLine> diffs = service.compare(61L, 464L, 465L);
        assertFalse(diffs.isEmpty());
        assertTrue(diffs.stream().noneMatch(d -> "车型".equals(d.key())));
        FactModels.DiffLine range = diffs.stream()
                .filter(d -> "CLTC纯电续驶里程".equals(d.key())).findFirst().orElseThrow();
        assertTrue(range.valuesByTrim().contains("730km"));
        assertTrue(range.valuesByTrim().contains("850km"));
    }

    @Test
    void duplicateKeysPreferMeaningfulValue() {
        List<FactModels.DiffLine> diffs = service.compare(61L, 464L, 466L);
        FactModels.DiffLine bt = diffs.stream()
                .filter(d -> "手机蓝牙无感车钥匙".equals(d.key())).findFirst().orElseThrow();
        // 464 同时存在「有」与「无」→ 取「有」；466 只有「无」→ 行必须出现且有差异
        assertTrue(bt.valuesByTrim().contains("有"));
        assertTrue(bt.valuesByTrim().contains("无"));
    }

    @Test
    void compareAnswerProducesFactCardAndCitations() {
        CarFactService.FactAnswer ans = service.answer(new FactModels.FactQuestion(
                FactModels.QuestionType.COMPARE, 61L, List.of(), List.of()));
        assertTrue(ans.ok());
        assertTrue(ans.text().contains("【事实卡】第三代唐EV"));
        assertTrue(ans.text().contains("【版本差异】"));
        assertTrue(ans.text().contains("[fact:car_version:464]"));
        assertTrue(ans.citations().stream()
                .anyMatch(c -> "CAR".equals(c.source()) && "TRIM_DIFF".equals(c.chunkType())));
    }

    @Test
    void rankRecommendsMiddleTrimAndExcludesOptionPack() {
        TrimScorer.Result r = service.rank(61L, null);
        assertEquals(3, r.ranks().size());
        assertTrue(r.ranks().stream().noneMatch(x -> x.versionId().equals(467L)));
        assertEquals(465L, r.recommendedTrimId());
    }

    @Test
    void lookupAnswersSpecificTrimAndKey() {
        CarFactService.FactAnswer ans = service.answer(new FactModels.FactQuestion(
                FactModels.QuestionType.LOOKUP, 61L, List.of(465L), List.of("电池电量")));
        assertTrue(ans.ok());
        assertTrue(ans.text().contains("105.792"));
        assertTrue(ans.text().contains("850KM后驱激光尊荣型"));
    }

    @Test
    void coverageReportsOptionPackAndCounts() {
        Map<String, Object> cov = service.coverage(61L);
        assertEquals(true, cov.get("ok"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) cov.get("versions");
        assertEquals(4, rows.size());
        Map<String, Object> pack = rows.stream()
                .filter(x -> Long.valueOf(467L).equals(x.get("versionId"))).findFirst().orElseThrow();
        assertEquals("OPTION_PACK", pack.get("trimType"));
    }

    @Test
    void citationDocIdsAreTrimIds() {
        CarFactService.FactAnswer ans = service.answer(new FactModels.FactQuestion(
                FactModels.QuestionType.COMPARE, 61L, List.of(), List.of()));
        CarRagService.Citation c = ans.citations().stream()
                .filter(x -> "TRIM_FACT".equals(x.chunkType())).findFirst().orElseThrow();
        assertTrue(c.docId() == 464L || c.docId() == 465L || c.docId() == 466L);
    }

    @Test
    void flagsNameValueMismatch() {
        assertTrue(CarFactService.nameValueMismatch("220KM卓越型", "140"));
        assertFalse(CarFactService.nameValueMismatch("850KM后驱激光尊荣型", "850"));
        assertFalse(CarFactService.nameValueMismatch("730KM后驱尊贵型", "730/770（四驱）"));
    }
}
