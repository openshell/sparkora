package com.sparkora.deep.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 10-27-ai-flavor-writing P1a(R11/design D9.1):写作简报投影单测。
 *
 * <p>主夹具对齐线上 brief 82:41 条事实 / 21 条映射 / 6 节(其中 S5「结论边界」与
 * S6「行动清单」为无证据元叙述节)。断言 compact 后 4 节、每节 ≤6、stats 正确;
 * standard 每节 ≤10;legacy 不清洗/不限流。
 */
class WriterBriefProjectorTest {

    private final WriterBriefProjector projector = new WriterBriefProjector(new ObjectMapper());

    // ==================== brief 82 近似夹具 ====================

    /** 41 条事实:e1~e21 被蓝图映射,其余未映射。 */
    private static String factSheet() {
        StringBuilder sb = new StringBuilder("{\"entries\":[");
        for (int i = 1; i <= 41; i++) {
            if (i > 1) sb.append(',');
            sb.append("{\"key\":\"事实").append(i).append("\",\"value\":\"参数值").append(i)
                    .append("\",\"kind\":\"param\",\"confidence\":0.9,\"source\":{\"type\":\"KB\"}}");
        }
        return sb.append("]}").toString();
    }

    /** 6 节:S1~S4 有映射证据(S4 映射 7 条),S5/S6 为无证据元叙述节。 */
    private static String blueprint() {
        return "{"
                + "\"thesis\":\"第三代秦Plus的价格与配置值得单独判断\","
                + "\"audienceAngle\":\"想买车的人\","
                + "\"argumentStructure\":["
                + section("S1", "上市价格与版本怎么选", "HOOK", "价格区间决定购买建议")
                + "," + section("S2", "这一代的位置变化", "CONTEXT", "定位上探但价格克制")
                + "," + section("S3", "纯电与混动怎么取舍", "ARGUMENT", "通勤距离决定动力形式")
                + "," + section("S4", "配置差异集中在哪些地方", "EVIDENCE", "高配把舒适配置补齐")
                + "," + section("S5", "这份结论的边界：还缺哪些数据", "COUNTER", "目前能确认价格的只有部分版本")
                + "," + section("S6", "给你的行动清单：三种预算，三种等法", "CONCLUSION", "按预算分三档选择")
                + "],"
                + "\"evidenceMap\":["
                + evidence("S1", "COVERED", 1, 4)
                + "," + evidence("S2", "COVERED", 5, 8)
                + "," + evidence("S3", "COVERED", 9, 14)
                + "," + evidence("S4", "COVERED", 15, 21)
                + "]}";
    }

    private static String section(String id, String heading, String role, String claim) {
        return "{\"sectionId\":\"" + id + "\",\"heading\":\"" + heading + "\",\"role\":\"" + role
                + "\",\"claim\":\"" + claim + "\",\"narrativeIntent\":\"作者意图\",\"argumentRelation\":\"与全文关系\"}";
    }

    private static String evidence(String sectionId, String coverage, int from, int to) {
        StringBuilder keys = new StringBuilder("[");
        for (int i = from; i <= to; i++) {
            if (i > from) keys.append(',');
            keys.append("\"事实").append(i).append('"');
        }
        keys.append(']');
        return "{\"sectionId\":\"" + sectionId + "\",\"entryKeys\":" + keys + ",\"coverage\":\"" + coverage + "\"}";
    }

    private static final String TASK_BRIEF = "{\"purpose\":{\"value\":\"帮想买第三代秦Plus的人判断值不值得等。后续还要比配置。\"}}";

    private WriterBriefProjector.WriterBrief compact() {
        return projector.project(blueprint(), factSheet(), TASK_BRIEF, WriteOptions.DEFAULT, 1500);
    }

    @Test
    void compact_删除无证据元叙述节_保留4节且每节不超过6条() {
        WriterBriefProjector.WriterBrief brief = compact();

        assertEquals(4, brief.sections().size(), "6 节删掉 S5/S6 后应为 4 节");
        List<String> ids = brief.sections().stream().map(WriterBriefProjector.Section::sectionId).toList();
        assertFalse(ids.contains("S5"), "无证据的「结论边界」节应删除");
        assertFalse(ids.contains("S6"), "无证据的「行动清单」节应删除");
        assertTrue(ids.contains("S1") && ids.contains("S4"), "有证据的节应保留");
        for (WriterBriefProjector.Section s : brief.sections()) {
            assertTrue(s.facts().size() <= WriterBriefProjector.CAP_COMPACT,
                    "compact 每节事实不得超过 6 条: " + s.sectionId() + "=" + s.facts().size());
        }
        assertEquals(6, brief.sections().get(3).facts().size(), "S4 映射 7 条,compact 截断到 6");
    }

    @Test
    void compact_stats与warnings确定() {
        WriterBriefProjector.WriterBrief brief = compact();
        WriterBriefProjector.Stats stats = brief.stats();

        assertEquals(6, stats.sourceSections(), "源节数");
        assertEquals(4, stats.keptSections(), "保留节数");
        assertEquals(0, stats.mergedSections(), "未触发超档合并");
        assertEquals(2, stats.droppedSections(), "S5/S6 被清洗");
        assertEquals(41, stats.sourceFacts(), "源事实数");
        assertEquals(20, stats.usedFacts(), "4+4+6+6 条去重后进写作");
        assertEquals(21, stats.omittedFacts(), "41-20");
        assertEquals(WriterBriefProjector.CAP_COMPACT, stats.perSectionCap());

        String warnings = String.join("\n", brief.warnings());
        assertTrue(warnings.contains("S5"), "warnings 应记录被删的 S5");
        assertTrue(warnings.contains("S6"), "warnings 应记录被删的 S6");
        assertTrue(warnings.contains("截断"), "warnings 应记录 S4 事实截断");
    }

    @Test
    void standard_每节上限10_不截断S4() {
        WriterBriefProjector.WriterBrief brief = projector.project(
                blueprint(), factSheet(), TASK_BRIEF,
                new WriteOptions(WriteOptions.MODE_STANDARD, true, WriteOptions.SET_AUTO), 1500);

        assertEquals(4, brief.sections().size());
        assertEquals(7, brief.sections().get(3).facts().size(), "standard 上限 10,S4 的 7 条不截断");
        assertEquals(WriterBriefProjector.CAP_STANDARD, brief.stats().perSectionCap());
        assertEquals(21, brief.stats().usedFacts());
        assertEquals(20, brief.stats().omittedFacts());
    }

    @Test
    void legacy_不清洗不限流_保留6节() {
        WriterBriefProjector.WriterBrief brief = projector.project(
                blueprint(), factSheet(), TASK_BRIEF,
                new WriteOptions(WriteOptions.MODE_LEGACY, false, WriteOptions.SET_AUTO), 1500);

        assertEquals(6, brief.sections().size(), "legacy 回旧投影,不清洗节");
        assertNotNull(brief.sections().stream().filter(s -> "S5".equals(s.sectionId())).findFirst().orElse(null),
                "legacy 保留 S5");
        assertEquals(0, brief.stats().perSectionCap(), "legacy 不限流");
        assertEquals(0, brief.stats().mergedSections());
        assertEquals(0, brief.stats().droppedSections());
        assertEquals(7, brief.sections().get(3).facts().size(), "legacy 不截断 S4 的 7 条");
    }

    @Test
    void 读者问题取purpose首句_缺失为null() {
        assertEquals("帮想买第三代秦Plus的人判断值不值得等。", compact().readerQuestion());
        assertNull(projector.project(blueprint(), factSheet(), null, WriteOptions.DEFAULT, 1500).readerQuestion(),
                "taskBrief 缺失时读者问题为 null");
        assertNull(projector.project(blueprint(), factSheet(), "{\"purpose\":{}}",
                WriteOptions.DEFAULT, 1500).readerQuestion(), "purpose 为空时读者问题为 null");
    }

    @Test
    void 元叙述节有证据时并入前一节_不单列() {
        String bp = "{\"thesis\":\"元叙述合并\",\"argumentStructure\":["
                + section("S1", "价格怎么变了", "ARGUMENT", "价格判断")
                + "," + section("S2", "这份结论的边界：还缺哪些数据", "COUNTER", "工况口径不同")
                + "],\"evidenceMap\":["
                + evidence("S1", "COVERED", 1, 3)
                + "," + evidence("S2", "COVERED", 4, 5)
                + "]}";
        String fs = "{\"entries\":["
                + "{\"key\":\"事实1\",\"value\":\"参数1\"},{\"key\":\"事实2\",\"value\":\"参数2\"},"
                + "{\"key\":\"事实3\",\"value\":\"参数3\"},{\"key\":\"事实4\",\"value\":\"参数4\"},"
                + "{\"key\":\"事实5\",\"value\":\"参数5\"}]}";

        WriterBriefProjector.WriterBrief brief = projector.project(bp, fs, null, WriteOptions.DEFAULT, 1500);

        assertEquals(1, brief.sections().size(), "有证据的元叙述节应并入前一节,不再单列");
        assertEquals(1, brief.stats().mergedSections(), "元叙述合并计入 mergedSections");
        assertEquals(0, brief.stats().droppedSections(), "有证据不删除");
        assertTrue(String.join("\n", brief.warnings()).contains("已合并"), "warnings 记录元叙述合并");
        assertTrue(brief.sections().get(0).facts().size() <= WriterBriefProjector.CAP_COMPACT,
                "合并后仍受每节上限约束");
    }

    @Test
    void 仅claim含取证词_保留该节_claim中性替换() {
        String bp = "{\"thesis\":\"claim过滤\",\"argumentStructure\":["
                + section("S1", "价格梯度怎么拆", "ARGUMENT",
                        "目前可确认的版本价格只有入门价，其余版本未在手资料中给出，只能给出判断规则")
                + "],\"evidenceMap\":[{\"sectionId\":\"S1\",\"entryKeys\":[\"事实1\",\"事实2\"],"
                + "\"coverage\":\"COVERED\"}]}";
        String fs = "{\"entries\":[{\"key\":\"事实1\",\"value\":\"价格1\"},"
                + "{\"key\":\"事实2\",\"value\":\"价格2\"}]}";

        WriterBriefProjector.WriterBrief brief = projector.project(bp, fs, null, WriteOptions.DEFAULT, 1500);

        assertEquals(1, brief.sections().size(), "仅 claim 含取证词不应合并/删除该节");
        assertEquals(0, brief.stats().mergedSections());
        assertEquals(0, brief.stats().droppedSections());
        assertEquals(DeepWriterService.META_CLAIM_FALLBACK, brief.sections().get(0).takeaway(),
                "取证 claim 应替换为中性写作指令");
    }

    /** R9:仅含「目前能确认」的信息状态 claim(无「判断规则」等其它标记)也必须中性替换。 */
    @Test
    void 仅claim含目前能确认_也替换为中性指令() {
        String bp = "{\"thesis\":\"信息状态\",\"argumentStructure\":["
                + section("S1", "价格梯度", "ARGUMENT", "目前能确认价格的只有入门版")
                + "],\"evidenceMap\":[{\"sectionId\":\"S1\",\"entryKeys\":[\"事实1\"],"
                + "\"coverage\":\"COVERED\"}]}";
        String fs = "{\"entries\":[{\"key\":\"事实1\",\"value\":\"价格1\"}]}";

        WriterBriefProjector.WriterBrief brief = projector.project(bp, fs, null, WriteOptions.DEFAULT, 1500);

        assertEquals(DeepWriterService.META_CLAIM_FALLBACK, brief.sections().get(0).takeaway(),
                "「目前能确认」属信息状态取证说明,应中性替换");
    }

    @Test
    void 超档合并_从尾部合并相邻非HOOK节() {
        // 目标 800 → 分节上限 3;5 个非 HOOK 有证据节 → 合并 2 次
        StringBuilder sections = new StringBuilder();
        StringBuilder evidence = new StringBuilder();
        StringBuilder entries = new StringBuilder();
        for (int i = 1; i <= 5; i++) {
            if (i > 1) { sections.append(','); evidence.append(','); entries.append(','); }
            sections.append(section("P" + i, "主题" + i, "ARGUMENT", "判断" + i));
            String k1 = "键" + i + "a";
            String k2 = "键" + i + "b";
            evidence.append("{\"sectionId\":\"P").append(i).append("\",\"entryKeys\":[\"")
                    .append(k1).append("\",\"").append(k2).append("\"],\"coverage\":\"COVERED\"}");
            entries.append("{\"key\":\"").append(k1).append("\",\"value\":\"10").append(i).append("\"},")
                    .append("{\"key\":\"").append(k2).append("\",\"value\":\"20").append(i).append("\"}");
        }
        String bp = "{\"thesis\":\"合并测试\",\"argumentStructure\":[" + sections + "],\"evidenceMap\":[" + evidence + "]}";
        String fs = "{\"entries\":[" + entries + "]}";

        WriterBriefProjector.WriterBrief brief = projector.project(bp, fs, null, WriteOptions.DEFAULT, 800);

        assertEquals(3, brief.sections().size(), "超档后应裁剪到上限 3");
        assertEquals(2, brief.stats().mergedSections(), "合并 2 次");
        assertEquals(0, brief.stats().droppedSections(), "未删除有证据节");
        assertTrue(String.join("\n", brief.warnings()).contains("已合并"), "warnings 记录合并");
        for (WriterBriefProjector.Section s : brief.sections()) {
            assertTrue(s.facts().size() <= WriterBriefProjector.CAP_COMPACT, "合并后重新限流");
        }
    }

    @Test
    void kind按value是否含数字重算() {
        String fs = "{\"entries\":["
                + "{\"key\":\"价格\",\"value\":\"239900\"},"
                + "{\"key\":\"产品策略\",\"value\":\"纯电方向\"},"
                + "{\"key\":\"第2000座\",\"value\":\"\"},"
                + "{\"key\":\"品牌战略\",\"value\":\"\"}"
                + "]}";
        String bp = "{\"thesis\":\"kind\",\"argumentStructure\":["
                + section("S1", "价格", "ARGUMENT", "价格判断")
                + "],\"evidenceMap\":[{\"sectionId\":\"S1\",\"entryKeys\":[\"价格\",\"产品策略\",\"第2000座\",\"品牌战略\"],\"coverage\":\"COVERED\"}]}";

        List<WriterBriefProjector.Fact> facts = projector.project(bp, fs, null, WriteOptions.DEFAULT, 1500)
                .sections().get(0).facts();

        assertEquals(FactKindRules.PARAM, kindOf(facts, "价格"), "value 含数字 → param");
        assertEquals(FactKindRules.BACKGROUND, kindOf(facts, "产品策略"), "value 无数字 → background");
        assertEquals(FactKindRules.PARAM, kindOf(facts, "第2000座"), "value 空时按 key 含数字 → param");
        assertEquals(FactKindRules.BACKGROUND, kindOf(facts, "品牌战略"), "value 空、key 无数字 → background");
    }

    private static String kindOf(List<WriterBriefProjector.Fact> facts, String key) {
        return facts.stream().filter(f -> key.equals(f.key())).findFirst().orElseThrow().kind();
    }

    @Test
    void snippet截断与重复丢弃() {
        String longSnippet = "很长的证据".repeat(50);
        String fs = "{\"entries\":["
                + "{\"key\":\"价格\",\"value\":\"239900\",\"snippet\":\"239900\"},"
                + "{\"key\":\"背景\",\"value\":\"纯电\",\"snippet\":\"纯电\"},"
                + "{\"key\":\"续航\",\"value\":\"700\",\"snippet\":\"来自官网\"},"
                + "{\"key\":\"长文\",\"value\":\"\",\"snippet\":\"" + longSnippet + "\"}"
                + "]}";
        String bp = "{\"thesis\":\"snippet\",\"argumentStructure\":["
                + section("S1", "配置", "ARGUMENT", "配置判断")
                + "],\"evidenceMap\":[{\"sectionId\":\"S1\",\"entryKeys\":[\"价格\",\"背景\",\"续航\",\"长文\"],\"coverage\":\"COVERED\"}]}";

        List<WriterBriefProjector.Fact> facts = projector.project(bp, fs, null, WriteOptions.DEFAULT, 1500)
                .sections().get(0).facts();

        assertTrue(fact(facts, "价格").snippet().isEmpty(), "snippet 与 value 重复应丢弃");
        assertTrue(fact(facts, "背景").snippet().isEmpty(), "snippet 与 value 重复应丢弃");
        assertEquals("来自官网", fact(facts, "续航").snippet(), "不同 snippet 保留");
        assertEquals(WriterBriefProjector.SNIPPET_MAX_CHARS, fact(facts, "长文").snippet().length(),
                "超长 snippet 截断到 120 字");
    }

    private static WriterBriefProjector.Fact fact(List<WriterBriefProjector.Fact> facts, String key) {
        return facts.stream().filter(f -> key.equals(f.key())).findFirst().orElseThrow();
    }

    @Test
    void 去confidence与source_不出现作者侧元数据() {
        WriterBriefProjector.WriterBrief brief = compact();
        String prompt = WriterBriefProjector.renderSections(brief);
        assertFalse(prompt.contains("置信"), "投影不输出 confidence");
        assertFalse(prompt.contains("本节角色"), "投影不下发作者侧 role");
        assertFalse(prompt.contains("叙述意图"), "投影不下发 narrativeIntent");
        assertFalse(prompt.contains("与全文关系"), "投影不下发 argumentRelation");
        assertFalse(prompt.contains("读者切入"), "投影不下发 audienceAngle");
        assertFalse(prompt.contains("写作蓝图"), "投影不出现「写作蓝图」字样");
        assertTrue(prompt.contains("全文主张:第三代秦Plus的价格与配置值得单独判断"));
        assertTrue(prompt.contains("第 1 节(建议主题:上市价格与版本怎么选,需改写为面向读者的具体小标题,不得照抄)"));
        assertTrue(prompt.contains("- 本节要讲清:价格区间决定购买建议"));
        assertTrue(prompt.contains("【本节可用证据】(数值唯一来源,所有数值必须逐字出自此处):"));
    }

    @Test
    void 解析失败降级为空投影不抛() {
        WriterBriefProjector.WriterBrief brief = projector.project("{不是JSON", "不是JSON", "{不是JSON",
                WriteOptions.DEFAULT, 1500);
        assertEquals(0, brief.sections().size());
        assertEquals(0, brief.stats().sourceFacts());
        assertNull(brief.readerQuestion());
    }
}
