package com.sparkora.car.service;

import com.sparkora.domain.entity.CarVersionEntity;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 同步终态数据闸门（11-29-sync-data-gate）。
 *
 * <p>同步任务收尾时校验「数据本身对不对」，而不是只看接口是否报错：
 * 完整性校验（空/缺/失败）只能发现「没拿到」，发现不了「拿到了但串版/缺列/清洗为空」。
 * 11-28 的秦PLUS 串版正是这种情况——{@code sync_status=SUCCESS} 存了两周。
 *
 * <p>本类纯函数、无 IO：只决定「要不要记 PARTIAL、写什么原因」，**不修改任何数据**，也不阻断后续增量。
 */
public final class SyncDataChecks {

    /** 每类问题最多列出的版本名个数（其余折叠成「等 N 个」）。 */
    static final int EXAMPLES = 2;

    private SyncDataChecks() {
    }

    /**
     * @param versions       该车型全部版本（按 sort_order）
     * @param modelColumns   goodsParams「车型」行的列名；空表示源未给列头（此时跳过缺列检查）
     * @param cleanCount     版本 → 清洗行数
     * @param cltcByVersion  版本 → CLTC 纯电续航清洗值（用于版本名一致性检查）
     * @return 问题描述列表；空表示闸门通过
     */
    public static List<String> problems(List<CarVersionEntity> versions, List<String> modelColumns,
                                        Map<Long, Long> cleanCount, Map<Long, String> cltcByVersion) {
        List<String> out = new ArrayList<>();
        List<CarVersionEntity> trims = activeTrims(versions);
        if (trims.isEmpty()) return out;

        // A) 版本名续航 vs CLTC 值（复合值任一数字匹配即视为一致）
        List<String> mismatch = new ArrayList<>();
        for (CarVersionEntity v : trims) {
            String cltc = cltcByVersion.get(v.getId());
            if (VersionAlign.rangeMismatch(v.getVersionName(), cltc)) {
                mismatch.add(v.getVersionName() + "=" + cltc);
            }
        }
        if (!mismatch.isEmpty()) {
            out.add("版本名续航与 CLTC 不一致 " + mismatch.size() + " 个（" + examples(mismatch) + "）");
        }

        // B) 版本数与参数列头不一致（源缺列：版本存在但没有任何参数列）
        if (modelColumns != null && !modelColumns.isEmpty()) {
            Set<String> columns = new LinkedHashSet<>();
            for (String c : modelColumns) columns.add(VersionAlign.normalize(c));
            List<String> missing = new ArrayList<>();
            for (CarVersionEntity v : trims) {
                if (!columns.contains(VersionAlign.normalize(v.getVersionName()))) missing.add(v.getVersionName());
            }
            if (!missing.isEmpty()) {
                out.add("参数缺列 " + missing.size() + " 个版本（" + examples(missing) + "）");
            }
        }

        // C) 配置款没有任何清洗行（参数拿到了但清洗没产出）
        List<String> empty = new ArrayList<>();
        for (CarVersionEntity v : trims) {
            Long n = cleanCount.get(v.getId());
            if (n == null || n == 0) empty.add(v.getVersionName());
        }
        if (!empty.isEmpty()) {
            out.add(empty.size() + " 个版本无参数（" + examples(empty) + "）");
        }
        return out;
    }

    /** 只校验在售配置款：选装包/停售版本本来就可能没有独立参数列。 */
    static List<CarVersionEntity> activeTrims(List<CarVersionEntity> versions) {
        List<CarVersionEntity> out = new ArrayList<>();
        if (versions == null) return out;
        for (CarVersionEntity v : versions) {
            if (v == null) continue;
            if (v.getStatus() != null && !"ACTIVE".equals(v.getStatus())) continue;
            if (v.getTrimType() != null && !"TRIM".equals(v.getTrimType())) continue;
            out.add(v);
        }
        return out;
    }

    private static String examples(List<String> names) {
        if (names.size() <= EXAMPLES) return String.join("、", names);
        return String.join("、", names.subList(0, EXAMPLES)) + " 等 " + names.size() + " 个";
    }
}
