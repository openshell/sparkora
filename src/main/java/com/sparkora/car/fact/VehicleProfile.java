package com.sparkora.car.fact;

/**
 * 性价比档位与权重（11-28-car-facts-p0，决策见 docs/design/structured-facts-rag-narrative.md §10.1）。
 *
 * <p>只用于**车系内**版本排序：同一车系的轴距/尺寸通常相同，权重差异体现在续航、智驾、
 * 舒适配置与价格上。跨车系不可直接比较（口径不同，本期不做）。
 */
public enum VehicleProfile {
    FAMILY_SUV_MPV("家用 SUV/MPV", 22, 20, 8, 15, 25, 10),
    FAMILY_SEDAN("家用轿车/代步", 30, 25, 15, 12, 13, 5),
    PERFORMANCE("性能/运动", 15, 18, 30, 8, 15, 14),
    BUSINESS("商务/豪华", 12, 18, 8, 18, 24, 20),
    OFFROAD("越野/皮卡", 18, 15, 25, 18, 15, 9);

    private final String label;
    private final double price;
    private final double range;
    private final double power;
    private final double space;
    private final double adas;
    private final double comfort;

    VehicleProfile(String label, double price, double range, double power,
                   double space, double adas, double comfort) {
        this.label = label;
        this.price = price;
        this.range = range;
        this.power = power;
        this.space = space;
        this.adas = adas;
        this.comfort = comfort;
    }

    public String label() {
        return label;
    }

    /** 按维度取权重；未知维度返回 0。 */
    public double weightOf(String dimension) {
        if (dimension == null) return 0;
        return switch (dimension) {
            case "PRICE" -> price;
            case "RANGE" -> range;
            case "POWER" -> power;
            case "SPACE" -> space;
            case "ADAS" -> adas;
            case "COMFORT" -> comfort;
            default -> 0;
        };
    }

    /** 车辆类型 → 档位；未分类时落家用 SUV/MPV 默认档。 */
    public static VehicleProfile forClass(VehicleClass vehicleClass) {
        if (vehicleClass == null) return FAMILY_SUV_MPV;
        return switch (vehicleClass) {
            case SEDAN -> FAMILY_SEDAN;
            case PERFORMANCE -> PERFORMANCE;
            case BUSINESS -> BUSINESS;
            case OFFROAD -> OFFROAD;
            default -> FAMILY_SUV_MPV;
        };
    }

    /** 按 code/中文名解析；非法/空回退默认档。 */
    public static VehicleProfile of(String code) {
        if (code == null || code.isBlank()) return FAMILY_SUV_MPV;
        for (VehicleProfile p : values()) {
            if (p.name().equalsIgnoreCase(code.trim()) || p.label.equals(code.trim())) return p;
        }
        return FAMILY_SUV_MPV;
    }
}
