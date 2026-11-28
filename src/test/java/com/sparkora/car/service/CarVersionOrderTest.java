package com.sparkora.car.service;

import com.sparkora.domain.entity.CarVersionEntity;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 版本展示顺序：价格升序，空价最后，同价按 sort_order/id（11-28 详情页版本条乱序修复）。 */
class CarVersionOrderTest {

    private static CarVersionEntity v(long id, String name, String price, Integer sortOrder) {
        CarVersionEntity e = new CarVersionEntity();
        e.setId(id);
        e.setVersionName(name);
        e.setPrice(price == null ? null : new BigDecimal(price));
        e.setSortOrder(sortOrder);
        return e;
    }

    private static List<String> names(List<CarVersionEntity> list) {
        return list.stream().map(CarVersionEntity::getVersionName).toList();
    }

    @Test
    void sortsByPriceAscendingNotBySortOrder() {
        // 秦PLUS 59 真实数据：sort_order 是官网列顺序（卓越/领先/超越），价格顺序却是 领先 < 超越 < 卓越
        List<CarVersionEntity> versions = new ArrayList<>(List.of(
                v(456, "220KM卓越型", "100900", 0),
                v(457, "140KM领先型", "79900", 1),
                v(458, "220KM超越型", "90900", 2)));

        CarVersionOrder.sortByPrice(versions);

        assertEquals(List.of("140KM领先型", "220KM超越型", "220KM卓越型"), names(versions));
    }

    @Test
    void nullPriceGoesLast() {
        List<CarVersionEntity> versions = new ArrayList<>(List.of(
                v(1, "待定", null, 0),
                v(2, "B", "120000", 1),
                v(3, "A", "100000", 2)));

        CarVersionOrder.sortByPrice(versions);

        assertEquals(List.of("A", "B", "待定"), names(versions));
    }

    @Test
    void samePriceFallsBackToSortOrderThenId() {
        List<CarVersionEntity> versions = new ArrayList<>(List.of(
                v(12, "同价后", "100000", 1),
                v(10, "同价次", "100000", 0),
                v(11, "同价先", "100000", 0)));

        CarVersionOrder.sortByPrice(versions);

        assertEquals(List.of("同价次", "同价先", "同价后"), names(versions));
    }
}
