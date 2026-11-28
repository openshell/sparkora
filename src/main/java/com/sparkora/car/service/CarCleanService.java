package com.sparkora.car.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sparkora.car.dto.CleanStats;
import com.sparkora.car.dto.ParamCleanResult;
import com.sparkora.domain.entity.CarParamCleanEntity;
import com.sparkora.domain.entity.CarParamEntity;
import com.sparkora.domain.entity.CarVersionEntity;
import com.sparkora.mapper.CarParamCleanMapper;
import com.sparkora.mapper.CarParamMapper;
import com.sparkora.mapper.CarVersionMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 参数清洗管线服务。规则引擎优先 + AI 兜底,写入 sparkora_car_param_clean。
 *
 * 流程(每车型):
 *   1. 读取 car_param 原始参数(含全版本值 values_json)
 *   2. 对每个参数行,按版本下标逐个清洗(规则优先,规则覆盖不了走 AI)
 *   3. 写入 car_param_clean(先清后插,幂等)
 *
 * 清洗结果支撑文章生成干净取值/跨版本对比/数值计算。
 */
@Slf4j
@Service
public class CarCleanService {

    private final CarParamMapper paramMapper;
    private final CarVersionMapper versionMapper;
    private final CarParamCleanMapper cleanMapper;
    private final ParamCleaner ruleCleaner;
    private final AiParamCleaner aiCleaner;
    private final ObjectMapper json;

    public CarCleanService(CarParamMapper paramMapper, CarVersionMapper versionMapper,
                           CarParamCleanMapper cleanMapper, ParamCleaner ruleCleaner,
                           AiParamCleaner aiCleaner, ObjectMapper json) {
        this.paramMapper = paramMapper;
        this.versionMapper = versionMapper;
        this.cleanMapper = cleanMapper;
        this.ruleCleaner = ruleCleaner;
        this.aiCleaner = aiCleaner;
        this.json = json;
    }

    /** 清洗某车型的全部参数(先清后插,幂等)。返回清洗方式统计(可观测,供同步任务与统计接口使用)。 */
    @Transactional
    public CleanStats cleanForModel(Long modelId) {
        return cleanForModel(modelId, true);
    }

    /**
     * @param allowAi false = 批量修复模式，规则未命中直接 FALLBACK 原样保留，避免逐条 AI 调用把补清洗拖成小时级。
     */
    @Transactional
    public CleanStats cleanForModel(Long modelId, boolean allowAi) {
        // 10-21-car-clean-repair:先读、后删。参数/版本为空时绝不能清掉已有清洗结果:
        // 旧实现无条件 delete,参数临时为空会把派生数据清空且无报错。
        List<CarVersionEntity> versions = versionMapper.selectList(
                new QueryWrapper<CarVersionEntity>().eq("model_id", modelId).orderByAsc("sort_order"));
        List<CarParamEntity> params = paramMapper.selectList(
                new QueryWrapper<CarParamEntity>().eq("model_id", modelId).orderByAsc("sort_order"));
        if (params.isEmpty() || versions.isEmpty()) {
            log.warn("参数清洗跳过(无参数/版本,保留旧清洗) model={} params={} versions={}",
                    modelId, params.size(), versions.size());
            return new CleanStats();
        }
        // 至少有一个可清洗值才允许删除旧结果;避免 values_json 全空时误清。
        boolean hasAnyValue = params.stream().anyMatch(p -> {
            List<String> v = parseValues(p.getValuesJson());
            return !v.isEmpty() || (p.getParamValue() != null && !p.getParamValue().isBlank());
        });
        if (!hasAnyValue) {
            log.warn("参数清洗跳过(所有参数值均为空,保留旧清洗) model={}", modelId);
            return new CleanStats();
        }
        cleanMapper.delete(new QueryWrapper<CarParamCleanEntity>().eq("model_id", modelId));

        CleanStats stats = new CleanStats();
        List<String> columnNames = modelColumnNames(params);
        for (CarParamEntity p : params) {
            List<String> values = parseValues(p.getValuesJson());
            if (values.isEmpty() && p.getParamValue() != null) {
                values = List.of(p.getParamValue());
            }
            if (!values.isEmpty() && values.size() != versions.size()) {
                // 官网各参数可能只返回部分版本值;显式记录,便于发现缺列。
                log.warn("参数版本值数量不一致 model={} param={} values={} versions={}",
                        modelId, p.getParamName(), values.size(), versions.size());
            }
            if (values.isEmpty()) continue;

            Map<Long, Integer> columnByVersion = columnIndexByVersion(versions, columnNames, values.size());
            if (columnByVersion.isEmpty()) {
                // 没有「车型」列头（或列头全空）：退回旧下标对齐，并告警便于发现数据源缺列。
                log.warn("缺少「车型」列头,按下标对齐(可能串版) model={} param={}", modelId, p.getParamName());
                int limit = Math.min(values.size(), versions.size());
                for (int i = 0; i < limit; i++) {
                    String raw = values.get(i);
                    ParamCleanResult r = cleanOne(p.getParamName(), raw, allowAi);
                    if (r == null) continue;
                    stats.count(r.getCleanMethod());
                    insertClean(p, versions.get(i).getId(), raw, r);
                }
                continue;
            }
            for (CarVersionEntity v : versions) {
                Integer idx = columnByVersion.get(v.getId());
                if (idx == null || idx >= values.size()) continue;
                String raw = values.get(idx);
                ParamCleanResult r = cleanOne(p.getParamName(), raw, allowAi);
                if (r == null) continue;
                stats.count(r.getCleanMethod());
                insertClean(p, v.getId(), raw, r);
            }
        }
        warnOnVersionValueMismatch(modelId, versions);
        stats.logSummary(log, modelId);
        if (!allowAi) log.info("参数清洗批量修复模式(不调用 AI) model={} total={} fallback={}",
                modelId, stats.total(), stats.getFallback());
        return stats;
    }

    /** 清洗单个值:规则优先;allowAi=false 时不做 AI 兜底,直接原样 FALLBACK。 */
    private ParamCleanResult cleanOne(String paramName, String raw, boolean allowAi) {
        ParamCleanResult r = ruleCleaner.clean(paramName, raw);
        if (r != null) return r;
        if (allowAi) {
            // 规则覆盖不了,AI 兜底
            ParamCleanResult ai = aiCleaner.clean(paramName, raw);
            if (ai != null) return ai;
        }
        // AI 也失败,降级为 STRING 原样;method 标 FALLBACK(区别于规则命中 RULE / AI 兜底 AI,
        // 供清洗质量统计与人工复核定位,勿再误标 RULE)
        ParamCleanResult fallback = new ParamCleanResult();
        fallback.setParamKey(paramName);
        fallback.setValueType("STRING");
        fallback.setValue(raw);
        fallback.setCleanMethod("FALLBACK");
        return fallback;
    }

    private void insertClean(CarParamEntity p, Long versionId, String raw, ParamCleanResult r) {
        CarParamCleanEntity e = new CarParamCleanEntity();
        e.setParamId(p.getId());
        e.setModelId(p.getModelId());
        e.setVersionId(versionId);
        e.setParamKey(r.getParamKey());
        e.setParamValue(r.getValue());
        e.setValueType(r.getValueType());
        e.setNumericValue(r.getNumericValue());
        e.setUnit(r.getUnit());
        e.setEnumValue(r.getEnumValue());
        e.setListValues(r.getListValues() == null ? null : toJson(r.getListValues()));
        e.setRawValue(raw);
        e.setCleanMethod(r.getCleanMethod());
        e.setConfidence(r.getConfidence());
        e.setCreatedAt(LocalDateTime.now());
        e.setUpdatedAt(LocalDateTime.now());
        cleanMapper.insert(e);
    }

    /** 「车型」行 = 参数列头，给出 values_json 每列对应的版本名；缺失返回空。 */
    private List<String> modelColumnNames(List<CarParamEntity> params) {
        for (CarParamEntity p : params) {
            if (p.getParamName() == null || !"车型".equals(p.getParamName().trim())) continue;
            List<String> v = parseValues(p.getValuesJson());
            if (!v.isEmpty()) return v;
        }
        return List.of();
    }

    /**
     * 版本 → 值列下标：按「车型」列头名对齐（归一后比较），未匹配版本按剩余列兜底。
     * 旧实现 {@code versions.get(i)} 硬对齐 values_json 下标，而 attrs 与 params 的版本顺序可能不同 → 整列串版。
     */
    Map<Long, Integer> columnIndexByVersion(List<CarVersionEntity> versions, List<String> columnNames, int valueColumns) {
        if (columnNames == null || columnNames.isEmpty() || valueColumns <= 0) return Map.of();
        Map<String, CarVersionEntity> byName = new LinkedHashMap<>();
        for (CarVersionEntity v : versions) {
            byName.putIfAbsent(VersionAlign.normalize(v.getVersionName()), v);
        }
        Map<Long, Integer> out = new LinkedHashMap<>();
        Set<Long> used = new HashSet<>();
        for (int i = 0; i < Math.min(columnNames.size(), valueColumns); i++) {
            CarVersionEntity v = byName.get(VersionAlign.normalize(columnNames.get(i)));
            if (v != null && used.add(v.getId())) out.put(v.getId(), i);
        }
        // 兜底：未匹配版本按 sort_order 顺序占用剩余列（保证不丢数据）
        List<Integer> free = new ArrayList<>();
        for (int i = 0; i < valueColumns; i++) {
            if (!out.containsValue(i)) free.add(i);
        }
        int k = 0;
        for (CarVersionEntity v : versions) {
            if (used.contains(v.getId())) continue;
            if (k >= free.size()) break;
            out.put(v.getId(), free.get(k++));
        }
        return out;
    }

    /** 清洗后校验「版本名续航 vs CLTC」；错位只告警不修正（列头对齐负责修正）。 */
    private void warnOnVersionValueMismatch(Long modelId, List<CarVersionEntity> versions) {
        List<CarParamCleanEntity> rows = cleanMapper.selectList(new QueryWrapper<CarParamCleanEntity>()
                .eq("model_id", modelId).like("param_key", "CLTC").like("param_key", "续驶"));
        Map<Long, String> cltc = new HashMap<>();
        for (CarParamCleanEntity r : rows) {
            if (r.getVersionId() != null) cltc.putIfAbsent(r.getVersionId(), r.getParamValue());
        }
        for (CarVersionEntity v : versions) {
            if (VersionAlign.rangeMismatch(v.getVersionName(), cltc.get(v.getId()))) {
                log.warn("版本-参数疑似错位 model={} version={} CLTC={}", modelId, v.getVersionName(), cltc.get(v.getId()));
            }
        }
    }

    private List<String> parseValues(String valuesJson) {
        if (valuesJson == null) return List.of();
        try {
            return json.readValue(valuesJson,
                    json.getTypeFactory().constructCollectionType(List.class, String.class));
        } catch (Exception e) {
            return List.of();
        }
    }

    private String toJson(Object o) {
        try { return json.writeValueAsString(o); }
        catch (Exception e) { return null; }
    }
}
