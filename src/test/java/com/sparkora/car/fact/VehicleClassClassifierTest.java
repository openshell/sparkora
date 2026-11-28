package com.sparkora.car.fact;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** 车辆类型规则分类单测（纯函数）。 */
class VehicleClassClassifierTest {

    @Test
    void mpvBySeatLayout() {
        var r = VehicleClassClassifier.classify("腾势D9", Map.of("座椅布局", "2+2+3"));
        assertEquals(VehicleClass.MPV, r.vehicleClass());
        assertEquals("RULE", r.source());
    }

    @Test
    void suvByHeight() {
        var r = VehicleClassClassifier.classify("第三代唐EV",
                Map.of("长×宽×高", "5045*1980*1760", "座椅布局", "2+3"));
        assertEquals(VehicleClass.SUV, r.vehicleClass());
    }

    @Test
    void sedanByLowHeight() {
        var r = VehicleClassClassifier.classify("汉EV",
                Map.of("长×宽×高", "4995*1910*1495", "轴距", "2920"));
        assertEquals(VehicleClass.SEDAN, r.vehicleClass());
    }

    @Test
    void performanceByNameOrAccel() {
        assertEquals(VehicleClass.PERFORMANCE,
                VehicleClassClassifier.classify("海豹06GT", Map.of()).vehicleClass());
        assertEquals(VehicleClass.PERFORMANCE,
                VehicleClassClassifier.classify("某车型", Map.of("0~100km/h加速时间", "3.9")).vehicleClass());
    }

    @Test
    void offroadAndBusiness() {
        assertEquals(VehicleClass.OFFROAD,
                VehicleClassClassifier.classify("方程豹 豹5", Map.of()).vehicleClass());
        assertEquals(VehicleClass.BUSINESS,
                VehicleClassClassifier.classify("某行政版", Map.of()).vehicleClass());
    }

    @Test
    void unknownFallsBackToDefault() {
        var r = VehicleClassClassifier.classify("未知车型", Map.of());
        assertNull(r.vehicleClass());
        assertEquals("DEFAULT", r.source());
    }

    @Test
    void parseHelpers() {
        assertEquals(7, VehicleClassClassifier.seats("2+2+3"));
        assertEquals(1760.0, VehicleClassClassifier.height("5045*1980*1760"));
        assertEquals(1760.0, VehicleClassClassifier.height("5045×1980×1760"));
    }
}
