package com.sparkora.car.fact;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 参数字典规则分类器（11-28-car-dict-scoring）。
 *
 * <p>字典里 1,600+ 个键来自官网清洗结果，人工逐条策展不现实；本分类器把**长尾键**按关键词
 * 归到 5 个评分维度（tier=3 长尾，权重预算 10%，不稀释核心项），并给出
 * 数值方向（越大/越小越好）、复合值解析口径与适用能源类型。核心/次要键仍以
 * 迁移脚本里的显式策展行为准（tier=1/2），分类器**不覆盖**已有策展行。
 *
 * <p>设计原则：宁可留 NONE 也不猜——关键词命中不了的键保持可展示、不参与评分；
 * 明确不该进评分的键（价格/列头/质保/排量）落 {@code tier=0} + 排除原因。
 */
public final class ParamDictClassifier {

    /** 分类结果；{@code dimension=NONE} + {@code tier=0} 表示显式排除。 */
    public record Decision(String dimension, double weight, int tier, Boolean higherBetter,
                           String parseMode, String excludedReason) {
        public boolean excluded() {
            return tier == 0;
        }
    }

    /** 长尾键的默认权重（同 tier 内相对值，实际权重由 DictWeights 归一）。 */
    private static final double TAIL_WEIGHT = 0.2;

    /** 显式排除：键 → 原因。 */
    private static final Map<String, String> EXCLUDED = Map.of(
            "车型", "参数列头，非配置项",
            "建议零售价", "价格由 sparkora_car_price 计算，避免重复计分",
            "权益后价格", "价格由 sparkora_car_price 计算，避免重复计分",
            "限时超级优享价", "价格由 sparkora_car_price 计算，避免重复计分",
            "整车质保", "售后政策，非配置项",
            "排量", "排量无单调优劣（混动以效率为导向）",
            "发动机排量", "排量无单调优劣（混动以效率为导向）",
            "品牌", "非配置项",
            "上市时间", "非配置项",
            "年款", "非配置项");

    /** 显式归类覆盖：关键词会被更早的维度抢走、但语义明确的键（先于关键词规则）。 */
    private static final Map<String, String> OVERRIDES = Map.of(
            "车速感应自动上锁", "COMFORT");   // 含「车速」会被 POWER 抢走，实际是座舱便利项

    /** 越小越好的关键词（数值指标）。 */
    private static final List<String> LOWER_BETTER = List.of(
            "时间", "油耗", "电耗", "能耗", "质量", "重量", "风阻", "半径", "制动距离");

    /** 维度关键词规则：按顺序命中即停（顺序影响归类，见各维度注释）。 */
    private static final Map<String, List<String>> DIMENSION_RULES = new LinkedHashMap<>();

    static {
        // 顺序：RANGE → POWER → ADAS → SPACE → COMFORT
        // 「车身稳定系统」要落 ADAS（先命中稳定系统）而不是 SPACE（车身）；
        // 「座椅布局」不含 ADAS 关键词，落到 SPACE 而不是 COMFORT（座椅）。
        DIMENSION_RULES.put("RANGE", List.of("续航", "电池", "充电", "快充", "慢充", "油耗", "电耗", "能耗",
                "油箱", "补能"));
        DIMENSION_RULES.put("POWER", List.of("功率", "扭矩", "加速", "电机", "发动机", "驱动", "车速", "变速箱",
                "挡位", "四驱", "差速", "涡轮", "增压", "马力", "整备质量"));
        DIMENSION_RULES.put("ADAS", List.of("雷达", "摄像头", "碰撞", "巡航", "车道", "泊车", "辅助", "预警",
                "提醒", "制动", "气囊", "安全带", "盲区", "限速", "识别", "智驾", "领航", "天神之眼", "影像",
                "驻车", "防抱死", "牵引力", "稳定系统", "变道", "前照灯", "记录仪", "倒车", "全景", "千里眼",
                "刹车", "气帘", "动态控制", "坡道起步"));
        DIMENSION_RULES.put("SPACE", List.of("轴距", "车身", "尺寸", "容积", "后备厢", "后备箱", "前备厢",
                "前备箱", "行李厢", "座椅布局", "座位", "转弯半径", "离地间隙", "轮距", "车长", "车宽", "车高"));
        DIMENSION_RULES.put("COMFORT", List.of("座椅", "空调", "音响", "扬声器", "氛围灯", "天窗", "天幕", "冰箱",
                "屏幕", "屏", "Pad", "HUD", "无线", "钥匙", "OTA", "5G", "导航", "语音", "香氛", "隔音", "玻璃",
                "轮毂", "轮胎", "后视镜", "遮阳", "电动", "加热", "通风", "按摩", "记忆", "迎宾", "尾门", "杯架",
                "化妆镜", "220V", "行李架", "车联网", "蓝牙", "NFC", "悬架", "云辇", "WiFi", "热点", "上锁",
                "手车互联"));
    }

    private ParamDictClassifier() {
    }

    /**
     * 归类一个参数键。
     *
     * @param key       清洗表 param_key
     * @param valueType 清洗值类型（NUMBER/STRING/ENUM/LIST/…），用于决定数值口径
     */
    public static Decision classify(String key, String valueType) {
        if (key == null || key.isBlank()) {
            return new Decision("NONE", 0, 0, null, null, "空键");
        }
        String reason = EXCLUDED.get(key.trim());
        if (reason != null) {
            return new Decision("NONE", 0, 0, null, null, reason);
        }
        String dimension = dimensionOf(key);
        String parseMode = parseModeOf(key, valueType);
        Boolean higherBetter = parseMode == null ? null : !isLowerBetter(key);
        if (dimension == null) {
            // 关键词不命中：保持可展示、不参与评分（宁缺勿猜），但保留解析口径便于后续归类
            return new Decision("NONE", 0, 3, higherBetter, parseMode, null);
        }
        // RANGE/POWER 的差异化应来自数值（续航/电池/功率/加速）；
        // 枚举「有/无」落在这两个维度几乎都是营销功能项（如「前排USB充电接口」「23kW直流充电」），
        // 会把噪音当续航/动力差异——统一留 NONE，由策展键（tier1/2）负责布尔类指标。
        if (parseMode == null && ("RANGE".equals(dimension) || "POWER".equals(dimension))) {
            return new Decision("NONE", 0, 3, higherBetter, parseMode, null);
        }
        return new Decision(dimension, TAIL_WEIGHT, 3, higherBetter, parseMode, null);
    }

    static String dimensionOf(String key) {
        String override = OVERRIDES.get(key);
        if (override != null) return override;
        String lower = key.toLowerCase(Locale.ROOT);
        for (Map.Entry<String, List<String>> e : DIMENSION_RULES.entrySet()) {
            for (String kw : e.getValue()) {
                if (key.contains(kw) || lower.contains(kw.toLowerCase(Locale.ROOT))) return e.getKey();
            }
        }
        return null;
    }

    /** 数值解析口径；返回 null 表示按枚举（有/可选装/无）计分。 */
    static String parseModeOf(String key, String valueType) {
        if ("后备厢容积".equals(key) || "行李厢容积".equals(key)) return "MAX_NUMBER";
        if ("座椅布局".equals(key)) return "DIGIT_SUM";
        if ("长×宽×高".equals(key)) return "FIRST_NUMBER";
        if ("NUMBER".equals(valueType)) return "DIRECT";
        if (key.contains("容积") || key.contains("尺寸") || key.contains("车身")) return "FIRST_NUMBER";
        return null;
    }

    static boolean isLowerBetter(String key) {
        for (String kw : LOWER_BETTER) {
            if (key.contains(kw)) return true;
        }
        return false;
    }

    /** 适用能源类型：发动机/油箱相关只对混动有意义。 */
    static String appliesTo(String key) {
        if (key.contains("发动机") || key.contains("油箱") || key.contains("亏电")) return "DM";
        return "ALL";
    }
}
