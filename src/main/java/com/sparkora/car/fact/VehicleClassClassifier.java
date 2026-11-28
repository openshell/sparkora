package com.sparkora.car.fact;

import java.util.Map;

/**
 * 车辆类型规则分类（11-28-car-facts-p0）。
 *
 * <p>规则按序命中，全部基于**已清洗参数**（座椅布局/车身尺寸/轴距/加速）与车名关键词；
 * 无法判定时返回 null（由上层落家用默认档，输出 profileSource=DEFAULT）。
 * 人工覆盖列 {@code vehicle_class_override} 优先于本规则。
 */
public final class VehicleClassClassifier {

    private VehicleClassClassifier() {
    }

    /** 分类结果：class 可空；source=RULE（规则命中）/ DEFAULT（无法判定）。 */
    public record Result(VehicleClass vehicleClass, String source) {
    }

    public static Result classify(String name, Map<String, String> params) {
        String n = name == null ? "" : name;
        String layout = params == null ? null : params.get("座椅布局");
        Integer seats = seats(layout);
        Double height = height(params == null ? null : params.get("长×宽×高"));
        Double wheelbase = firstNumber(params == null ? null : params.get("轴距"));
        Double accel = firstNumber(params == null ? null : params.get("0~100km/h加速时间"));

        // 1) MPV：7 座及以上，或 2+2+3 布局
        if ((layout != null && layout.contains("2+2+3")) || (seats != null && seats >= 7)) {
            return new Result(VehicleClass.MPV, "RULE");
        }
        // 2) 性能车：命名或加速 ≤4.0s
        if (containsAny(n, "性能", "GT", "RS", "性能版") || (accel != null && accel > 0 && accel <= 4.0)) {
            return new Result(VehicleClass.PERFORMANCE, "RULE");
        }
        // 3) 越野/皮卡
        if (containsAny(n, "皮卡", "越野", "豹5", "豹8")) {
            return new Result(VehicleClass.OFFROAD, "RULE");
        }
        // 4) 商务/豪华
        if (containsAny(n, "商务", "行政", "豪华", "尊界", "腾势D9")) {
            return new Result(VehicleClass.BUSINESS, "RULE");
        }
        // 5) 车身高度：≥1650 视为 SUV；<1600 视为轿车
        if (height != null && height >= 1650) {
            return new Result(VehicleClass.SUV, "RULE");
        }
        if (height != null && height < 1600) {
            return new Result(VehicleClass.SEDAN, "RULE");
        }
        // 6) 轴距兜底（无车高时）：≥2850 多为中大型 SUV/MPV，其余按轿车
        if (wheelbase != null) {
            return new Result(wheelbase >= 2850 ? VehicleClass.SUV : VehicleClass.SEDAN, "RULE");
        }
        return new Result(null, "DEFAULT");
    }

    /** 座椅数：解析 "2+3"/"2+2+3" → 5/7。 */
    static Integer seats(String layout) {
        if (layout == null || layout.isBlank()) return null;
        int sum = 0;
        boolean any = false;
        for (char c : layout.toCharArray()) {
            if (c >= '0' && c <= '9') {
                sum += c - '0';
                any = true;
            }
        }
        return any ? sum : null;
    }

    /** 车高：从 "5045*1980*1760" 取第三段。 */
    static Double height(String lwh) {
        if (lwh == null || lwh.isBlank()) return null;
        String[] parts = lwh.replace('×', '*').replace('x', '*').replace('X', '*').split("\\*");
        if (parts.length < 3) return null;
        return firstNumber(parts[2]);
    }

    /** 取字符串中第一个数字（支持小数与千分位外的普通格式）。 */
    static Double firstNumber(String s) {
        if (s == null || s.isBlank()) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(\\d+(?:\\.\\d+)?)").matcher(s);
        return m.find() ? Double.parseDouble(m.group(1)) : null;
    }

    private static boolean containsAny(String text, String... words) {
        for (String w : words) {
            if (text.contains(w)) return true;
        }
        return false;
    }
}
