package com.sparkora.car.service;

import com.sparkora.domain.entity.CarVersionEntity;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 同步终态数据闸门（11-29）：错位/缺列/零清洗必须被发现，且不误伤选装包与停售版本。 */
class SyncDataChecksTest {

    private static CarVersionEntity trim(long id, String name) {
        return trim(id, name, "TRIM", "ACTIVE");
    }

    private static CarVersionEntity trim(long id, String name, String trimType, String status) {
        CarVersionEntity v = new CarVersionEntity();
        v.setId(id);
        v.setVersionName(name);
        v.setTrimType(trimType);
        v.setStatus(status);
        return v;
    }

    private static Map<Long, Long> counts(long... pairs) {
        Map<Long, Long> m = new HashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) m.put(pairs[i], pairs[i + 1]);
        return m;
    }

    @Test
    void cleanDataPassesGate() {
        List<CarVersionEntity> versions = List.of(trim(1, "140KM领先型"), trim(2, "220KM超越型"));
        Map<Long, String> cltc = Map.of(1L, "140", 2L, "220");

        List<String> problems = SyncDataChecks.problems(versions,
                List.of("140KM领先型", "220KM超越型"), counts(1, 100, 2, 100), cltc);

        assertTrue(problems.isEmpty(), "干净数据不应产生 PARTIAL 原因");
    }

    @Test
    void detectsVersionRangeMismatch() {
        // 秦PLUS 串版：卓越型名字写 220KM，CLTC 却是 140
        List<CarVersionEntity> versions = List.of(trim(1, "220KM卓越型"), trim(2, "140KM领先型"));
        Map<Long, String> cltc = Map.of(1L, "140", 2L, "220");

        List<String> problems = SyncDataChecks.problems(versions,
                List.of("220KM卓越型", "140KM领先型"), counts(1, 100, 2, 100), cltc);

        assertEquals(1, problems.size());
        assertTrue(problems.get(0).contains("版本名续航与 CLTC 不一致 2 个"));
        assertTrue(problems.get(0).contains("220KM卓越型=140"));
    }

    @Test
    void detectsMissingParamColumns() {
        // 海狮06EV：8 个版本，参数「车型」行只有 4 列
        List<CarVersionEntity> versions = new ArrayList<>();
        for (int i = 1; i <= 8; i++) versions.add(trim(i, "版本" + i));
        List<String> columns = List.of("版本1", "版本2", "版本3", "版本4");

        List<String> problems = SyncDataChecks.problems(versions, columns, counts(
                1, 10, 2, 10, 3, 10, 4, 10, 5, 10, 6, 10, 7, 10, 8, 10), Map.of());

        assertTrue(problems.stream().anyMatch(p -> p.contains("参数缺列 4 个版本")));
    }

    @Test
    void detectsTrimsWithoutCleans() {
        List<CarVersionEntity> versions = List.of(trim(1, "605领航版"), trim(2, "605旗舰版"));

        List<String> problems = SyncDataChecks.problems(versions,
                List.of("605领航版", "605旗舰版"), counts(1, 50), Map.of());

        assertTrue(problems.stream().anyMatch(p -> p.contains("1 个版本无参数")));
    }

    @Test
    void optionPackAndDiscontinuedAreIgnored() {
        List<CarVersionEntity> versions = List.of(
                trim(1, "850KM后驱尊贵型"),
                trim(2, "四驱线控选装包", "OPTION_PACK", "ACTIVE"),
                trim(3, "老款尊荣型", "TRIM", "DISCONTINUED"));

        List<String> problems = SyncDataChecks.problems(versions, List.of("850KM后驱尊贵型"),
                counts(1, 100), Map.of());

        assertTrue(problems.isEmpty(), "选装包/停售版本没有参数列是正常的");
    }

    @Test
    void skipsColumnCheckWhenSourceHasNoHeader() {
        List<CarVersionEntity> versions = List.of(trim(1, "A"), trim(2, "B"));

        List<String> problems = SyncDataChecks.problems(versions, List.of(), counts(1, 10, 2, 10), Map.of());

        assertTrue(problems.isEmpty(), "源未给「车型」列头时不判缺列（避免误报）");
    }

    @Test
    void foldsLongExampleLists() {
        List<CarVersionEntity> versions = new ArrayList<>();
        Map<Long, Long> clean = new HashMap<>();
        for (int i = 1; i <= 5; i++) {
            versions.add(trim(i, "版本" + i));
            clean.put((long) i, 0L);
        }

        List<String> problems = SyncDataChecks.problems(versions, List.of(), clean, Map.of());

        assertTrue(problems.get(0).contains("5 个版本无参数"));
        assertTrue(problems.get(0).contains("等 5 个"));
    }
}
