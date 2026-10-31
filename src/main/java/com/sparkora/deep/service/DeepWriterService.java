package com.sparkora.deep.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sparkora.ai.AiClient;
import com.sparkora.ai.AiException;
import com.sparkora.car.service.CarRagService;
import com.sparkora.domain.entity.ArticleBriefEntity;
import com.sparkora.domain.entity.ArticleProjectEntity;
import com.sparkora.domain.entity.ArticleVersionEntity;
import com.sparkora.domain.entity.StyleProfileEntity;
import com.sparkora.mapper.ArticleBriefMapper;
import com.sparkora.mapper.ArticleProjectMapper;
import com.sparkora.mapper.ArticleVersionMapper;
import com.sparkora.mapper.StyleProfileMapper;
import com.sparkora.service.LayoutRules;
import com.sparkora.service.MetaLeakCleaner;
import com.sparkora.service.ReaderViewRules;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 深度写作与数值校验(S9 ⑤⑥):
 * ⑤ 写作:风格画像 + 事实手册 + 锁定需求 → 正文;约束「所有数值必须出自事实手册」。
 * ⑥ 数值回查:正则抽取正文数值,与手册比对;未收录 → factRisks(high) 随版本落库。
 * 产物复用 version 表(gen_mode=DEEP 标记在 brief 侧)。
 *
 * 09-27-gen-async 批量异步化(对齐 ClarifyService 范式):
 *  原「单风格单版」同步调用改为 {@link #startBatch} 一次触发多风格:
 *  同步毫秒级:校验 brief/风格 + claim GENERATING_VERSIONS + self.runBatch + 返回占位;
 *  @Async runBatch 循环 {@link #write} → 汇总 advanceVersionsReady / 失败 failVersionsToReady。
 * 批量改造根因:前端串行多次调用会撞第 2 次 claim 的 409;批量也顺带简化前端编排。
 *
 * 10-02-fix-meta-leak-in-article-body(内部元话语泄漏三层防线,prompt 侧共用契约见 {@link ReaderViewRules}):
 *  R1 简报 fact_risks 只抽 claim 注入「禁止写入正文的断言」块({@link ReaderViewRules#forbiddenClaimsBlock}),
 *     写给作者的 suggestion 祈使句不再进素材区(线上 version 44 实测泄漏源);
 *  R2 system 追加 {@link ReaderViewRules#READER_RULES} 读者视角铁律(与 VersionService 主题分支共用文本);
 *  R3 落库前经 {@link MetaLeakCleaner} 句级清洗兜底,位置在 ⑥ 数值回查之前。
 *
 * 10-03-writer-evidence-projection(C4 写作按映射取用):
 *  写作从「整本 fact_sheet 注入」升级为「按 C3 {@code writing_blueprint} 的 argumentStructure 逐节、
 *  按 evidenceMap.entryKeys 硬约束取用」——每节仅注入该节映射到的 fact 条目,未映射事实/数值不得进正文;
 *  coverage=MISSING/PARTIAL 的节证据不足就不写/可跳过,禁止向读者交代缺口。
 *  数值回查升级为白名单:投影模式下只拿被映射条目的子集做允许集合,蓝图外数值 → {@code fact_risks} high。
 *  {@code writing_blueprint} 空/解析失败/
 *  argumentStructure 空数组 → 退化为既有整本手册注入(保留 kind 分组),保证不崩。
 *  {@code write()} 本身不做评审门(异步体内抛会被吞成项目失败);仅同步入口
 *  {@link #startWithSpecs} 要求 {@code writing_blueprint} 非空且 {@code blueprint_status=CONFIRMED}。
 */
@Slf4j
@Service
public class DeepWriterService {

    private final AiClient aiClient;
    private final ObjectMapper json;
    private final ArticleBriefMapper briefMapper;
    private final ArticleVersionMapper versionMapper;
    /** 项目 mapper(09-10-versions-page-fix:title 回退 project.topic 需取项目) */
    private final ArticleProjectMapper projectMapper;
    /** 系统检索设置(09-09-brief-gen-redesign R3):知识库停用时 rag_status=DISABLED */
    private final com.sparkora.service.SettingService settingService;
    /** 风格表回查(09-27-gen-async 批量:由 service 按 styleIds 解析 toneGuidance/name) */
    private final StyleProfileMapper styleMapper;
    /** 项目状态机唯一写权持有者(批量链路的抢占/推进/回退)。 */
    private final com.sparkora.service.ProjectStatusService statusService;
    /** 10-27 P1a(R11):写作简报投影器(预览与写作同源)。 */
    private final WriterBriefProjector projector;
    /** 深度配置(few-shot 全局开关);方法注入以保持既有构造器(单测直 new)兼容。 */
    private com.sparkora.config.DeepProperties deepProps;

    // 自注入代理,确保 @Async 生效(startBatch 内 this.runBatch 不会走代理)
    @Autowired
    @Lazy
    private DeepWriterService self;

    /** few-shot 全局开关(不配置 DeepProperties 时默认开)。 */
    @Autowired(required = false)
    public void setDeepProperties(com.sparkora.config.DeepProperties deepProps) {
        this.deepProps = deepProps;
    }

    public DeepWriterService(AiClient aiClient, ObjectMapper json,
                             ArticleBriefMapper briefMapper, ArticleVersionMapper versionMapper,
                             ArticleProjectMapper projectMapper,
                             com.sparkora.service.SettingService settingService,
                             StyleProfileMapper styleMapper,
                             com.sparkora.service.ProjectStatusService statusService) {
        this.aiClient = aiClient;
        this.json = json;
        this.briefMapper = briefMapper;
        this.versionMapper = versionMapper;
        this.projectMapper = projectMapper;
        this.settingService = settingService;
        this.styleMapper = styleMapper;
        this.statusService = statusService;
        this.projector = new WriterBriefProjector(json);
    }

    /** 版本标签序列(与 VersionService.LABELS 同口径:A/B/C…按项目内已有版本数续编) */
    private static final String LABELS = "ABCDEFGHIJ";

    /** 09-10-style-library-enhance:风格强化句(与 VersionService.generateOne 同款文案)。
     *  C1:文案外置模板 prompts/shared/style-enforce.st,两链路同源读取;
     *  10-27-ai-flavor-writing:降调为「自然融入」,不得为体现风格堆砌/生硬模仿。 */
    private static final String STYLE_ENFORCE =
            com.sparkora.ai.PromptTemplateLoader.render("shared/style-enforce.st", java.util.Map.of());

    /**
     * 10-27-ai-flavor-writing Addendum R9(design D3b):claim 级取证说明识别(仅用于注入过滤)。
     * 命中「资料/素材/手册/知识库 + 未|没有|无」「未给出/未公布/未提供/未收录」「无法确认/无法判断/无法计算」
     * 「不能确认/不能判断/目前能确认」「只能给出」「判断规则」「数据缺口/证据边界/证据不足」
     * 「没有确定答案/站不住/还悬着」等
     * 把研究进度/证据边界当读者内容的表述——这类 claim 由 planner 遗留,写作期不再原样下发。
     * 只作用于 claim 注入文案,heading/entryKeys/coverage 与数值白名单均不受影响。
     */
    static final Pattern META_CLAIM = Pattern.compile(
            "(资料|素材|手册|知识库)(未|没有|无)"
                    + "|未给出|未公布|未提供|未收录"
                    + "|无法确认|无法判断|无法计算"
                    + "|不能确认|不能判断|目前能确认|目前可确认"
                    + "|只能给出|判断规则|数据缺口|证据边界|证据不足"
                    + "|没有确定答案|站不住|还悬着");

    /** claim 命中 {@link #META_CLAIM} 时的中性替换文案(只写有证据的判断,不解释缺什么)。 */
    static final String META_CLAIM_FALLBACK =
            "本节只写有证据支撑的判断;未覆盖的版本或参数不写,也不要解释为什么没写";

    /** 批量生成单条风格选择(已解析:prompt/name 直接喂 {@link #write};legacy 路径 name/prompt 可为空)。 */
    public record StyleSpec(String prompt, String name) {}

    /**
     * 09-27-deep-writing-adaptive-sections R2:排版铁律「节数行」(随目标字数自适应);
     * 其余排版铁律(加粗/单段行数/禁止整篇无分节)保留不变,由调用方拼接。
     *
     * <p>09-27-shared-layout-rules R2:分档分类委托共享 {@link com.sparkora.service.LayoutRules},
     * 输出文案(单行分号串)逐字不变,行为零回归。
     */
    static String layoutRule(Integer targetWords) {
        com.sparkora.service.LayoutRules.SectionSpec s =
                com.sparkora.service.LayoutRules.sectionSpec(targetWords);
        return "排版铁律(公众号正文可读性,必须遵守):全文用 " + s.headings()
                + " 个「## 小标题」分节,每节 " + s.parasPerSection() + " 段,禁止整篇无分节;"
                + "蓝图节次与本节数冲突时,以本节数为准,合并相近的节;\n";
    }

    /**
     * 启动批量深度写作(同步毫秒级,占位语义):校验 brief/风格 + 原子抢占 GENERATING_VERSIONS 后立即返回,
     * 后台 self.runBatch 逐风格生成;前端靠项目状态轮询(GENERATING_VERSIONS→VERSIONS_READY)翻转刷新。
     *
     * @param styleIds 用户选中的风格 id 列表;空/缺省时按「无风格」生成一版(默认 tag「深度」)
     * @return 占位标记 {status:"GENERATING_VERSIONS", styleCount:N}
     */
    public Map<String, Object> startBatch(Long projectId, Long briefId, List<Long> styleIds) {
        return startBatch(projectId, briefId, styleIds, WriteOptions.DEFAULT);
    }

    /** 10-27 P1a:带写作选项的批量入口(旧签名委托默认 compact+fewShot+auto)。 */
    public Map<String, Object> startBatch(Long projectId, Long briefId, List<Long> styleIds, WriteOptions options) {
        ArticleBriefEntity b = requireBrief(projectId, briefId);
        List<StyleSpec> specs = new ArrayList<>();
        if (styleIds != null && !styleIds.isEmpty()) {
            if (styleIds.size() > LABELS.length())
                throw new IllegalArgumentException("一次最多生成 " + LABELS.length() + " 版");
            // 逐 id 回查并保序:用户显式选了风格,查无不静默降级(沿用原 /deep/generate 单风格口径)
            List<StyleProfileEntity> styles = styleMapper.selectBatchIds(styleIds);
            Map<Long, StyleProfileEntity> byId = new LinkedHashMap<>();
            for (StyleProfileEntity s : styles) byId.put(s.getId(), s);
            for (Long id : styleIds) {
                StyleProfileEntity s = byId.get(id);
                if (s == null) throw new IllegalArgumentException("风格不存在或已删除");
                specs.add(new StyleSpec(s.getToneGuidance() == null ? "" : s.getToneGuidance(), s.getName()));
            }
        } else {
            specs.add(new StyleSpec("", ""));   // 无风格:单版默认(style_tag 回退「深度」)
        }
        return startWithSpecs(projectId, b, specs, options);
    }

    /**
     * deprecated 兼容入口:旧前端直接传风格画像字符串(stylePrompt/styleName),已无前端调用;
     * 与 {@link #startBatch} 共用同一 claim/异步编排。
     */
    public Map<String, Object> startBatchLegacy(Long projectId, Long briefId, String stylePrompt, String styleName) {
        return startBatchLegacy(projectId, briefId, stylePrompt, styleName, WriteOptions.DEFAULT);
    }

    /** 10-27 P1a:带写作选项的 deprecated 兼容入口(旧签名委托默认值)。 */
    public Map<String, Object> startBatchLegacy(Long projectId, Long briefId, String stylePrompt,
                                                String styleName, WriteOptions options) {
        ArticleBriefEntity b = requireBrief(projectId, briefId);
        StyleSpec spec = new StyleSpec(stylePrompt == null ? "" : stylePrompt, styleName == null ? "" : styleName);
        return startWithSpecs(projectId, b, List.of(spec), options);
    }

    /** 公共编排:项目校验 + 蓝图评审门 + 陈旧判定 + 原子抢占 + 触发异步 + 返回占位。 */
    private Map<String, Object> startWithSpecs(Long projectId, ArticleBriefEntity b, List<StyleSpec> specs,
                                               WriteOptions options) {
        ArticleProjectEntity p = projectMapper.selectById(projectId);
        if (p == null) throw new IllegalArgumentException("项目不存在");
        // C4 写作评审门(仅同步入口;write() 内不做此门——异步体内抛会被吞成项目失败,体验差,
        // 且保持 write() 可被单测直接驱动)。控制器已把 IllegalStateException → 409。
        requireConfirmedBlueprint(b);
        if (statusService.stuckGenerating(p)) {
            throw new IllegalStateException("该项目正在生成中，请稍候（刷新页面可查看进度）");
        }
        // 原子抢占:深度源态 READY/DRAFT/VERSIONS_READY 或陈旧生成中;claimed==0 抛 409
        statusService.claimDeepVersionsGenerating(projectId, p, "生成版本");
        // 后台异步生成(经自注入代理确保 @Async 生效)
        (self == null ? this : self).runBatch(projectId, b.getId(), specs,
                options == null ? WriteOptions.DEFAULT : options);
        return Map.of("status", "GENERATING_VERSIONS", "styleCount", specs.size());
    }

    private ArticleBriefEntity requireBrief(Long projectId, Long briefId) {
        ArticleBriefEntity b = briefMapper.selectById(briefId);
        if (b == null) throw new IllegalArgumentException("brief 不存在");
        if (projectId != null && !projectId.equals(b.getProjectId()))
            throw new IllegalArgumentException("brief 不属于该项目");
        return b;
    }

    /**
     * C4 写作评审门:蓝图非空且 {@code blueprint_status=CONFIRMED} 才放行,否则 409 语义。
     *
     * <p>仅在同步入口 {@link #startWithSpecs} 调用;{@link #write} 不做此门(异步体内抛会被吞成项目失败,
     * 且保持 write() 可被单测直接驱动)。
     */
    static void requireConfirmedBlueprint(ArticleBriefEntity b) {
        boolean hasBlueprint = b.getWritingBlueprint() != null && !b.getWritingBlueprint().isBlank();
        if (!hasBlueprint || !"CONFIRMED".equals(b.getBlueprintStatus())) {
            throw new IllegalStateException("写作蓝图尚未确认，请先确认写作蓝图再生成正文");
        }
    }

    /**
     * 异步批量写作(由 self 代理调用):逐风格 {@link #write} 落版本,汇总部分失败;
     * 全部失败 → failVersionsToReady 落 last_version_error;成功 → advanceVersionsReady(firstId, partialErrors)。
     * 异步线程无调用方,顶层 catch 必调 fail* 回写(避免卡 GENERATING_VERSIONS 到 10min 自愈)。
     */
    @Async
    public void runBatch(Long projectId, Long briefId, List<StyleSpec> specs) {
        runBatch(projectId, briefId, specs, WriteOptions.DEFAULT);
    }

    /** 10-27 P1a:带写作选项的异步批量入口(options 透传到每个风格)。 */
    @Async
    public void runBatch(Long projectId, Long briefId, List<StyleSpec> specs, WriteOptions options) {
        List<Long> created = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        WriteOptions opts = options == null ? WriteOptions.DEFAULT : options;
        try {
            for (StyleSpec spec : specs) {
                // 错误信息/版本标签都用项目内下一可用标签(不再用批次内下标,避免历史版本 A-H 时错误仍显示 A)
                String label = nextLabel(projectId);
                String name = spec.name() == null || spec.name().isBlank() ? "深度" : spec.name();
                try {
                    created.add(write(projectId, briefId, spec.prompt(), spec.name(), opts, label));
                } catch (Exception e) {
                    log.warn("深度版本 {}({}) 生成失败 project={}: {}", label, name, projectId, e.getMessage());
                    errors.add("[" + label + ":" + name + "] " + e.getMessage());
                }
            }
            if (created.isEmpty()) {
                throw new AiException("全部版本生成失败: " + String.join("; ", errors), null);
            }
            String partial = errors.isEmpty() ? null : "部分版本失败: " + String.join("; ", errors);
            statusService.advanceVersionsReady(projectId, created.get(0), partial);
            log.info("深度批量生成完成 project={} created={} failed={}", projectId, created.size(), errors.size());
        } catch (Exception e) {
            // 异步体无调用方,异常只落状态。失败回退(仅生成中状态,防覆盖并发推进;截断收在状态服务)
            log.warn("深度批量生成失败 project={}: {}", projectId, e.getMessage(), e);
            statusService.failVersionsToReady(projectId, e.getMessage());
        }
    }

    /**
     * ⑤ 深度写作并落版本(⑥ 回查结果进 factRisks)。
     * @param briefId  含 fact_sheet 的 brief
     * @param stylePrompt 风格画像 toneGuidance(由 {@link #startBatch} 按 styleIds 回查后注入)
     * @param styleName 风格名(落版本 style_tag;空回退「深度」)
     * @return 落库的版本 id
     */
    public Long write(Long projectId, Long briefId, String stylePrompt, String styleName) throws Exception {
        return write(projectId, briefId, stylePrompt, styleName, WriteOptions.DEFAULT);
    }

    /** 10-27 P1a:带写作选项的深度写作(旧签名委托默认 compact+fewShot+auto)。 */
    public Long write(Long projectId, Long briefId, String stylePrompt, String styleName,
                      WriteOptions options) throws Exception {
        return write(projectId, briefId, stylePrompt, styleName, options, nextLabel(projectId));
    }

    /** 10-27 P1a:批次内已确定标签时复用同一标签(避免 runBatch 与 write 各算一次导致错误文案与落库标签不一致)。 */
    private Long write(Long projectId, Long briefId, String stylePrompt, String styleName,
                       WriteOptions options, String label) throws Exception {
        WriteOptions opts = options == null ? WriteOptions.DEFAULT : options;
        ArticleBriefEntity b = briefMapper.selectById(briefId);
        if (b == null) throw new IllegalArgumentException("brief 不存在");
        // 09-27-deep-writing-adaptive-sections:取一次项目快照(wordCountTarget 注入 + title 回退复用),
        // 避免为取目标字数额外新增查询(原 extractH1 内部自有一次,改造后复用本快照)。
        ArticleProjectEntity p = null;
        try {
            p = projectMapper.selectById(projectId);
        } catch (Exception e) {
            log.warn("取项目快照失败 projectId={}: {}", projectId, e.getMessage());
        }
        JsonNode sheet = json.readTree(b.getFactSheet() == null ? "{}" : b.getFactSheet());
        JsonNode entries = sheet.path("entries");
        // R5(09-27-tavily-extract-kind-hypotheses):手册条目带 kind 时按「参数事实 / 背景素材」分组呈现;
        // 全无 kind(历史 fact_sheet)时退化为原平铺行为(prompt 与旧实现逐字等价)。
        boolean hasKind = hasKind(entries);
        // C4(10-03-writer-evidence-projection):解析写作蓝图,按 evidenceMap.entryKeys 逐节投影 fact_sheet。
        // 投影模式判定:argumentStructure 为非空数组;空/解析失败 → 降级为整本手册注入(不崩)。
        JsonNode blueprint = parseBlueprint(b.getWritingBlueprint());
        boolean projection = blueprint != null && blueprint.path("argumentStructure").isArray()
                && !blueprint.path("argumentStructure").isEmpty();
        // 10-27 P1a:compact/standard 走 WriterBriefProjector;legacy 回旧投影(buildBlueprintSections)。
        boolean useWriterBrief = projection && !WriteOptions.MODE_LEGACY.equals(opts.materialMode());
        // R2(09-27-deep-writing-adaptive-sections):排版铁律「节数行」按目标字数自适应;其余铁律逐字保留。
        // C1:固定指令文字块外置为模板(prompts/deep/write-system-*.st 与 shared/reader-rules.st),
        // 动态的 [[layoutRule]] 与 [[hasKind]] 分支仍由 Java 控制,拼接结构逐字不变。
        // 10-27 P1a(R10/D9.4):few-shot 语感样本——开关关闭时不注入(system 与 P0 完全一致);
        // auto 按 styleName|stylePrompt 哈希在 A/B 间轮换,显式 A/B 时全部风格同一套。
        boolean fewShot = fewShotEnabled(opts);
        String fewShotSet = resolveFewShotSet(opts, styleName, stylePrompt);
        String system = com.sparkora.ai.PromptTemplateLoader.render("deep/write-system-base.st", java.util.Map.of())
                + (hasKind || useWriterBrief
                    ? com.sparkora.ai.PromptTemplateLoader.render("deep/write-system-kind.st", java.util.Map.of())
                    : "")
                + layoutRule(p == null ? null : p.getWordCountTarget())
                + com.sparkora.ai.PromptTemplateLoader.render("deep/write-system-layout.st", java.util.Map.of())
                + (fewShot
                    ? com.sparkora.ai.PromptTemplateLoader.render(
                            "deep/write-fewshot-" + fewShotSet.toLowerCase(java.util.Locale.ROOT) + ".st",
                            java.util.Map.of())
                    : "")
                + com.sparkora.ai.PromptTemplateLoader.render("shared/reader-rules.st", java.util.Map.of())
                // 10-27-ai-flavor-writing R1:人味铁律(禁元叙述/模板句/加粗金句/破折号限额/数值密度)。
                // 位于 reader-rules 之后、投影硬约束之前(design D1);模板以裸句结尾,此处补换行
                // 与 reader-rules 分块(reader-rules 自身无末尾换行)。
                + "\n" + com.sparkora.ai.PromptTemplateLoader.render("shared/prose-rules.st", java.util.Map.of());
        // C4 硬约束(投影模式):蓝图未映射的事实/数值不得进入正文;每节数值逐字出自【本节可用证据】。
        // 10-27-ai-flavor-writing R3/R4:标题与结构所有权回到写作模型(gaps 不落正文)。
        if (projection) {
            system = system + "\n深度写作硬约束(写作蓝图已确认,必须遵守):\n"
                    + "1. 按顺序组织各节;节数以排版铁律为准,蓝图节次与之冲突时合并相近的节;"
                    + "小标题必须自行改写为面向读者的具体表达,禁止照抄下方「建议主题」,"
                    + "禁止「边界」「还缺哪些数据」「不确定」「行动清单」「三种预算」等元叙述标题。\n"
                    + "2. 正文中出现的所有具体数值必须逐字出自该节【本节可用证据】;"
                    + "蓝图未映射到本节的任何事实/数值不得出现。\n"
                    + "3. 证据不足就不写,必要时整节跳过;禁止向读者交代数据缺口"
                    + "(如「资料未给出」「尚未公布」「无法确认」「待补齐」)。\n";
        }
        system = system + "\n";
        // 09-10-style-library-enhance:风格指令从 user prompt 迁入 system prompt(与仿写链路统一注入位置)
        if (stylePrompt != null && !stylePrompt.isBlank()) {
            system = system + "\n文风要求:\n" + stylePrompt + "\n" + STYLE_ENFORCE;
        }
        // R1(09-27-deep-writing-adaptive-sections):注入目标字数(null/≤0 → 1500,口径对齐 VersionService)。
        // 09-27-shared-layout-rules R2:默认值归一委托共享 LayoutRules(输出值不变)。
        int target = LayoutRules.normalizeTarget(p == null ? null : p.getWordCountTarget());
        StringBuilder user = new StringBuilder("目标字数：").append(target).append('\n');
        // 10-02 R4:创建输入注入写作 prompt(非空才加)
        if (p != null && p.getAudience() != null && !p.getAudience().isBlank()) {
            user.append("目标读者:").append(p.getAudience()).append('\n');
        }
        if (p != null && p.getContentDescription() != null && !p.getContentDescription().isBlank()) {
            user.append("内容描述:").append(p.getContentDescription()).append('\n');
        }
        WriterBriefProjector.WriterBrief writerBrief = null;
        if (useWriterBrief) {
            // 10-27 P1a:写作简报投影(节清洗/超档合并/事实限流/kind 重算),预览接口与本处同源。
            writerBrief = projector.project(b.getWritingBlueprint(), b.getFactSheet(), b.getTaskBrief(), opts, target);
            user.append(WriterBriefProjector.renderSections(writerBrief));
        } else if (projection) {
            // legacy 回滚:C4 旧投影——每节仅注入该节 evidenceMap.entryKeys 对应 fact 条目。
            // 仍投影一次仅用于写作档案 stats(prompt 不用投影结果,保证旧投影逐字不变)。
            writerBrief = projector.project(b.getWritingBlueprint(), b.getFactSheet(), b.getTaskBrief(), opts, target);
            user.append(buildBlueprintSections(blueprint, entries, hasKind));
        } else {
            // 降级模式(无蓝图/解析失败/argumentStructure 空):沿用整本手册注入(保留 kind 分组),保证不崩。
            StringBuilder factCtx = buildFactContext(entries, hasKind);
            user.append("事实手册(数值唯一来源):\n").append(factCtx).append('\n');
        }
        if (b.getClarifyAnswers() != null && !b.getClarifyAnswers().isBlank()) {
            user.append("用户锁定需求:\n").append(b.getClarifyAnswers()).append('\n');
        }
        // S6 选定标题:项目级 selected_title 非空时注入(与 VersionService 既有措辞同源);
        // 为空的历史项目不追加,prompt 与旧行为逐字等价。
        if (p != null && p.getSelectedTitle() != null && !p.getSelectedTitle().isBlank()) {
            user.append("\n【用户已选定标题,正文一级标题(#)请采用该标题,勿偏离原意】\n")
                .append(p.getSelectedTitle()).append('\n');
        }
        // R1(10-02-fix-meta-leak-in-article-body):原「事实风险:」整块注入改为「禁止写入正文的断言」——
        // fact_risks[].suggestion 是写给作者的祈使句,进正文素材区必被复述/改写成读者话术(线上 version 44 实测);
        // 只抽陈述性的 claim 作禁写清单,保留风险防护价值。
        String forbidden = ReaderViewRules.forbiddenClaimsBlock(b.getFactRisks());
        if (forbidden != null) user.append(forbidden);
        // 末尾指引句(投影/降级共用):直接写正文 Markdown。
        user.append("直接写正文 Markdown。");
        // R4(09-27-brief-writing-linkage-fix):正文是全链路最长输出,对齐 R4/R6 范式——
        // 首次 4096;截断(finish_reason=length)或异常提额 8192;仍截断再提额 16384(reasoning 模型
        // 的 max_tokens 含推理预算,实测 8192 可能被推理吃光,见 ai-rag-guidelines.md)。
        // 重试只包裹 AI 调用,版本 insert 仍只执行一次(下方落库逻辑不动)。
        AiClient.ChatResult cr;
        try {
            cr = aiClient.chat(system, user.toString(), 4096);
            if ("length".equals(cr.finishReason())) {
                throw new AiException("AI 输出被 max_tokens 截断(正文)", null);
            }
        } catch (Exception first) {
            log.warn("深度写作首次失败,提额重试(8192) briefId={}: {}", briefId, first.getMessage());
            try {
                cr = aiClient.chat(system,
                        user + "\n注意:上次输出被截断,请输出完整正文。", 8192);
                if ("length".equals(cr.finishReason())) {
                    throw new AiException("AI 输出仍被 max_tokens 截断(正文)", first);
                }
            } catch (Exception second) {
                log.warn("深度写作二次失败,再提额重试(16384) briefId={}: {}", briefId, second.getMessage());
                cr = aiClient.chat(system,
                        user + "\n注意:上次输出被截断,请输出完整正文。", 16384);
                if ("length".equals(cr.finishReason())) {
                    throw new AiException("AI 输出三次均被 max_tokens 截断(正文)", first);
                }
            }
        }
        String content = cr.content();
        // R3(10-02-fix-meta-leak-in-article-body):落库前确定性清洗内部元话语(句级删除,见 MetaLeakCleaner)。
        // 位置在 ⑥ 数值回查之前:已删句不再参与数值比对,避免为「无法计算完成率」这类句子误报 high 风险。
        // cleanForPersist:整篇皆为元话语(清洗致空)时回退原文,不落空正文。
        MetaLeakCleaner.CleanResult cleaned = MetaLeakCleaner.cleanForPersist(content);
        if (!cleaned.removed().isEmpty()) {
            log.warn("深度写作清洗正文内部元话语 briefId={} 删句数={} 清洗后无正文回退原文={} 原文={}",
                    briefId, cleaned.removed().size(), cleaned.content().equals(cr.content()), cleaned.removed());
        }
        content = cleaned.content();

        // ⑥ 数值回查(白名单):投影模式仅允许 evidenceMap.entryKeys 映射到的条目参与比对,
        // 蓝图未映射条目里的数字因不在允许集合 → 报 high(AC3);降级模式沿用整本 fact_sheet。
        List<String> unknown = verifyNumbers(content, allowedFactSubset(blueprint, projection, b.getFactSheet()));
        String factRisks;
        if (unknown.isEmpty()) {
            factRisks = "[]";
        } else {
            List<Map<String, Object>> risks = new ArrayList<>();
            for (String u : unknown) {
                Map<String, Object> r = new LinkedHashMap<>();
                r.put("claim", "正文数值「" + u + "」未收录于事实手册");
                r.put("riskLevel", "high");
                r.put("suggestion", "该数值无事实手册出处,发布前必须人工核实或删除");
                risks.add(r);
            }
            factRisks = json.writeValueAsString(risks);
            log.warn("数值回查发现未收录数值 briefId={} unknown={}", briefId, unknown);
        }

        var v = new com.sparkora.domain.entity.ArticleVersionEntity();
        v.setProjectId(projectId);
        v.setBriefId(briefId);
        // 检索状态(09-09-brief-gen-redesign R3):知识库停用(全局设置)时标 DISABLED,不与 NO_KNOWLEDGE 混淆;
        // 启用时深度写作阶段的本地检索语义维持 OK(fact_sheet 即引用来源)
        v.setRagStatus(settingService.isKbEnabled() ? "OK" : "DISABLED");
        v.setFactRisks(factRisks);
        v.setAiModel(cr.model());
        v.setTokenUsage(cr.totalTokens());
        v.setContentMd(content);
        // 09-10-versions-page-fix:深度链路此前漏填 title/version_label/style_tag/word_count,
        // 与多版本链路(VersionService.generateOne)对齐补齐,消除版本页 undefined/null 与字数统计为空
        v.setTitle(resolveTitle(p == null ? null : p.getSelectedTitle(), content, p == null ? null : p.getTopic()));
        v.setVersionLabel(label);
        // style_tag 列 VARCHAR(20),超长截断防御(PG 超长 insert 直接报错会阻断整次生成)
        String tag = styleName == null || styleName.isBlank() ? "深度" : styleName;
        v.setStyleTag(tag.length() > 20 ? tag.substring(0, 20) : tag);
        v.setWordCount(content.length());
        // 10-27 P1a(R11):写作档案快照(options/stats/实际 few-shot set),旧版为 null。
        v.setWriteProfile(buildWriteProfile(opts, fewShot, fewShotSet, writerBrief));
        v.setCreatedAt(LocalDateTime.now());
        versionMapper.insert(v);
        return v.getId();
    }

    /**
     * 10-27 P1a:版本写作档案(design D9.3)。生成时快照,不随正文编辑回写。
     * 无蓝图(降级模式)时 stats 全 0,仍记录 options 与 few-shot 实际状态。
     */
    private String buildWriteProfile(WriteOptions opts, boolean fewShot, String fewShotSet,
                                     WriterBriefProjector.WriterBrief writerBrief) throws Exception {
        WriterBriefProjector.Stats s = writerBrief == null
                ? new WriterBriefProjector.Stats(0, 0, 0, 0, 0, 0, 0, 0)
                : writerBrief.stats();
        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("sourceSections", s.sourceSections());
        stats.put("keptSections", s.keptSections());
        stats.put("mergedSections", s.mergedSections());
        stats.put("droppedSections", s.droppedSections());
        stats.put("sourceFacts", s.sourceFacts());
        stats.put("usedFacts", s.usedFacts());
        stats.put("omittedFacts", s.omittedFacts());
        stats.put("perSectionCap", s.perSectionCap());
        Map<String, Object> profile = new LinkedHashMap<>();
        profile.put("materialMode", opts.materialMode());
        profile.put("fewShot", fewShot);
        // 未启用样本时记 auto(未实际使用 A/B 套),便于前端区分「关闭」与「用了哪套」
        profile.put("fewShotSet", fewShot ? fewShotSet : WriteOptions.SET_AUTO);
        profile.put("stats", stats);
        return json.writeValueAsString(profile);
    }

    /** few-shot 是否注入:请求开关 && 全局开关(DeepProperties 缺省为开)。 */
    boolean fewShotEnabled(WriteOptions opts) {
        if (opts == null || !opts.fewShot()) return false;
        return deepProps == null || deepProps.isFewshotEnabled();
    }

    /**
     * 实际 few-shot 套:显式 A/B → 该套;auto → 按 {@code styleName|stylePrompt} 哈希在 A/B 间稳定轮换。
     * 同一风格稳定,不同风格尽量不同套(空风格按「深度」参与哈希)。
     */
    static String resolveFewShotSet(WriteOptions opts, String styleName, String stylePrompt) {
        if (opts != null && (WriteOptions.SET_A.equals(opts.fewShotSet())
                || WriteOptions.SET_B.equals(opts.fewShotSet()))) {
            return opts.fewShotSet();
        }
        String name = styleName == null || styleName.isBlank() ? "深度" : styleName;
        String prompt = stylePrompt == null ? "" : stylePrompt;
        return Math.floorMod((name + "|" + prompt).hashCode(), 2) == 0
                ? WriteOptions.SET_A : WriteOptions.SET_B;
    }

    /**
     * 10-27 P1a(R11):写作简报预览(只读,不落库)。与 {@link #write} 共用 {@link WriterBriefProjector},
     * 输入当前(可未保存)蓝图 + 写作选项,输出与写作同源的投影结构。
     */
    public Map<String, Object> previewWriterBrief(Long projectId, Long briefId,
                                                  String writingBlueprint, WriteOptions options) {
        ArticleBriefEntity b = requireBrief(projectId, briefId);
        String blueprint = writingBlueprint != null && !writingBlueprint.isBlank()
                ? writingBlueprint : b.getWritingBlueprint();
        if (blueprint == null || blueprint.isBlank()) {
            throw new IllegalArgumentException("写作蓝图尚未生成,无法预览写作简报");
        }
        ArticleProjectEntity p = null;
        try {
            p = projectMapper.selectById(projectId);
        } catch (Exception e) {
            log.warn("预览写作简报取项目快照失败 projectId={}: {}", projectId, e.getMessage());
        }
        WriteOptions opts = options == null ? WriteOptions.DEFAULT : options;
        WriterBriefProjector.WriterBrief brief = projector.project(
                blueprint, b.getFactSheet(), b.getTaskBrief(), opts,
                p == null ? null : p.getWordCountTarget());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("readerQuestion", brief.readerQuestion());
        out.put("thesis", brief.thesis());
        out.put("sections", brief.sections());
        out.put("stats", brief.stats());
        out.put("warnings", brief.warnings());
        Map<String, Object> fewShot = new LinkedHashMap<>();
        fewShot.put("enabled", fewShotEnabled(opts));
        // 预览无具体风格:auto 保持 auto,显式 A/B 原样返回(与档案的「实际套」区分)
        fewShot.put("set", opts.fewShotSet());
        out.put("fewShot", fewShot);
        return out;
    }

    /**
     * R5(09-27-tavily-extract-kind-hypotheses):按手册条目 kind 分组构造写作事实上下文。
     *
     * <p>条目带 {@code kind} 时分为「参数事实」(kind=param,可逐字引用数值)与「背景素材」
     * (kind=background,仅叙事、不得据此新增数值)两段;全无 kind(历史 fact_sheet)时
     * 退化为原平铺行为——逐字与旧实现一致(AC-05)。
     *
     * <p>逐条仍保留「证据:{snippet}」透传(09-26 R1 降级保真)。
     */
    private static StringBuilder buildFactContext(JsonNode entries, boolean anyKind) {
        StringBuilder out = new StringBuilder();
        if (!anyKind) {
            // 历史手册:平铺(与旧实现逐字等价,含末尾换行)
            for (JsonNode e : entries) out.append(factLine(e));
            return out;
        }
        StringBuilder params = new StringBuilder();
        StringBuilder backgrounds = new StringBuilder();
        for (JsonNode e : entries) {
            String kind = e.path("kind").asText("");
            if ("background".equals(kind)) backgrounds.append(factLine(e));
            else params.append(factLine(e));   // 缺 kind/param 兜底进参数组
        }
        out.append("【参数事实】(可逐字引用数值):\n");
        out.append(params.length() == 0 ? "- (无)\n" : params);
        out.append("【背景素材】(仅用于叙事,不得据此新增数值):\n");
        out.append(backgrounds.length() == 0 ? "- (无)\n" : backgrounds);
        return out;
    }

    /** 手册条目是否带 kind(任一条非空即视为带分类)。 */
    private static boolean hasKind(JsonNode entries) {
        for (JsonNode e : entries) {
            if (!e.path("kind").asText("").isBlank()) return true;
        }
        return false;
    }

    /** 单条手册条目行(参数事实/背景素材共用;保持旧平铺格式逐字一致)。 */
    private static String factLine(JsonNode e) {
        StringBuilder line = new StringBuilder();
        line.append("- ").append(e.path("key").asText());
        String v = e.path("value").asText("");
        if (!v.isBlank()) line.append(" = ").append(v);
        double c = e.path("confidence").asDouble(0);
        line.append("(置信 ").append(String.format("%.2f", c)).append(")");
        // R1(09-26):条目可带降级保留的原始 snippet 证据(背景/来龙去脉素材),写作阶段可见
        String snip = e.path("snippet").asText("");
        if (!snip.isBlank()) {
            line.append(" | 证据:").append(snip.length() > 200 ? snip.substring(0, 200) : snip);
        }
        line.append('\n');
        return line.toString();
    }

    // ==================== C4 写作按映射取用(10-03-writer-evidence-projection) ====================

    /** C4:解析写作蓝图 JSON;null/空白/解析失败/非对象 → null(降级整本手册注入,不崩)。 */
    private JsonNode parseBlueprint(String writingBlueprint) {
        if (writingBlueprint == null || writingBlueprint.isBlank()) return null;
        try {
            JsonNode n = json.readTree(writingBlueprint);
            return n != null && n.isObject() ? n : null;
        } catch (Exception e) {
            log.warn("写作蓝图解析失败,降级为整本手册注入: {}", e.getMessage());
            return null;
        }
    }

    /**
     * C4 投影模式:按 {@code argumentStructure} 逐节构造写作块。
     *
     * <p>每节仅注入该节 {@code evidenceMap.entryKeys}(可多个 evidence 项同 sectionId,合并去重)
     * 按 key 从 fact_sheet 取到的条目;kind 分组语义由 {@link #buildFactContext} 沿用。
     * {@code coverage=MISSING/PARTIAL} 的节追加显式指令:证据不足就不写/可跳过,禁止向读者交代缺口。
     * <p>10-27-ai-flavor-writing Addendum R9:{@code claim} 命中取证说明时经 {@link #writerClaim} 替换为中性指令,
     * heading/entryKeys/coverage 不变。
     */
    static String buildBlueprintSections(JsonNode blueprint, JsonNode entries, boolean hasKind) {
        StringBuilder out = new StringBuilder();
        String thesis = text(blueprint, "thesis");
        // 10-27-ai-flavor-writing R2:只留读者侧素材。不再注入 audienceAngle/「写作蓝图」字样;
        // 作者侧字段(role/narrativeIntent/argumentRelation)一律不下发(design D2)。
        out.append("全文主张:").append(thesis).append('\n');
        // 10-27-ai-flavor-writing R3:标题改写硬要求同时落在 user 块(不只靠 system 末尾硬约束),
        // 紧贴逐节素材,避免模型照抄 planner 的 AI 腔 heading。
        out.append("写作要求:小标题须自行改写成面向读者的具体表达,不得照抄「建议主题」,"
                + "不得使用「边界」「还缺哪些数据」「不确定」「行动清单」「三种预算」等元叙述标题。\n");
        // key → entry 投影索引(fact_sheet 内 key 稳定唯一,首见为准)
        Map<String, JsonNode> byKey = new LinkedHashMap<>();
        for (JsonNode e : entries) {
            String k = e.path("key").asText("");
            if (!k.isBlank()) byKey.putIfAbsent(k, e);
        }
        JsonNode evidenceMap = blueprint.path("evidenceMap");
        int idx = 0;
        for (JsonNode section : blueprint.path("argumentStructure")) {
            idx++;
            String sectionId = text(section, "sectionId");
            String heading = text(section, "heading");
            // 标题降级为「建议主题」,并明确要求写作期改写(不得照抄 planner 的 AI 腔 heading)
            out.append("\n第 ").append(idx).append(" 节(建议主题:")
                    .append(heading.isBlank() ? sectionId : heading)
                    .append(",需改写为面向读者的具体小标题,不得照抄)\n");
            appendKV(out, "本节要讲清", writerClaim(text(section, "claim")));
            // 收集该节 entryKeys(多 evidence 项同 sectionId 合并去重)与最差 coverage
            List<String> keys = new ArrayList<>();
            String coverage = null;
            for (JsonNode ev : evidenceMap) {
                if (!sectionId.equals(text(ev, "sectionId"))) continue;
                for (JsonNode k : ev.path("entryKeys")) {
                    String ks = k.asText();
                    if (!ks.isBlank() && !keys.contains(ks)) keys.add(ks);
                }
                coverage = worstCoverage(coverage, text(ev, "coverage"));
            }
            // 无 evidenceMap 项/无有效 key → 视为 MISSING(证据不足就不写/可跳过)
            if (coverage == null) coverage = "MISSING";
            // 仅取映射到的条目(蓝图未映射的 fact 条目一律不进本节)
            com.fasterxml.jackson.databind.node.ArrayNode matched =
                    com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.arrayNode();
            for (String k : keys) {
                JsonNode e = byKey.get(k);
                if (e != null) matched.add(e);
            }
            out.append("【本节可用证据】(数值唯一来源,所有数值必须逐字出自此处):\n");
            if (matched.isEmpty()) out.append("- (无)\n");
            else out.append(buildFactContext(matched, hasKind));
            if (!"COVERED".equals(coverage)) {
                out.append("【本节约束】").append(coverageInstruction(coverage)).append('\n');
            }
        }
        return out.toString();
    }

    /** coverage 取最差:MISSING &gt; PARTIAL &gt; COVERED;null 视为未给。 */
    static String worstCoverage(String a, String b) {
        int ra = coverageRank(a), rb = coverageRank(b);
        return rb > ra ? b : a;
    }

    private static int coverageRank(String c) {
        if ("MISSING".equals(c)) return 2;
        if ("PARTIAL".equals(c)) return 1;
        if ("COVERED".equals(c)) return 0;
        return -1;
    }

    /** 非 COVERED 节的显式指令(证据不足就不写/可跳过,禁止向读者交代缺口;design D3)。 */
    static String coverageInstruction(String coverage) {
        if ("PARTIAL".equals(coverage)) {
            return "本节只写有证据支撑的部分;未列出的内容不写,不得向读者解释缺口。";
        }
        return "本节证据不足:只写能定性说清的内容,不写数字;若没有可写内容,整节跳过,"
                + "不得用「资料未给出/待补齐/无法确认」凑节。";
    }

    /**
     * C4 数值回查白名单:投影模式 → 仅「被 evidenceMap.entryKeys 映射到的 fact_sheet 条目」子集
     * (构造 {@code {"entries":[...]}});降级模式 → 原 fact_sheet 原样返回。
     *
     * <p>这样蓝图未映射条目里的数值因不在允许集合而报 high(AC3);
     * {@link #verifyNumbers} 内部归一化/正则口径与 C7 零回归。
     */
    static String allowedFactSubset(JsonNode blueprint, boolean projection, String factSheet) {
        if (!projection || blueprint == null) return factSheet;
        Set<String> keys = new java.util.LinkedHashSet<>();
        for (JsonNode ev : blueprint.path("evidenceMap")) {
            for (JsonNode k : ev.path("entryKeys")) {
                String ks = k.asText();
                if (!ks.isBlank()) keys.add(ks);
            }
        }
        com.fasterxml.jackson.databind.node.ArrayNode allowed =
                com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.arrayNode();
        try {
            if (factSheet != null && !factSheet.isBlank()) {
                for (JsonNode e : new ObjectMapper().readTree(factSheet).path("entries")) {
                    if (keys.contains(e.path("key").asText(""))) allowed.add(e);
                }
            }
        } catch (Exception e) {
            // 手册畸形 → 允许集合为空(全部数值报 high),不阻断落库
        }
        com.fasterxml.jackson.databind.node.ObjectNode root =
                com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode();
        root.set("entries", allowed);
        return root.toString();
    }

    private static void appendKV(StringBuilder sb, String label, String value) {
        if (value != null && !value.isBlank()) sb.append("- ").append(label).append(':').append(value).append('\n');
    }

    private static String text(JsonNode node, String field) {
        return node.path(field).asText("").trim();
    }

    /**
     * 10-27-ai-flavor-writing Addendum R9(design D3b):claim 注入前过滤取证说明。
     * 命中 {@link #META_CLAIM} 时不下发原文(否则「目前能确认…只能给出判断规则/站不住脚」被照写进正文),
     * 改为中性写作指令;未命中原样返回。headings/entryKeys/coverage 均不经过此方法。
     */
    static String writerClaim(String claim) {
        if (claim == null || claim.isBlank()) return claim;
        return META_CLAIM.matcher(claim).find() ? META_CLAIM_FALLBACK : claim;
    }

    /**
     * S6 版本标题优先级:用户选定标题(裁剪 200) > 正文首个 H1 > 项目主题。
     * selected_title 非空时确定性采用,保证 version → preview → publish 全链路标题一致;
     * 为空时行为与旧 extractH1 回退语义完全一致。
     */
    private String resolveTitle(String selectedTitle, String contentMd, String topic) {
        if (selectedTitle != null && !selectedTitle.isBlank()) {
            String s = selectedTitle.trim();
            return s.length() > 200 ? s.substring(0, 200) : s;
        }
        return extractH1(topic, contentMd);
    }

    /**
     * 09-10-versions-page-fix:抽取 AI 正文首个 Markdown H1 作为版本 title。
     * 正则多行首匹配「# 标题」;缺失/空白回退 project.topic(由 {@link #write} 传入的项目快照,不重复查询)。
     */
    private String extractH1(String topic, String contentMd) {
        if (contentMd != null) {
            var m = Pattern.compile("(?m)^#\\s+(.+)$").matcher(contentMd);
            if (m.find()) {
                String h1 = m.group(1).trim();
                if (!h1.isBlank()) {
                    // title 列 VARCHAR(200),防御性截断(仿写链路 title 同列)
                    return h1.length() > 200 ? h1.substring(0, 200) : h1;
                }
            }
        }
        return topic;
    }

    /**
     * 09-10-versions-page-fix:按项目内已有版本数取下一版本标签(A/B/C…,同 VersionService 编号口径);
     * 超出 LABELS 长度回退 'A'。project 查询异常时不阻断生成,回退 'A'。
     */
    private String nextLabel(Long projectId) {
        int idx;
        try {
            idx = Math.toIntExact(versionMapper.selectCount(new QueryWrapper<ArticleVersionEntity>()
                    .eq("project_id", projectId)));
        } catch (Exception e) {
            log.warn("统计项目版本数失败 projectId={}: {}", projectId, e.getMessage());
            idx = 0;
        }
        return idx < LABELS.length() ? String.valueOf(LABELS.charAt(idx)) : "A";
    }

    /**
     * 抽取正文数值并比对手册。C7(10-02-c7-metaleak-numbers):收录判定由「子串 contains」
     * 改为「数值签名归一化集合比对」——复用 {@link ClaimSimilarity#numberValues} 的同一套归一口径
     * (去千分位/空白、万×10000/亿×1e8、{@link java.math.BigDecimal#stripTrailingZeros()})。
     *
     * <p>修复两类偏差:
     * <ul>
     *   <li>漏报:内容 {@code 1200}、手册仅 {@code 12000} → 旧子串 {@code contains("1200")} 命中
     *       {@code "12000"} 而漏报;归一后 {@code 1200 ∉ {12000}} → 报 high;</li>
     *   <li>误报:内容 {@code 200000}、手册 {@code 20万}(或内容 {@code 33.21%}、手册 {@code 33.21%})
     *       → 旧子串失配而误报;归一后两侧同签名 → 不报。</li>
     * </ul>
     *
     * <p>手册为 null/{@code {}}(无手册)→ {@code known} 为空 → 所有数值报 high(与既有语义一致);
     * 归一解析失败由 {@link ClaimSimilarity#numberValues} 内部回退原 token、绝不抛出。
     * unknown 保留原始 token 形态,供 {@code factRisks.claim} 文案原样引用。
     */
    List<String> verifyNumbers(String content, String factSheetJson) throws Exception {
        JsonNode sheet = json.readTree(factSheetJson == null ? "{}" : factSheetJson);
        // 手册全文数值签名集合(与 claim 归并链路同一套归一口径)
        Set<String> known = new HashSet<>(ClaimSimilarity.numberValues(sheet.toString()));
        List<String> unknown = new ArrayList<>();
        // 数值形态:C7 与 numberValues 口径对齐——
        //  1) 「N万/N亿」(含小数,数量级单位);2) 千分位整数「1,200,000」;3) ≥4 位纯数字(上限放开防截断);
        //  4) 小数/百分比;5) 带长度单位的数值;排除年份与孤立 0-9 单字符。
        // 注:千分位须在纯数字前匹配,否则 239,900 会被拆成 239/900 两个 token 漏判。
        var m = java.util.regex.Pattern.compile("\\d[\\d,\\.]*\\s*(?:万|亿)|\\d{1,3}(?:,\\d{3})+(?:\\.\\d+)?|\\d{4,}(?:\\.\\d+)?|\\d+\\.(?:\\d+)?%?|\\d+(?:\\.\\d+)?\\s*(?:km|kWh|kW|mm|L/100km|s)").matcher(content);
        while (m.find()) {
            String raw = m.group().trim();
            String num = raw.replaceAll("[ ,万]", "");
            if (num.length() < 2 || "0".equals(num)) continue;
            // C7:归一化签名比对(替代旧 haystack.contains 子串匹配,消除 1200⊂12000 漏报)
            String canon = canonicalNumber(raw);
            if (canon == null || !known.contains(canon)) {
                if (!unknown.contains(raw)) unknown.add(raw);
            }
        }
        return unknown;
    }

    /** 复用 {@link ClaimSimilarity} 归一口径:返回该 token 的首个数值签名;无数字→null。 */
    static String canonicalNumber(String raw) {
        List<String> v = ClaimSimilarity.numberValues(raw);
        return v.isEmpty() ? null : v.get(0);
    }
}
