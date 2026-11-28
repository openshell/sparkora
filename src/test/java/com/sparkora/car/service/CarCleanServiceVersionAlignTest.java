package com.sparkora.car.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sparkora.car.dto.ParamCleanResult;
import com.sparkora.domain.entity.CarParamCleanEntity;
import com.sparkora.domain.entity.CarParamEntity;
import com.sparkora.domain.entity.CarVersionEntity;
import com.sparkora.mapper.CarParamCleanMapper;
import com.sparkora.mapper.CarParamMapper;
import com.sparkora.mapper.CarVersionMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 清洗对齐修复（11-28）：attrs 版本顺序与 params「车型」列头顺序不一致时，
 * 必须按版本名对齐，而不是按下标（秦PLUS 59 的串版根因）。
 */
@ExtendWith(MockitoExtension.class)
class CarCleanServiceVersionAlignTest {

    @Mock CarParamMapper paramMapper;
    @Mock CarVersionMapper versionMapper;
    @Mock CarParamCleanMapper cleanMapper;
    @Mock ParamCleaner ruleCleaner;
    @Mock AiParamCleaner aiCleaner;

    CarCleanService service;
    List<CarVersionEntity> versions;

    @BeforeEach
    void setUp() {
        service = new CarCleanService(paramMapper, versionMapper, cleanMapper,
                ruleCleaner, aiCleaner, new ObjectMapper());
        versions = List.of(
                version(456L, "220KM卓越型", 0),
                version(457L, "140KM领先型", 1),
                version(458L, "220KM超越型", 2));
        lenient().when(versionMapper.selectList(any())).thenReturn(versions);
        lenient().when(paramMapper.selectList(any())).thenReturn(List.of(
                param("车型", "[\"140KM领先型\",\"220KM超越型\",\"220KM卓越型\"]"),
                param("CLTC纯电续驶里程", "[\"140\",\"220\",\"220\"]")));
        lenient().when(cleanMapper.selectList(any())).thenReturn(List.of());
        lenient().when(ruleCleaner.clean(anyString(), anyString())).thenAnswer(inv -> {
            ParamCleanResult r = new ParamCleanResult();
            r.setParamKey(inv.getArgument(0));
            r.setValue(inv.getArgument(1));
            r.setValueType("STRING");
            r.setCleanMethod("RULE");
            return r;
        });
    }

    private static CarVersionEntity version(long id, String name, int sort) {
        CarVersionEntity v = new CarVersionEntity();
        v.setId(id);
        v.setModelId(59L);
        v.setVersionName(name);
        v.setSortOrder(sort);
        v.setStatus("ACTIVE");
        v.setTrimType("TRIM");
        return v;
    }

    private static CarParamEntity param(String name, String valuesJson) {
        CarParamEntity p = new CarParamEntity();
        p.setId((long) name.hashCode());
        p.setModelId(59L);
        p.setParamName(name);
        p.setValuesJson(valuesJson);
        return p;
    }

    @Test
    void alignsValuesByNameNotByIndex() {
        service.cleanForModel(59L, false);

        ArgumentCaptor<CarParamCleanEntity> captor = ArgumentCaptor.forClass(CarParamCleanEntity.class);
        verify(cleanMapper, org.mockito.Mockito.atLeastOnce()).insert(captor.capture());
        Map<String, String> cltc = captor.getAllValues().stream()
                .filter(c -> "CLTC纯电续驶里程".equals(c.getParamKey()))
                .collect(Collectors.toMap(c -> String.valueOf(c.getVersionId()), CarParamCleanEntity::getParamValue));

        assertEquals("220", cltc.get("456"));   // 卓越型 ← 列头第 3 列
        assertEquals("140", cltc.get("457"));   // 领先型 ← 列头第 1 列
        assertEquals("220", cltc.get("458"));   // 超越型 ← 列头第 2 列
    }

    @Test
    void fallsBackToIndexWhenNoColumnHeader() {
        when(paramMapper.selectList(any())).thenReturn(List.of(
                param("CLTC纯电续驶里程", "[\"140\",\"220\",\"220\"]")));

        service.cleanForModel(59L, false);

        ArgumentCaptor<CarParamCleanEntity> captor = ArgumentCaptor.forClass(CarParamCleanEntity.class);
        verify(cleanMapper, org.mockito.Mockito.atLeastOnce()).insert(captor.capture());
        List<String> values = new ArrayList<>(captor.getAllValues().stream()
                .map(CarParamCleanEntity::getParamValue).collect(Collectors.toList()));
        // 回退下标：456→140, 457→220, 458→220
        assertEquals(3, values.size());
    }
}
