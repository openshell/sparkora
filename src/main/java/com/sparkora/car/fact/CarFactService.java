package com.sparkora.car.fact;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sparkora.car.service.CarRagService;
import com.sparkora.car.service.CarVersionOrder;
import com.sparkora.domain.entity.CarModelEntity;
import com.sparkora.domain.entity.CarParamCleanEntity;
import com.sparkora.domain.entity.CarParamDictEntity;
import com.sparkora.domain.entity.CarPriceEntity;
import com.sparkora.domain.entity.CarVersionEntity;
import com.sparkora.mapper.CarModelMapper;
import com.sparkora.mapper.CarParamCleanMapper;
import com.sparkora.mapper.CarParamDictMapper;
import com.sparkora.mapper.CarPriceMapper;
import com.sparkora.mapper.CarVersionMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 车型事实服务（11-28-car-facts-p0）：确定性、只读、可引用、可单测。
 *
 * <p>配置/价格事实只从关系库取（car_model/car_version/car_param_clean/car_price/param_dict），
 * **不调用 embedding、不读向量库**。问答的事实路径与（后续）生成链路共用本服务。
 *
 * <p>关键口径：
 * <ul>
 *   <li>版本只比较 ACTIVE 的配置款（OPTION_PACK 展示但不参与排名）；</li>
 *   <li>同一版本的重复 param_key 按「有 &gt; 可选装 &gt; 无 &gt; '-'」→ confidence → id 去重；</li>
 *   <li>参数字典别名归一到 canonical_key；未收录键仍可查，只是不参与评分。</li>
 * </ul>
 */
@Slf4j
@Service
public class CarFactService {

    private static final int MAX_DIFFS = 40;
    private static final int MAX_KEY_SPECS = 8;
    private static final int MAX_CITES = 24;
    private static final int CITE_TEXT_MAX = 120;
    private static final String HEADER_KEY = "车型";
    private static final Pattern FIRST_NUM = Pattern.compile("(-?\\d+(?:\\.\\d+)?)");
    private static final Pattern ALL_NUM = Pattern.compile("(\\d+(?:\\.\\d+)?)");

    /** 越小越好的数值键。 */
    private static final Set<String> LOWER_BETTER = Set.of(
            "0~100km/h加速时间", "NEDC亏电油耗", "最小转弯半径");

    /** 需要从字符串解析数值的键（其余用 numericValue）。 */
    private static final Set<String> PARSE_NUMERIC = Set.of(
            "长×宽×高", "后备厢容积", "座椅布局", "前备厢容积",
            "激光雷达", "毫米波雷达", "驾驶辅助摄像头");

    /**
     * 数值型事实的键白名单：清洗表在复合值（如 {@code 7.2/4.3（四驱）}）上不写 numeric_value，
     * 必须显式解析**基础值**（第一个数字），否则会被枚举规则误判为「有」而拿满分。
     */
    private static final Set<String> NUMERIC_KEYS = Set.of(
            "CLTC纯电续驶里程", "电池电量", "0~100km/h加速时间",
            "前电机最大功率", "后电机最大功率", "前电机最大扭矩", "后电机最大扭矩",
            "最大车速", "轴距", "前备厢容积", "NEDC亏电油耗", "激光雷达", "毫米波雷达", "驾驶辅助摄像头");

    /** 常见口语 → 字典键（路由/查值用）。 */
    private static final Map<String, List<String>> SYNONYMS = Map.ofEntries(
            Map.entry("续航", List.of("CLTC纯电续驶里程", "电池电量")),
            Map.entry("电池", List.of("电池电量", "电池类型")),
            Map.entry("加速", List.of("0~100km/h加速时间")),
            Map.entry("零百", List.of("0~100km/h加速时间")),
            Map.entry("后备箱", List.of("后备厢容积")),
            Map.entry("后备厢", List.of("后备厢容积")),
            Map.entry("尺寸", List.of("长×宽×高")),
            Map.entry("空间", List.of("长×宽×高", "轴距")),
            Map.entry("轴距", List.of("轴距")),
            Map.entry("功率", List.of("后电机最大功率", "前电机最大功率")),
            Map.entry("扭矩", List.of("后电机最大扭矩", "前电机最大扭矩")),
            Map.entry("油耗", List.of("NEDC亏电油耗")),
            Map.entry("智驾", List.of("“天神之眼”辅助驾驶系统", "城市领航辅助", "高快领航辅助", "激光雷达")),
            Map.entry("激光雷达", List.of("激光雷达")),
            Map.entry("座舱", List.of("智能座舱高阶版-DiLink 300", "智能座舱高阶版-DiLink 100", "30英寸巨幕屏")),
            Map.entry("音响", List.of("帝瓦雷智能音响系统", "DiSound品牌音响")),
            Map.entry("悬架", List.of("云辇-A 智能空气车身控制系统", "云辇-C 智能阻尼车身控制系统")),
            Map.entry("冰箱", List.of("一体式智能冷暖冰箱")),
            Map.entry("座椅", List.of("主驾座椅功能", "副驾座椅功能", "主驾零重力座椅")));

    private final CarModelMapper modelMapper;
    private final CarVersionMapper versionMapper;
    private final CarParamCleanMapper cleanMapper;
    private final CarPriceMapper priceMapper;
    private final CarParamDictMapper dictMapper;
    private final ObjectMapper json;

    public CarFactService(CarModelMapper modelMapper, CarVersionMapper versionMapper,
                          CarParamCleanMapper cleanMapper, CarPriceMapper priceMapper,
                          CarParamDictMapper dictMapper, ObjectMapper json) {
        this.modelMapper = modelMapper;
        this.versionMapper = versionMapper;
        this.cleanMapper = cleanMapper;
        this.priceMapper = priceMapper;
        this.dictMapper = dictMapper;
        this.json = json;
    }

    /** 事实答案（问答只消费这个形状，下游无需感知实现）。 */
    public record FactAnswer(boolean ok, String text, List<CarRagService.Citation> citations) {
        public static FactAnswer no() {
            return new FactAnswer(false, "", List.of());
        }
    }

    /** 供生成链路注入的事实卡（车型名 + 渲染文本）；无数据时 text 为空。 */
    public record FactCardText(String modelName, String text) {
        public boolean ok() {
            return text != null && !text.isBlank();
        }
    }

    /**
     * 车型事实卡文本（11-30 P1 生成链路注入）：RANK 视角的事实卡（版本一览 + 关键差异 + 性价比 + 推荐）。
     * 确定性、无 IO 副作用；无版本/无清洗数据时返回空文本。
     */
    public FactCardText factCard(Long modelId) {
        if (modelId == null) return new FactCardText("", "");
        CarModelEntity m = modelMapper.selectById(modelId);
        if (m == null) return new FactCardText("", "");
        String name = m.getName() == null ? "" : m.getName();
        FactAnswer a = answer(new FactModels.FactQuestion(
                FactModels.QuestionType.RANK, modelId, List.of(), List.of()));
        if (!a.ok() || a.text() == null || a.text().isBlank()) return new FactCardText(name, "");
        return new FactCardText(name, a.text());
    }

    // =====================================================================
    // 1) 解析与匹配
    // =====================================================================

    /** 车名 → modelId：精确/包含匹配，取最长命中；同长多命中视为歧义（返回 empty，不猜）。 */
    public Optional<Long> resolveModelId(String text) {
        if (text == null || text.isBlank()) return Optional.empty();
        List<CarModelEntity> models = modelMapper.selectList(new QueryWrapper<>());
        String bestName = null;
        Long bestId = null;
        int bestLen = -1;
        boolean tie = false;
        for (CarModelEntity m : models) {
            String name = m.getName();
            if (name == null || name.isBlank() || !text.contains(name)) continue;
            if (name.length() > bestLen) {
                bestLen = name.length();
                bestName = name;
                bestId = m.getId();
                tie = false;
            } else if (name.length() == bestLen && !name.equals(bestName)) {
                tie = true;
            }
        }
        return (bestId != null && !tie) ? Optional.of(bestId) : Optional.empty();
    }

    /** 问题里点名的版本（全名优先，其次续航数字/配置款关键词）。 */
    public List<Long> matchTrimIds(Long modelId, String text) {
        if (modelId == null || text == null || text.isBlank()) return List.of();
        List<CarVersionEntity> versions = versions(modelId);
        Set<Long> out = new LinkedHashSet<>();
        for (CarVersionEntity v : versions) {
            if (v.getVersionName() != null && text.contains(v.getVersionName())) out.add(v.getId());
        }
        if (out.isEmpty()) {
            for (CarVersionEntity v : versions) {
                String name = v.getVersionName() == null ? "" : v.getVersionName();
                for (String w : List.of("旗舰", "尊荣", "尊贵", "卓越", "超越", "领先", "激光", "四驱", "两驱")) {
                    if (text.contains(w) && name.contains(w)) {
                        out.add(v.getId());
                        break;
                    }
                }
            }
        }
        if (out.isEmpty()) {
            for (CarVersionEntity v : versions) {
                String name = v.getVersionName() == null ? "" : v.getVersionName();
                Matcher m = Pattern.compile("(\\d{3,4})").matcher(name);
                while (m.find()) {
                    if (text.contains(m.group(1))) {
                        out.add(v.getId());
                        break;
                    }
                }
            }
        }
        return new ArrayList<>(out);
    }

    /** 问题命中的参数键（字典名/别名 + 口语同义词）。 */
    public List<String> matchKeys(String text) {
        if (text == null || text.isBlank()) return List.of();
        Dict dict = loadDict();
        Set<String> out = new LinkedHashSet<>();
        for (CarParamDictEntity d : dict.byKey.values()) {
            if (d.getCanonicalKey() != null && text.contains(d.getCanonicalKey())) out.add(d.getCanonicalKey());
            if (d.getDisplayName() != null && text.contains(d.getDisplayName())) out.add(d.getCanonicalKey());
        }
        for (Map.Entry<String, String> e : dict.aliasToKey.entrySet()) {
            if (text.contains(e.getKey())) out.add(e.getValue());
        }
        for (Map.Entry<String, List<String>> e : SYNONYMS.entrySet()) {
            if (text.contains(e.getKey())) out.addAll(e.getValue());
        }
        return new ArrayList<>(out);
    }

    // =====================================================================
    // 2) 查询
    // =====================================================================

    /** 版本列表（含选装包标记；按 sort_order）。 */
    public List<FactModels.TrimBrief> listTrims(Long modelId) {
        ModelData d = load(modelId);
        if (d == null) return List.of();
        Dict dict = loadDict();
        List<FactModels.TrimBrief> out = new ArrayList<>();
        for (CarVersionEntity v : d.versions) {
            out.add(brief(d, v, dict, d.prices.get(v.getId())));
        }
        return out;
    }

    /** 版本差异：a、b 都给 → 两两对比；缺省 → 全部在售配置款。 */
    public List<FactModels.DiffLine> compare(Long modelId, Long a, Long b) {
        ModelData d = load(modelId);
        if (d == null) return List.of();
        Dict dict = loadDict();
        List<Long> wanted = listOfNullable(a, b);
        List<CarVersionEntity> trims = selectTrims(d, wanted.size() >= 2 ? wanted : List.of());
        return diffs(d, trims, dict, null, true);
    }

    /** 车系内评分（profile 为空 → 按车辆类型选档）。 */
    public TrimScorer.Result rank(Long modelId, String profileCode) {
        ModelData d = load(modelId);
        if (d == null) return new TrimScorer.Result(List.of(), null, "");
        Dict dict = loadDict();
        List<CarVersionEntity> trims = activeTrims(d);
        List<TrimScorer.TrimInput> inputs = new ArrayList<>();
        for (CarVersionEntity v : trims) {
            inputs.add(trimInput(d, v, dict));
        }
        VehicleProfile profile = (profileCode != null && !profileCode.isBlank())
                ? VehicleProfile.of(profileCode) : profileOf(d.model);
        return TrimScorer.score(inputs, profile);
    }

    /** 覆盖审计：每个版本的参数/有效值/字典缺口/价格。 */
    public Map<String, Object> coverage(Long modelId) {
        ModelData d = load(modelId);
        if (d == null) return Map.of("ok", false);
        Dict dict = loadDict();
        List<Map<String, Object>> rows = new ArrayList<>();
        Set<String> dictMissing = new TreeSet<>();
        int missingCleans = 0;
        for (CarVersionEntity v : d.versions) {
            Map<String, CarParamCleanEntity> raw = d.cleans.getOrDefault(v.getId(), Map.of());
            Map<String, CarParamCleanEntity> canon = canonicalRows(raw, dict);
            long valued = canon.values().stream().filter(c -> valueRank(valueOf(c)) > 0).count();
            List<String> miss = new ArrayList<>();
            for (String k : canon.keySet()) {
                if (!dict.byKey.containsKey(k)) {
                    dictMissing.add(k);
                    miss.add(k);
                }
            }
            if (raw.isEmpty() && "TRIM".equals(v.getTrimType())) missingCleans++;
            CarParamCleanEntity cltc = canon.get("CLTC纯电续驶里程");
            boolean mismatch = nameValueMismatch(v.getVersionName(), cltc == null ? null : valueOf(cltc));
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("versionId", v.getId());
            row.put("versionName", v.getVersionName());
            row.put("trimType", v.getTrimType());
            row.put("status", v.getStatus());
            row.put("paramCount", raw.size());
            row.put("canonicalCount", canon.size());
            row.put("valuedCount", valued);
            row.put("price", d.prices.get(v.getId()) != null ? d.prices.get(v.getId()) : v.getPrice());
            row.put("nameValueMismatch", mismatch);
            row.put("dictMissing", miss);
            rows.add(row);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("modelId", modelId);
        out.put("modelName", d.model.getName());
        out.put("vehicleClass", vehicleClass(d.model));
        out.put("versions", rows);
        out.put("missingCleans", missingCleans);
        out.put("dictMissingKeys", new ArrayList<>(dictMissing));
        return out;
    }

    // =====================================================================
    // 3) 事实卡 / 问答答案
    // =====================================================================

    /** 结构化问题 → 事实卡答案。无数据时 ok=false（调用方回退 RAG）。 */
    public FactAnswer answer(FactModels.FactQuestion q) {
        if (q == null || q.modelId() == null) return FactAnswer.no();
        ModelData d = load(q.modelId());
        if (d == null) return FactAnswer.no();
        Dict dict = loadDict();
        List<CarVersionEntity> trims = selectTrims(d, q.trimIds());
        if (trims.isEmpty()) return FactAnswer.no();

        List<FactModels.TrimBrief> briefs = new ArrayList<>();
        for (CarVersionEntity v : trims) {
            briefs.add(brief(d, v, dict, d.prices.get(v.getId())));
        }
        List<FactModels.DiffLine> diffs;
        List<FactModels.TrimRank> ranks = List.of();
        String recommendation = null;
        VehicleProfile profile = profileOf(d.model);
        switch (q.type()) {
            case LOOKUP -> {
                List<String> keys = q.keys() == null ? List.of() : q.keys();
                diffs = keys.isEmpty() ? List.of() : diffs(d, trims, dict, keys, false);
            }
            case COMPARE -> {
                diffs = diffs(d, trims, dict, null, true);
                if (diffs.size() > 40) diffs = diffs.subList(0, 40);   // 1M 上下文下放宽；排序已按决策权重
            }
            case RANK -> {
                TrimScorer.Result r = rank(q.modelId(), null);
                ranks = r.ranks();
                recommendation = r.recommendation();
                diffs = diffs(d, trims, dict, null, true);
                if (diffs.size() > 10) diffs = diffs.subList(0, 10);
                // 数据错位时不硬给推荐结论（宁可不答，也不基于错位数据下结论）
                for (CarVersionEntity v : trims) {
                    if (mismatch(d, v, dict)) {
                        recommendation = "数据存在疑似错位（版本名与 CLTC 续航不一致），暂不给出推荐结论，请先核实版本参数";
                        break;
                    }
                }
            }
            default -> {
                return FactAnswer.no();
            }
        }
        List<String> caveats = new ArrayList<>();
        for (CarVersionEntity v : trims) {
            Map<String, CarParamCleanEntity> raw = d.cleans.getOrDefault(v.getId(), Map.of());
            if (raw.isEmpty()) {
                caveats.add(v.getVersionName() + " 暂无清洗参数，未参与对比/评分");
            }
            CarParamCleanEntity cltc = canonicalRows(raw, dict).get("CLTC纯电续驶里程");
            if (nameValueMismatch(v.getVersionName(), cltc == null ? null : valueOf(cltc))) {
                caveats.add(v.getVersionName() + " 的 CLTC 续航与版本名不一致，疑似数据错位，请核实后再引用");
            }
        }
        FactModels.FactCard card = new FactModels.FactCard(
                d.model.getId(), d.model.getName(), d.model.getSalesNetwork(),
                vehicleClass(d.model).label(), profile.label(), LocalDate.now().toString(),
                briefs, diffs, ranks, recommendation, caveats);
        String text = FactCardRenderer.render(card);
        if (text.isBlank()) return FactAnswer.no();
        return new FactAnswer(true, text, citations(card));
    }

    // =====================================================================
    // 4) 回填（ADMIN 一次性/幂等）
    // =====================================================================

    /** 回填 vehicle_class / trim_type / GUIDE 价格 / 字典占位行。 */
    public Map<String, Object> backfill() {
        List<CarModelEntity> models = modelMapper.selectList(new QueryWrapper<>());
        Dict dict = loadDict();
        int modelUpdated = 0;
        int versionUpdated = 0;
        int priceUpserted = 0;
        Map<String, String> unmapped = new TreeMap<>();
        for (CarModelEntity m : models) {
            ModelData d = load(m.getId());
            if (d == null) continue;
            // 分类：用第一个有参数的配置款
            Map<String, String> values = new LinkedHashMap<>();
            for (CarVersionEntity v : d.versions) {
                Map<String, CarParamCleanEntity> raw = d.cleans.getOrDefault(v.getId(), Map.of());
                if (raw.isEmpty()) continue;
                for (Map.Entry<String, CarParamCleanEntity> e : canonicalRows(raw, dict).entrySet()) {
                    values.putIfAbsent(e.getKey(), valueOf(e.getValue()));
                }
                if (!values.isEmpty()) break;
            }
            VehicleClassClassifier.Result cls = VehicleClassClassifier.classify(m.getName(), values);
            String clsName = cls.vehicleClass() == null ? null : cls.vehicleClass().name();
            if (m.getVehicleClassOverride() == null && !java.util.Objects.equals(m.getVehicleClass(), clsName)) {
                modelMapper.update(null, new UpdateWrapper<CarModelEntity>()
                        .eq("id", m.getId()).set("vehicle_class", clsName));
                modelUpdated++;
            }
            for (CarVersionEntity v : d.versions) {
                String name = v.getVersionName() == null ? "" : v.getVersionName();
                String trimType = (name.contains("选装包") || name.contains("套件")) ? "OPTION_PACK" : "TRIM";
                if (!trimType.equals(v.getTrimType())) {
                    versionMapper.update(null, new UpdateWrapper<CarVersionEntity>()
                            .eq("id", v.getId()).set("trim_type", trimType));
                    versionUpdated++;
                }
                if (v.getPrice() != null && upsertGuidePrice(v)) priceUpserted++;
            }
            for (Map<String, CarParamCleanEntity> raw : d.cleans.values()) {
                for (CarParamCleanEntity c : raw.values()) {
                    String key = c.getParamKey();
                    if (key == null) continue;
                    if (!dict.byKey.containsKey(key) && !dict.aliasToKey.containsKey(key)) {
                        unmapped.putIfAbsent(key, c.getValueType());
                    }
                }
            }
        }
        int dictInserted = insertDictPlaceholders(unmapped);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("models", models.size());
        out.put("modelUpdated", modelUpdated);
        out.put("versionUpdated", versionUpdated);
        out.put("priceUpserted", priceUpserted);
        out.put("dictInserted", dictInserted);
        out.put("unmappedKeys", new ArrayList<>(unmapped.keySet()));
        return out;
    }

    private boolean upsertGuidePrice(CarVersionEntity v) {
        CarPriceEntity existing = priceMapper.selectOne(new QueryWrapper<CarPriceEntity>()
                .eq("version_id", v.getId()).eq("price_type", "GUIDE").last("limit 1"));
        if (existing == null) {
            CarPriceEntity p = new CarPriceEntity();
            p.setVersionId(v.getId());
            p.setPriceType("GUIDE");
            p.setAmount(v.getPrice());
            p.setSource("sync:V31-backfill");
            p.setCreatedAt(java.time.LocalDateTime.now());
            p.setUpdatedAt(java.time.LocalDateTime.now());
            priceMapper.insert(p);
            return true;
        }
        if (existing.getAmount() == null || existing.getAmount().compareTo(v.getPrice()) != 0) {
            priceMapper.update(null, new UpdateWrapper<CarPriceEntity>()
                    .eq("id", existing.getId())
                    .set("amount", v.getPrice())
                    .set("updated_at", java.time.LocalDateTime.now()));
            return true;
        }
        return false;
    }

    private int insertDictPlaceholders(Map<String, String> keyToValueType) {
        int n = 0;
        for (Map.Entry<String, String> en : keyToValueType.entrySet()) {
            try {
                dictMapper.insert(newDictRow(en.getKey(), en.getValue()));
                n++;
            } catch (Exception ex) {
                log.debug("字典占位插入跳过 key={}: {}", en.getKey(), ex.getMessage());
            }
        }
        return n;
    }

    /** 按规则分类新建字典行（11-28-car-dict-scoring）：长尾键也有维度/方向/解析口径，或显式排除。 */
    private static CarParamDictEntity newDictRow(String key, String valueType) {
        ParamDictClassifier.Decision c = ParamDictClassifier.classify(key, valueType);
        CarParamDictEntity e = new CarParamDictEntity();
        e.setCanonicalKey(key);
        e.setDisplayName(key);
        e.setValueType(valueType);
        e.setDimension(c.dimension());
        e.setDecisionWeight(c.excluded() ? null : BigDecimal.valueOf(c.weight()));
        e.setAppliesTo(ParamDictClassifier.appliesTo(key));
        e.setHigherBetter(c.higherBetter());
        e.setParseMode(c.parseMode());
        e.setScoringTier(c.tier());
        e.setExcludedReason(c.excludedReason());
        e.setCreatedAt(java.time.LocalDateTime.now());
        e.setUpdatedAt(java.time.LocalDateTime.now());
        return e;
    }

    /**
     * 字典重分类（11-28-car-dict-scoring，ADMIN，幂等）。
     *
     * <p>把清洗表里出现过的键按 {@link ParamDictClassifier} 规则补维度/方向/解析口径：
     * 策展键（tier 1/2）与已显式排除（tier 0）的键不动，只处理未映射与长尾键。
     * 返回本次归类统计，供运维判断字典质量。
     */
    public Map<String, Object> reclassify() {
        List<Map<String, Object>> stats = cleanMapper.keyStats();
        Dict dict = loadDict();
        int inserted = 0, updated = 0, curated = 0, excluded = 0, keptNone = 0, mapped = 0;
        for (Map<String, Object> row : stats) {
            String key = row.get("paramKey") == null ? null : String.valueOf(row.get("paramKey"));
            if (key == null || key.isBlank()) continue;
            String valueType = row.get("valueType") == null ? null : String.valueOf(row.get("valueType"));
            CarParamDictEntity existing = dict.byKey.get(key);
            if (existing == null) {
                dictMapper.insert(newDictRow(key, valueType));
                inserted++;
                ParamDictClassifier.Decision d = ParamDictClassifier.classify(key, valueType);
                if (d.excluded()) excluded++;
                else if ("NONE".equals(d.dimension())) keptNone++;
                else mapped++;
                continue;
            }
            int tier = DictWeights.tierOf(existing);
            if (tier == 0) {
                excluded++;
                continue;   // 已显式排除
            }
            boolean alreadyMapped = existing.getDimension() != null && !"NONE".equals(existing.getDimension());
            if (alreadyMapped) {
                curated++;
                continue;   // 已归类（人工策展或上次归类结果），不覆盖
            }
            ParamDictClassifier.Decision d = ParamDictClassifier.classify(key, valueType);
            UpdateWrapper<CarParamDictEntity> u = new UpdateWrapper<CarParamDictEntity>()
                    .eq("id", existing.getId())
                    .set("dimension", d.dimension())
                    .set("scoring_tier", d.tier())
                    .set("decision_weight", d.excluded() ? BigDecimal.ZERO : BigDecimal.valueOf(d.weight()))
                    .set("updated_at", LocalDateTime.now());
            if (d.higherBetter() != null) u.set("higher_better", d.higherBetter());
            if (d.parseMode() != null) u.set("parse_mode", d.parseMode());
            if (d.excludedReason() != null) u.set("excluded_reason", d.excludedReason());
            if (existing.getValueType() == null && valueType != null) u.set("value_type", valueType);
            dictMapper.update(null, u);
            updated++;
            if (d.excluded()) excluded++;
            else if ("NONE".equals(d.dimension())) keptNone++;
            else mapped++;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("keys", stats.size());
        out.put("inserted", inserted);
        out.put("updated", updated);
        out.put("curatedUntouched", curated);
        out.put("mapped", mapped);
        out.put("excluded", excluded);
        out.put("keptNone", keptNone);
        return out;
    }

    /**
     * 字典质量体检（只读）：维度/tier 分布、缺口 TopN（按出现广度）、显式排除清单。
     * 让「三层治理」可度量，而不是靠感觉判断覆盖够不够。
     */
    public Map<String, Object> dictStats() {
        List<CarParamDictEntity> rows = dictMapper.selectList(new QueryWrapper<>());
        Map<String, Integer> byDimension = new TreeMap<>();
        Map<String, Integer> byTier = new TreeMap<>();
        List<Map<String, Object>> excludedList = new ArrayList<>();
        List<Map<String, Object>> noneTop = new ArrayList<>();
        Set<String> scoredKeys = new java.util.HashSet<>();
        Set<String> excludedKeys = new java.util.HashSet<>();
        for (CarParamDictEntity d : rows) {
            String dim = d.getDimension() == null ? "NONE" : d.getDimension();
            byDimension.merge(dim, 1, Integer::sum);
            byTier.merge(String.valueOf(DictWeights.tierOf(d)), 1, Integer::sum);
            if (DictWeights.tierOf(d) == 0) {
                excludedKeys.add(d.getCanonicalKey());
                excludedList.add(Map.of("key", d.getCanonicalKey(),
                        "reason", d.getExcludedReason() == null ? "" : d.getExcludedReason()));
            } else if (!"NONE".equals(dim)) {
                scoredKeys.add(d.getCanonicalKey());
            }
        }
        for (Map<String, Object> row : cleanMapper.keyStats()) {
            String key = row.get("paramKey") == null ? null : String.valueOf(row.get("paramKey"));
            if (key == null || scoredKeys.contains(key) || excludedKeys.contains(key)) continue;
            noneTop.add(Map.of("key", key,
                    "valueType", row.get("valueType") == null ? "" : String.valueOf(row.get("valueType")),
                    "versions", row.get("versions") == null ? 0 : row.get("versions"),
                    "models", row.get("models") == null ? 0 : row.get("models")));
        }
        noneTop.sort((a, b) -> Long.compare(num(b.get("models")), num(a.get("models"))));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("keys", rows.size());
        out.put("scoredKeys", scoredKeys.size());
        out.put("byDimension", byDimension);
        out.put("byTier", byTier);
        out.put("excluded", excludedList);
        out.put("noneTop", noneTop.size() > 30 ? noneTop.subList(0, 30) : noneTop);
        out.put("noneKeys", noneTop.size());
        return out;
    }

    private static long num(Object o) {
        return o instanceof Number n ? n.longValue() : 0L;
    }

    // =====================================================================
    // 5) 内部：加载与计算
    // =====================================================================

    private record ModelData(CarModelEntity model, List<CarVersionEntity> versions,
                             Map<Long, Map<String, CarParamCleanEntity>> cleans,
                             Map<Long, BigDecimal> prices) {
    }

    private record Dict(Map<String, CarParamDictEntity> byKey, Map<String, String> aliasToKey,
                        Map<String, Double> tierFactors) {
    }

    private ModelData load(Long modelId) {
        if (modelId == null) return null;
        CarModelEntity m = modelMapper.selectById(modelId);
        if (m == null) return null;
        List<CarVersionEntity> versions = versions(modelId);
        Map<Long, Map<String, CarParamCleanEntity>> cleans = new LinkedHashMap<>();
        for (CarVersionEntity v : versions) cleans.put(v.getId(), new LinkedHashMap<>());
        if (!versions.isEmpty()) {
            List<CarParamCleanEntity> rows = cleanMapper.selectList(new QueryWrapper<CarParamCleanEntity>()
                    .eq("model_id", modelId).isNotNull("version_id").orderByAsc("id"));
            for (CarParamCleanEntity r : rows) {
                Map<String, CarParamCleanEntity> map = cleans.get(r.getVersionId());
                if (map == null) continue;
                if (r.getParamKey() == null) continue;
                map.merge(r.getParamKey(), r, CarFactService::better);
            }
        }
        Map<Long, BigDecimal> prices = loadPrices(versions);
        return new ModelData(m, versions, cleans, prices);
    }

    private List<CarVersionEntity> versions(Long modelId) {
        // 事实/对比/推荐列表统一按价格升序（相邻档=相邻价格档，边际收益口径更直观）
        return CarVersionOrder.sortByPrice(new ArrayList<>(versionMapper.selectList(
                new QueryWrapper<CarVersionEntity>()
                        .eq("model_id", modelId).orderByAsc("sort_order").orderByAsc("id"))));
    }

    private Map<Long, BigDecimal> loadPrices(List<CarVersionEntity> versions) {
        Map<Long, BigDecimal> out = new HashMap<>();
        for (CarVersionEntity v : versions) {
            if (v.getPrice() != null) out.put(v.getId(), v.getPrice());
        }
        if (versions.isEmpty()) return out;
        List<Long> ids = versions.stream().map(CarVersionEntity::getId).toList();
        List<CarPriceEntity> rows = priceMapper.selectList(new QueryWrapper<CarPriceEntity>().in("version_id", ids));
        for (CarPriceEntity p : rows) {
            if (p.getAmount() == null) continue;
            out.merge(p.getVersionId(), p.getAmount(), BigDecimal::min);
        }
        return out;
    }

    private Dict loadDict() {
        List<CarParamDictEntity> rows = dictMapper.selectList(new QueryWrapper<>());
        Map<String, CarParamDictEntity> byKey = new LinkedHashMap<>();
        Map<String, String> aliasToKey = new HashMap<>();
        for (CarParamDictEntity d : rows) {
            if (d.getCanonicalKey() == null) continue;
            byKey.put(d.getCanonicalKey(), d);
            for (String alias : aliases(d)) aliasToKey.putIfAbsent(alias, d.getCanonicalKey());
        }
        return new Dict(byKey, aliasToKey, DictWeights.tierFactors(rows));
    }

    private List<String> aliases(CarParamDictEntity d) {
        if (d.getAliases() == null || d.getAliases().isBlank()) return List.of();
        try {
            return json.readValue(d.getAliases(), json.getTypeFactory()
                    .constructCollectionType(List.class, String.class));
        } catch (Exception e) {
            return List.of();
        }
    }

    private Map<String, CarParamCleanEntity> canonicalRows(Map<String, CarParamCleanEntity> raw, Dict dict) {
        Map<String, CarParamCleanEntity> out = new LinkedHashMap<>();
        for (Map.Entry<String, CarParamCleanEntity> e : raw.entrySet()) {
            String canonical = dict.byKey.containsKey(e.getKey()) ? e.getKey()
                    : dict.aliasToKey.getOrDefault(e.getKey(), e.getKey());
            out.merge(canonical, e.getValue(), CarFactService::better);
        }
        return out;
    }

    private List<CarVersionEntity> activeTrims(ModelData d) {
        List<CarVersionEntity> out = new ArrayList<>();
        for (CarVersionEntity v : d.versions) {
            if (!"ACTIVE".equals(v.getStatus())) continue;
            if (!"TRIM".equals(v.getTrimType())) continue;
            out.add(v);
        }
        return out;
    }

    private List<CarVersionEntity> selectTrims(ModelData d, List<Long> wanted) {
        List<CarVersionEntity> base = activeTrims(d);
        if (wanted == null || wanted.isEmpty()) return base;
        List<CarVersionEntity> out = new ArrayList<>();
        for (CarVersionEntity v : base) if (wanted.contains(v.getId())) out.add(v);
        return out.isEmpty() ? base : out;
    }

    private List<Long> listOfNullable(Long a, Long b) {
        List<Long> out = new ArrayList<>();
        if (a != null) out.add(a);
        if (b != null) out.add(b);
        return out;
    }

    private FactModels.TrimBrief brief(ModelData d, CarVersionEntity v, Dict dict, BigDecimal price) {
        Map<String, CarParamCleanEntity> canon = canonicalRows(d.cleans.getOrDefault(v.getId(), Map.of()), dict);
        List<FactModels.FactValue> specs = new ArrayList<>();
        canon.entrySet().stream()
                .filter(e -> dict.byKey.containsKey(e.getKey()))
                .filter(e -> valueRank(valueOf(e.getValue())) > 0)
                .sorted((x, y) -> {
                    BigDecimal wx = weight(dict.byKey.get(x.getKey()));
                    BigDecimal wy = weight(dict.byKey.get(y.getKey()));
                    return wy.compareTo(wx);
                })
                .limit(MAX_KEY_SPECS)
                .forEach(e -> specs.add(fact(e.getKey(), dict.byKey.get(e.getKey()), e.getValue())));
        return new FactModels.TrimBrief(v.getId(), v.getVersionName(), price, v.getPriceRemark(),
                v.getTrimType(), v.getStatus(), specs);
    }

    private FactModels.FactValue fact(String key, CarParamDictEntity d, CarParamCleanEntity c) {
        String display = d != null && d.getDisplayName() != null ? d.getDisplayName() : key;
        return new FactModels.FactValue(key, display, valueOf(c), unitOf(c), c.getValueType(),
                c.getId(), c.getConfidence());
    }

    private List<FactModels.DiffLine> diffs(ModelData d, List<CarVersionEntity> trims, Dict dict,
                                            List<String> onlyKeys, boolean requireDiff) {
        if (trims.isEmpty()) return List.of();
        if (requireDiff && trims.size() < 2) return List.of();
        Map<Long, Map<String, CarParamCleanEntity>> rows = new LinkedHashMap<>();
        for (CarVersionEntity v : trims) {
            rows.put(v.getId(), canonicalRows(d.cleans.getOrDefault(v.getId(), Map.of()), dict));
        }
        Set<String> keys = new LinkedHashSet<>();
        for (Map<String, CarParamCleanEntity> m : rows.values()) keys.addAll(m.keySet());
        List<FactModels.DiffLine> out = new ArrayList<>();
        for (String key : keys) {
            if (HEADER_KEY.equals(key)) continue;
            if (onlyKeys != null && !onlyKeys.contains(key)) continue;
            List<String> values = new ArrayList<>();
            Long paramId = null;
            boolean differs = false;
            String first = null;
            for (CarVersionEntity v : trims) {
                CarParamCleanEntity c = rows.get(v.getId()).get(key);
                String val = c == null ? "—" : FactCardRenderer.withUnit(valueOf(c), unitOf(c));
                if (paramId == null && c != null) paramId = c.getId();
                if (first == null) first = val;
                else if (!first.equals(val)) differs = true;
                values.add(v.getVersionName() + "=" + val);
            }
            if (requireDiff && !differs) continue;
            CarParamDictEntity dk = dict.byKey.get(key);
            String display = dk != null && dk.getDisplayName() != null ? dk.getDisplayName() : key;
            out.add(new FactModels.DiffLine(key, display, String.join("；", values), paramId));
        }
        out.sort(Comparator
                .comparingDouble((FactModels.DiffLine x) -> {
                    CarParamDictEntity dk = dict.byKey.get(x.key());
                    return dk == null ? 0 : weight(dk).doubleValue();
                }).reversed()
                .thenComparing(FactModels.DiffLine::key));
        return out.size() > MAX_DIFFS ? out.subList(0, MAX_DIFFS) : out;
    }

    private TrimScorer.TrimInput trimInput(ModelData d, CarVersionEntity v, Dict dict) {
        Map<String, CarParamCleanEntity> canon = canonicalRows(d.cleans.getOrDefault(v.getId(), Map.of()), dict);
        Map<String, TrimScorer.Metric> metrics = new LinkedHashMap<>();
        for (Map.Entry<String, CarParamCleanEntity> e : canon.entrySet()) {
            CarParamDictEntity dk = dict.byKey.get(e.getKey());
            if (dk == null || dk.getDimension() == null || "NONE".equals(dk.getDimension())) continue;
            if (DictWeights.tierOf(dk) == 0) continue;   // 显式排除（价格/列头/质保）
            TrimScorer.Metric m = metricFor(e.getValue(), dk, dict);
            if (m != null) metrics.put(e.getKey(), m);
        }
        BigDecimal price = d.prices.getOrDefault(v.getId(), v.getPrice());
        return new TrimScorer.TrimInput(v.getId(), v.getVersionName(), price, metrics);
    }

    private TrimScorer.Metric metricFor(CarParamCleanEntity c, CarParamDictEntity dk, Dict dict) {
        String key = c.getParamKey();
        String dim = dk.getDimension();
        double w = DictWeights.effectiveWeight(dk, dict.tierFactors());
        if (w <= 0) return null;
        String value = valueOf(c);
        if (value == null || value.isBlank()) return null;

        String parseMode = dk.getParseMode();
        Double num = number(c, key, value, parseMode);
        boolean numericish = num != null && (parseMode != null
                || NUMERIC_KEYS.contains(key)
                || "NUMBER".equals(c.getValueType()) || PARSE_NUMERIC.contains(key));
        if (numericish) {
            // 方向优先取字典（数据驱动）；历史行缺列时回退硬编码集合
            boolean higher = dk.getHigherBetter() != null
                    ? dk.getHigherBetter() : !LOWER_BETTER.contains(key);
            return new TrimScorer.Metric(dim, num, higher, w, false);
        }
        return new TrimScorer.Metric(dim, enumScore(key, value), true, w, true);
    }

    /** 数值解析：numericValue 优先；复合值按键规则解析（尺寸取车长、后备厢取最大容积、座椅布局取座位数）。 */
    private Double number(CarParamCleanEntity c, String key, String value, String parseMode) {
        // 解析口径优先取字典（parse_mode）；历史行缺列时回退键规则
        if ("FIRST_NUMBER".equals(parseMode)) return firstNumber(value);
        if ("MAX_NUMBER".equals(parseMode)) return maxNumber(value);
        if ("DIGIT_SUM".equals(parseMode)) return digitSum(value);
        if ("长×宽×高".equals(key)) {
            Double n = firstNumber(value);
            return n;
        }
        if ("后备厢容积".equals(key)) {
            return maxNumber(value);
        }
        if ("座椅布局".equals(key)) {
            return digitSum(value);
        }
        if (c.getNumericValue() != null) return c.getNumericValue().doubleValue();
        if (NUMERIC_KEYS.contains(key) || PARSE_NUMERIC.contains(key)
                || "NUMBER".equals(c.getValueType())) {
            return firstNumber(value);
        }
        return null;
    }

    /** 复合值里取最大数（后备厢容积「400/1200」→1200）。 */
    static Double maxNumber(String value) {
        Matcher m = ALL_NUM.matcher(value.replace(",", ""));
        double max = -Double.MAX_VALUE;
        boolean any = false;
        while (m.find()) {
            max = Math.max(max, Double.parseDouble(m.group(1)));
            any = true;
        }
        return any ? max : null;
    }

    /** 数字位求和（座椅布局「2+2+2」→6 座）。 */
    static Double digitSum(String value) {
        int sum = 0;
        boolean any = false;
        for (char ch : value.toCharArray()) {
            if (ch >= '0' && ch <= '9') {
                sum += ch - '0';
                any = true;
            }
        }
        return any ? (double) sum : null;
    }

    /** 枚举/文本 → 0~1 分。 */
    static double enumScore(String key, String value) {
        String v = value == null ? "" : value.trim();
        if (v.isEmpty() || "-".equals(v) || "—".equals(v) || "不适用".equals(v)) return 0;
        if (v.equals("无")) return 0;
        if (v.startsWith("可选装") || v.contains("○")) return 0.5;
        if ("“天神之眼”辅助驾驶系统".equals(key) || key.contains("天神之眼")) {
            Matcher m = Pattern.compile("天神之眼\\s*([ABC])").matcher(v);
            if (m.find()) {
                return switch (m.group(1)) {
                    case "A" -> 1.0;
                    case "B" -> 0.8;
                    default -> 0.4;
                };
            }
            return 0.6;
        }
        if ("驱动型式".equals(key)) {
            if (v.contains("四驱") && (v.contains("/") || v.contains("、") || v.contains("或"))) return 0.8;  // 四驱可选
            if (v.contains("四驱")) return 1.0;
            if (v.contains("后驱")) return 0.6;
            if (v.contains("前驱")) return 0.4;
            return 0.5;
        }
        if ("前悬架类型".equals(key) || "后悬架类型".equals(key)) {
            if (v.contains("空气") || v.contains("空悬") || v.contains("双腔")) return 1.0;
            if (v.contains("双叉臂") || v.contains("五连杆") || v.contains("多连杆")) return 0.6;
            if (v.contains("麦弗逊")) return 0.4;
            return 0.5;
        }
        if ("主驾座椅功能".equals(key) || "副驾座椅功能".equals(key)) {
            int hits = 0;
            for (String w : List.of("通风", "加热", "按摩", "电动", "记忆", "腰撑", "腿托", "零重力")) {
                if (v.contains(w)) hits++;
            }
            return Math.min(1.0, hits / 5.0);
        }
        int rank = valueRank(v);
        if (rank >= 5) return 1.0;
        if (rank == 4) return 0.5;
        if (rank <= 0) return 0;
        return 1.0;
    }

    private List<CarRagService.Citation> citations(FactModels.FactCard card) {
        List<CarRagService.Citation> out = new ArrayList<>();
        String model = card.modelName() == null ? "" : card.modelName();
        for (FactModels.TrimBrief t : card.trims()) {
            if (out.size() >= MAX_CITES) break;
            String line = t.versionName() + (t.price() != null ? "：" + FactCardRenderer.money(t.price()) + " 元起" : "");
            out.add(new CarRagService.Citation("CAR", model + "·" + t.versionName(), "TRIM_FACT",
                    1.0, cut(line, CITE_TEXT_MAX), t.versionId()));
        }
        for (FactModels.DiffLine d : card.diffs()) {
            if (out.size() >= MAX_CITES) break;
            out.add(new CarRagService.Citation("CAR", model, "TRIM_DIFF", 1.0,
                    cut(d.displayName() + "：" + d.valuesByTrim(), CITE_TEXT_MAX), d.paramId()));
        }
        for (FactModels.TrimRank r : card.ranks()) {
            if (out.size() >= MAX_CITES) break;
            out.add(new CarRagService.Citation("CAR", model + "·" + r.versionName(), "TRIM_RECOMMEND",
                    1.0, cut("综合分 " + r.score() + "，边际 " + r.marginalPer10k() + " 分/万元", CITE_TEXT_MAX),
                    r.versionId()));
        }
        return out;
    }

    // =====================================================================
    // 6) 小工具
    // =====================================================================

    private static CarParamCleanEntity better(CarParamCleanEntity a, CarParamCleanEntity b) {
        int ra = valueRank(valueOf(a));
        int rb = valueRank(valueOf(b));
        if (ra != rb) return ra > rb ? a : b;
        BigDecimal ca = a.getConfidence() == null ? BigDecimal.ZERO : a.getConfidence();
        BigDecimal cb = b.getConfidence() == null ? BigDecimal.ZERO : b.getConfidence();
        int cmp = ca.compareTo(cb);
        if (cmp != 0) return cmp > 0 ? a : b;
        long ia = a.getId() == null ? 0 : a.getId();
        long ib = b.getId() == null ? 0 : b.getId();
        return ia >= ib ? a : b;
    }

    /** 有意义值排序：有(5) &gt; 可选装(4) &gt; 无(3) &gt; 其他文本(2) &gt; '-'/空(0/-1)。 */
    static int valueRank(String v) {
        if (v == null) return -1;
        String s = v.trim();
        if (s.isEmpty()) return -1;
        if ("-".equals(s) || "—".equals(s) || "不适用".equals(s)) return 0;
        if ("有".equals(s)) return 5;
        if (s.startsWith("可选装") || s.contains("○")) return 4;
        if ("无".equals(s)) return 3;
        return 2;
    }

    static String valueOf(CarParamCleanEntity c) {
        if (c == null) return null;
        String v = c.getParamValue();
        if (v == null || v.isBlank()) v = c.getRawValue();
        return v;
    }

    private static String unitOf(CarParamCleanEntity c) {
        return c == null ? null : c.getUnit();
    }

    private static BigDecimal weight(CarParamDictEntity d) {
        return d.getDecisionWeight() == null ? new BigDecimal("0.5") : d.getDecisionWeight();
    }

    private VehicleClass vehicleClass(CarModelEntity m) {
        VehicleClass override = VehicleClass.of(m.getVehicleClassOverride());
        return override != null ? override : VehicleClass.of(m.getVehicleClass());
    }

    private VehicleProfile profileOf(CarModelEntity m) {
        return VehicleProfile.forClass(vehicleClass(m));
    }

    /** 版本名续航与 CLTC 值是否错位（用于推荐前校验）。 */
    private boolean mismatch(ModelData d, CarVersionEntity v, Dict dict) {
        CarParamCleanEntity c = canonicalRows(d.cleans.getOrDefault(v.getId(), Map.of()), dict)
                .get("CLTC纯电续驶里程");
        return nameValueMismatch(v.getVersionName(), c == null ? null : valueOf(c));
    }

    static Double firstNumber(String s) {
        if (s == null) return null;
        Matcher m = FIRST_NUM.matcher(s.replace(",", ""));
        return m.find() ? Double.parseDouble(m.group(1)) : null;
    }

    /** 版本名续航（如「220KM卓越型」）与 CLTC 值是否明显不一致（委托 VersionAlign，支持复合值）。 */
    static boolean nameValueMismatch(String versionName, String cltcValue) {
        return com.sparkora.car.service.VersionAlign.rangeMismatch(versionName, cltcValue);
    }

    private static String cut(String s, int max) {
        if (s == null) return "";
        return s.length() > max ? s.substring(0, max) + "…" : s;
    }
}
