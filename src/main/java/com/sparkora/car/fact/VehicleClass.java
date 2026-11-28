package com.sparkora.car.fact;

/**
 * 车辆类型（11-28-car-facts-p0）。由 {@link VehicleClassClassifier} 规则推导，可人工覆盖。
 */
public enum VehicleClass {
    SUV("SUV"),
    MPV("MPV"),
    SEDAN("轿车"),
    PERFORMANCE("性能车"),
    BUSINESS("商务/豪华"),
    OFFROAD("越野/皮卡");

    private final String label;

    VehicleClass(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public static VehicleClass of(String code) {
        if (code == null || code.isBlank()) return null;
        for (VehicleClass v : values()) {
            if (v.name().equalsIgnoreCase(code.trim())) return v;
        }
        return null;
    }
}
