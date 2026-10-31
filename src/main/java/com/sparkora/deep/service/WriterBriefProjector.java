package com.sparkora.deep.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sparkora.service.LayoutRules;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 10-27-ai-flavor-writing P1a(R11/design D9.1):写作简报投影。
 *
 * <p>把「写作蓝图 + 事实手册」确定性地投影成写作模型真正看到的素材:
 * <ol>
 *   <li>kind 重算:{@code value}(为空则 {@code key})含数字 → param,否则 background;</li>
 *   <li>节清洗:heading/claim 命中元叙述且<b>无映射证据</b> → 删除;非元叙述无证据仅保留最后一节
 *       {@code role=CONCLUSION} 的收束;全部被删时保留最后一节兜底,避免空投影;</li>
 *   <li>节数封顶:{@link LayoutRules#maxSections(Integer)}(如 3~5 → 5),超档从尾部合并相邻非 HOOK 节;</li>
 *   <li>事实限流:compact=6 / standard=10(legacy=不限),按 evidenceMap 原顺序去重后截断,
 *       去掉 confidence/source/alternatives,snippet 截 120 字且与 key/value 重复则丢弃;</li>
 *   <li>读者问题:取 {@code taskBrief.purpose.value} 首句;</li>
 *   <li>stats/warnings:确定性可复现,供预览抽屉展示,不进入写作 prompt。</li>
 * </ol>
 *
 * <p><b>同源</b>:预览接口与 {@code DeepWriterService.write} 共用本投影器,
 * 前端不得另写规则({@link #renderSections(WriterBrief)} 即写作侧 prompt 片段)。
 *
 * <p>纯算法 + Jackson 解析,无 Spring 依赖;解析失败降级为空投影/原序,绝不抛出。
 */
@Slf4j
public class WriterBriefProjector {

    /** compact 每节事实上限。 */
    public static final int CAP_COMPACT = 6;
    /** standard 每节事实上限。 */
    public static final int CAP_STANDARD = 10;
    /** snippet 截断长度。 */
    public static final int SNIPPET_MAX_CHARS = 120;

    /**
     * 元叙述节识别(design D9.1 step 2):「边界/还缺/行动清单/三种预算/不确定/资料/证据缺口/未给出/
     * 判断规则/证实/推翻」。只命中 heading/claim,不改变 evidenceMap。
     */
    static final Pattern META_SECTION = Pattern.compile(
            "边界|还缺|行动清单|三种预算|不确定|资料|证据缺口|未给出|判断规则|证实|推翻");

    private final ObjectMapper json;

    public WriterBriefProjector(ObjectMapper json) {
        this.json = json;
    }

    /** 单条写作素材事实(已去 confidence/source/alternatives)。 */
    public record Fact(String key, String value, String snippet, String kind) {}

    /** 投影后的一节。{@code takeaway} 是已经过元话语过滤的 claim。 */
    public record Section(String sectionId, String role, String heading, String takeaway,
                          String coverage, List<Fact> facts) {}

    /** 投影统计。{@code perSectionCap=0} 表示 legacy 不限流。 */
    public record Stats(int sourceSections, int keptSections, int mergedSections, int droppedSections,
                        int sourceFacts, int usedFacts, int omittedFacts, int perSectionCap) {}

    /** 写作简报(预览接口与写作 prompt 同源)。 */
    public record WriterBrief(String readerQuestion, String thesis, List<Section> sections,
                              Stats stats, List<String> warnings) {}

    /**
     * 执行投影。
     *
     * @param blueprintJson 写作蓝图 JSON(可空/畸形 → 空章节,不抛)
     * @param factSheetJson 事实手册 JSON(可空/畸形 → 无事实,不抛)
     * @param taskBriefJson 意图契约 JSON(仅取 purpose 首句)
     * @param options       生成选项(null → 默认)
     * @param targetWords   目标字数(决定分节上限)
     */
    public WriterBrief project(String blueprintJson, String factSheetJson, String taskBriefJson,
                               WriteOptions options, Integer targetWords) {
        WriteOptions opts = options == null ? WriteOptions.DEFAULT : options;
        boolean legacy = WriteOptions.MODE_LEGACY.equals(opts.materialMode());
        int perSectionCap = legacy ? 0
                : WriteOptions.MODE_STANDARD.equals(opts.materialMode()) ? CAP_STANDARD : CAP_COMPACT;
        List<String> warnings = new ArrayList<>();

        JsonNode blueprint = parseObject(blueprintJson);
        JsonNode entries = parseEntries(factSheetJson);
        JsonNode taskBrief = parseObject(taskBriefJson);

        Map<String, JsonNode> byKey = indexByKey(entries);
        List<RawSection> source = buildSourceSections(blueprint, byKey);
        List<Section> kept = new ArrayList<>();
        int merged = 0;

        if (legacy) {
            // 回滚模式:不清洗、不限流、不合并(保留旧投影节次)
            for (RawSection raw : source) {
                kept.add(perSectionCap > 0 ? limitFacts(raw.section(), perSectionCap, warnings) : raw.section());
            }
        } else {
            for (int i = 0; i < source.size(); i++) {
                RawSection raw = source.get(i);
                Section s = raw.section();
                boolean hasEvidence = !s.facts().isEmpty();
                boolean last = i == source.size() - 1;
                if (!hasEvidence) {
                    if (raw.metaAny()) {
                        warnings.add("已省略第 " + s.sectionId() + " 节(无证据且含元叙述):" + s.heading());
                        continue;
                    }
                    if (last && "CONCLUSION".equals(s.role())) {
                        kept.add(limitFacts(s, perSectionCap, warnings));
                        continue;
                    }
                    warnings.add("已省略第 " + s.sectionId() + " 节(无证据):" + s.heading());
                    continue;
                }
                if (raw.metaHeading()) {
                    // 有证据的元叙述「标题」不再单列(否则写作模型会写「边界/方法」节):
                    // 仅 claim 含取证词不合并——由 writerClaim 替换为中性指令,节本身的素材仍可用。
                    // 事实与判断并入前一节;无前置节时保留并交给标题改写硬约束。
                    if (!kept.isEmpty()) {
                        int prev = kept.size() - 1;
                        kept.set(prev, merge(kept.get(prev), s, perSectionCap, warnings));
                        merged++;
                        continue;
                    }
                    warnings.add("第 " + s.sectionId() + " 节含元叙述但无前置节可合并,保留并需改写标题");
                }
                kept.add(limitFacts(s, perSectionCap, warnings));
            }
            // 兜底:全部节被清洗时不输出空素材(保留最后一节,避免写作模型无节可写)
            if (kept.isEmpty() && !source.isEmpty()) {
                Section fallback = source.get(source.size() - 1).section();
                kept.add(limitFacts(fallback, perSectionCap, warnings));
                warnings.add("全部节均无可用证据,保留最后一节作为兜底:" + fallback.heading());
            }
            int max = LayoutRules.maxSections(targetWords);
            merged += mergeOverCap(kept, max, perSectionCap, warnings);
        }

        int sourceSections = source.size();
        int dropped = legacy ? 0 : Math.max(0, sourceSections - kept.size() - merged);
        int used = countUsedFacts(kept);
        int sourceFacts = entries.size();
        Stats stats = new Stats(sourceSections, kept.size(), merged, dropped,
                sourceFacts, used, Math.max(0, sourceFacts - used), perSectionCap);

        return new WriterBrief(readerQuestion(taskBrief), text(blueprint, "thesis"),
                kept, stats, warnings);
    }

    // ==================== 写作 prompt 渲染(预览与写作同源) ====================

    /**
     * 把投影结果渲染成写作 user prompt 的素材段(逐节 heading/takeaway/facts)。
     * 与预览接口返回的结构一一对应;文案契约见 docs/spec/brief-generation.md §6。
     */
    public static String renderSections(WriterBrief brief) {
        StringBuilder out = new StringBuilder();
        out.append("全文主张:").append(brief.thesis() == null ? "" : brief.thesis()).append('\n');
        out.append("写作要求:小标题须自行改写成面向读者的具体表达,不得照抄「建议主题」,"
                + "不得使用「边界」「还缺哪些数据」「不确定」「行动清单」「三种预算」等元叙述标题。\n");
        int idx = 0;
        for (Section s : brief.sections()) {
            idx++;
            out.append("\n第 ").append(idx).append(" 节(建议主题:")
                    .append(s.heading() == null || s.heading().isBlank() ? s.sectionId() : s.heading())
                    .append(",需改写为面向读者的具体小标题,不得照抄)\n");
            if (s.takeaway() != null && !s.takeaway().isBlank()) {
                out.append("- 本节要讲清:").append(s.takeaway()).append('\n');
            }
            out.append("【本节可用证据】(数值唯一来源,所有数值必须逐字出自此处):\n");
            if (s.facts().isEmpty()) out.append("- (无)\n");
            else out.append(renderFacts(s.facts()));
            if (!"COVERED".equals(s.coverage())) {
                out.append("【本节约束】").append(DeepWriterService.coverageInstruction(s.coverage())).append('\n');
            }
        }
        return out.toString();
    }

    /** 事实按 kind 分组渲染(去 confidence/source,保留 R1 降级 snippet 透传)。 */
    static String renderFacts(List<Fact> facts) {
        StringBuilder params = new StringBuilder();
        StringBuilder backgrounds = new StringBuilder();
        for (Fact f : facts) {
            StringBuilder line = new StringBuilder("- ").append(f.key());
            if (f.value() != null && !f.value().isBlank()) line.append(" = ").append(f.value());
            if (f.snippet() != null && !f.snippet().isBlank()) line.append(" | 证据:").append(f.snippet());
            line.append('\n');
            if (FactKindRules.BACKGROUND.equals(f.kind())) backgrounds.append(line);
            else params.append(line);   // 缺 kind 兜底进参数组
        }
        StringBuilder out = new StringBuilder();
        out.append("【参数事实】(可逐字引用数值):\n");
        out.append(params.length() == 0 ? "- (无)\n" : params);
        out.append("【背景素材】(仅用于叙事,不得据此新增数值):\n");
        out.append(backgrounds.length() == 0 ? "- (无)\n" : backgrounds);
        return out.toString();
    }

    // ==================== 解析/投影内部实现 ====================

    /** 原始节 + 元叙述判定(用<b>过滤前</b>的 heading/claim):metaHeading 决定是否合并,metaAny 决定无证据时是否删除。 */
    private record RawSection(Section section, boolean metaHeading, boolean metaAny) {}

    private List<RawSection> buildSourceSections(JsonNode blueprint, Map<String, JsonNode> byKey) {
        List<RawSection> out = new ArrayList<>();
        if (blueprint == null) return out;
        JsonNode evidenceMap = blueprint.path("evidenceMap");
        for (JsonNode section : blueprint.path("argumentStructure")) {
            String sectionId = text(section, "sectionId");
            String role = text(section, "role");
            String heading = text(section, "heading");
            String claim = text(section, "claim");
            List<String> keys = new ArrayList<>();
            String coverage = null;
            for (JsonNode ev : evidenceMap) {
                if (!sectionId.equals(text(ev, "sectionId"))) continue;
                for (JsonNode k : ev.path("entryKeys")) {
                    String ks = k.asText();
                    if (!ks.isBlank() && !keys.contains(ks)) keys.add(ks);
                }
                coverage = DeepWriterService.worstCoverage(coverage, text(ev, "coverage"));
            }
            if (coverage == null) coverage = "MISSING";
            List<Fact> facts = new ArrayList<>();
            for (String k : keys) {
                JsonNode e = byKey.get(k);
                if (e != null) facts.add(toFact(e));
            }
            Section projected = new Section(sectionId, role, heading,
                    DeepWriterService.writerClaim(claim), coverage, facts);
            boolean metaHeading = META_SECTION.matcher(heading).find();
            boolean metaAny = metaHeading || META_SECTION.matcher(claim).find();
            out.add(new RawSection(projected, metaHeading, metaAny));
        }
        return out;
    }

    private static Fact toFact(JsonNode e) {
        String key = text(e, "key");
        String value = text(e, "value");
        String kind = FactKindRules.kindOf(key, value);
        String snippet = text(e, "snippet");
        if (!snippet.isBlank() && (snippet.equals(key) || snippet.equals(value))) snippet = "";
        if (snippet.length() > SNIPPET_MAX_CHARS) snippet = snippet.substring(0, SNIPPET_MAX_CHARS);
        return new Fact(key, value, snippet, kind);
    }

    /** 事实限流:按原顺序去重后截断到 cap;记录截断 warning。 */
    private static Section limitFacts(Section s, int cap, List<String> warnings) {
        if (cap <= 0 || s.facts().size() <= cap) return s;
        List<Fact> limited = new ArrayList<>(s.facts().subList(0, cap));
        warnings.add("第 " + s.sectionId() + " 节事实超过上限(" + cap + "),已截断 "
                + (s.facts().size() - cap) + " 条");
        return new Section(s.sectionId(), s.role(), s.heading(), s.takeaway(), s.coverage(), limited);
    }

    /**
     * 超档合并:从尾部找相邻非 HOOK 节合并(claim 以「;」拼接、facts 合并后重新限流、保留靠前 heading)。
     *
     * @return 合并次数
     */
    private static int mergeOverCap(List<Section> sections, int max, int cap, List<String> warnings) {
        int merged = 0;
        while (sections.size() > max) {
            int target = -1;
            for (int i = sections.size() - 1; i >= 1; i--) {
                if (!isHook(sections.get(i - 1)) && !isHook(sections.get(i))) {
                    target = i;
                    break;
                }
            }
            if (target < 0) target = sections.size() - 1;   // 全 HOOK 等异常情形:合并末两节兜底
            Section a = sections.get(target - 1);
            Section b = sections.get(target);
            sections.set(target - 1, merge(a, b, cap, warnings));
            sections.remove(target);
            merged++;
        }
        return merged;
    }

    private static boolean isHook(Section s) {
        return "HOOK".equals(s.role());
    }

    private static Section merge(Section a, Section b, int cap, List<String> warnings) {
        String takeaway = joinClaims(a.takeaway(), b.takeaway());
        String coverage = DeepWriterService.worstCoverage(a.coverage(), b.coverage());
        Map<String, Fact> byKey = new LinkedHashMap<>();
        for (Fact f : a.facts()) byKey.putIfAbsent(f.key(), f);
        for (Fact f : b.facts()) byKey.putIfAbsent(f.key(), f);
        Section merged = new Section(a.sectionId(), a.role(), a.heading(), takeaway, coverage,
                new ArrayList<>(byKey.values()));
        warnings.add("已合并第 " + b.sectionId() + " 节到第 " + a.sectionId() + " 节");
        return limitFacts(merged, cap, warnings);
    }

    private static String joinClaims(String a, String b) {
        boolean hasA = a != null && !a.isBlank();
        boolean hasB = b != null && !b.isBlank();
        if (hasA && hasB) return a + ";" + b;
        return hasA ? a : (hasB ? b : "");
    }

    private static int countUsedFacts(List<Section> sections) {
        Set<String> keys = new LinkedHashSet<>();
        for (Section s : sections) {
            for (Fact f : s.facts()) {
                if (f.key() != null && !f.key().isBlank()) keys.add(f.key());
            }
        }
        return keys.size();
    }

    private static Map<String, JsonNode> indexByKey(JsonNode entries) {
        Map<String, JsonNode> byKey = new LinkedHashMap<>();
        for (JsonNode e : entries) {
            String k = text(e, "key");
            if (!k.isBlank()) byKey.putIfAbsent(k, e);
        }
        return byKey;
    }

    /** 读者问题:task_brief.purpose.value 首句;缺失/畸形 → null。 */
    static String readerQuestion(JsonNode taskBrief) {
        if (taskBrief == null) return null;
        JsonNode purpose = taskBrief.path("purpose");
        String v = purpose.isTextual() ? purpose.asText("") : purpose.path("value").asText("");
        v = v == null ? "" : v.trim();
        if (v.isEmpty()) return null;
        int cut = -1;
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            if (c == '。' || c == '！' || c == '？' || c == '；' || c == '\n') {
                cut = i;
                break;
            }
        }
        String first = cut >= 0 ? v.substring(0, cut + 1).trim() : v;
        return first.isEmpty() ? null : first;
    }

    private JsonNode parseObject(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            JsonNode n = json.readTree(raw);
            return n != null && n.isObject() ? n : null;
        } catch (Exception e) {
            log.warn("写作简报投影:JSON 解析失败,按空对象降级: {}", e.getMessage());
            return null;
        }
    }

    private JsonNode parseEntries(String factSheetJson) {
        JsonNode sheet = parseObject(factSheetJson);
        return sheet == null ? json.createArrayNode() : sheet.path("entries");
    }

    private static String text(JsonNode node, String field) {
        if (node == null) return "";
        return node.path(field).asText("").trim();
    }
}
