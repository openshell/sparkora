package com.sparkora.web.controller;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.sparkora.common.R;
import com.sparkora.deep.service.BlueprintService;
import com.sparkora.deep.service.DeepResearchService;
import com.sparkora.deep.service.DeepWriterService;
import com.sparkora.deep.service.ResearchPlannerService;
import com.sparkora.domain.entity.ArticleBriefEntity;
import com.sparkora.mapper.ArticleBriefMapper;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 深度生成模式接口(S9):
 * POST /deep/plan              C2 基于 TaskBrief 生成纯事实研究计划
 * POST /deep/clarify/start    C1 意图澄清对话:启动会话
 * POST /deep/clarify/answer   C1 意图澄清对话:回答并推进
 * POST /deep/clarify/converge C1 意图澄清对话:强制收敛
 * POST /deep/clarify/abort    C1 意图澄清对话:中止
 * POST /deep/blueprint/confirm C3 写作蓝图人工评审门:确认解锁写作(可传编辑后蓝图)
 * POST /deep/run              ③④ 并行研究+事实手册(异步,前端轮询 /deep/status)
 * POST /deep/generate         ⑤⑥ 深度写作+数值回查(批量异步:落版本,前端轮询状态翻转;可带 writeOptions)
 * POST /deep/write-brief/preview  10-27 P1a 写作简报预览(只读,与写作共用投影器)
 * GET  /deep/write-options        10-27 P1a 写作选项元信息(前端初始化设置)
 * GET  /deep/status           断点/进度查询(研究计划/逐 agent 状态/手册摘要)
 */
@RestController
@RequestMapping("/api/projects/{projectId}/deep")
public class DeepController {

    private final DeepResearchService researchService;
    private final DeepWriterService writerService;
    private final ArticleBriefMapper briefMapper;
    /** 深度简报生成(手动重试 /deep/brief) */
    private final com.sparkora.service.BriefService briefService;
    private final com.sparkora.deep.tool.SearxngSearchTool searxngTool;
    private final com.sparkora.deep.tool.TavilySearchTool tavilyTool;
    /** Serper 搜索(10-04 A:toolHealth 增量展示 SERPER 就绪态)。 */
    private final com.sparkora.deep.tool.SerperSearchTool serperTool;
    private final com.sparkora.config.DeepProperties deepProps;
    /** 系统检索设置(09-15:toolHealth 反映真实 KB/WEB 运行时门控) */
    private final com.sparkora.service.SettingService settingService;
    /** C1 意图澄清对话(多轮) */
    private final com.sparkora.deep.service.ClarifyConversationService clarifyConversationService;
    /** C2 研究规划(基于 TaskBrief 产出纯事实 research_plan) */
    private final ResearchPlannerService researchPlannerService;
    /** C3 写作蓝图生成 + 人工评审门 */
    private final BlueprintService blueprintService;

    public DeepController(DeepResearchService researchService,
                          DeepWriterService writerService, ArticleBriefMapper briefMapper,
                          com.sparkora.service.BriefService briefService,
                          com.sparkora.deep.tool.SearxngSearchTool searxngTool,
                          com.sparkora.deep.tool.TavilySearchTool tavilyTool,
                          com.sparkora.deep.tool.SerperSearchTool serperTool,
                          com.sparkora.config.DeepProperties deepProps,
                          com.sparkora.service.SettingService settingService,
                          com.sparkora.deep.service.ClarifyConversationService clarifyConversationService,
                          ResearchPlannerService researchPlannerService,
                          BlueprintService blueprintService) {
        this.researchService = researchService;
        this.writerService = writerService;
        this.briefMapper = briefMapper;
        this.briefService = briefService;
        this.searxngTool = searxngTool;
        this.tavilyTool = tavilyTool;
        this.serperTool = serperTool;
        this.deepProps = deepProps;
        this.settingService = settingService;
        this.clarifyConversationService = clarifyConversationService;
        this.researchPlannerService = researchPlannerService;
        this.blueprintService = blueprintService;
    }

    // ==================== C2 研究规划(基于 TaskBrief;10-03-gen-cognitive-redesign) ====================

    /** C2 基于 TaskBrief 生成纯事实研究计划。body: {briefId}。 */
    @PostMapping("/plan")
    @PreAuthorize("hasAnyRole('ADMIN','EDITOR')")
    public R<ArticleBriefEntity> plan(@PathVariable Long projectId, @RequestBody Map<String, Object> body) {
        try {
            Long briefId = Long.valueOf(String.valueOf(body.get("briefId")));
            return R.ok(researchPlannerService.plan(projectId, briefId));
        } catch (IllegalArgumentException e) {
            return R.fail(400, e.getMessage());
        } catch (IllegalStateException e) {
            return R.fail(409, e.getMessage());
        } catch (Exception e) {
            return R.fail(500, "研究计划生成失败: " + e.getMessage());
        }
    }

    // ==================== C3 写作蓝图人工评审门(10-03-gen-cognitive-redesign) ====================

    /**
     * C3 人工确认写作蓝图，置 blueprint_status=CONFIRMED 解锁写作。
     * body: {briefId, writingBlueprint?}(writingBlueprint 可空;非空为人工编辑后的蓝图 JSON,可调整证据绑定)。
     */
    @PostMapping("/blueprint/confirm")
    @PreAuthorize("hasAnyRole('ADMIN','EDITOR')")
    public R<ArticleBriefEntity> blueprintConfirm(@PathVariable Long projectId, @RequestBody Map<String, Object> body) {
        try {
            Long briefId = Long.valueOf(String.valueOf(body.get("briefId")));
            String writingBlueprint = body.get("writingBlueprint") == null
                    ? null : String.valueOf(body.get("writingBlueprint"));
            return R.ok(blueprintService.confirm(projectId, briefId, writingBlueprint));
        } catch (IllegalArgumentException e) {
            return R.fail(400, e.getMessage());
        } catch (IllegalStateException e) {
            return R.fail(409, e.getMessage());
        } catch (Exception e) {
            return R.fail(500, "写作蓝图确认失败: " + e.getMessage());
        }
    }

    /** C1 启动多轮澄清会话:同步生成首题并落 ASKING 占位。body 可空。 */
    @PostMapping("/clarify/start")
    @PreAuthorize("hasAnyRole('ADMIN','EDITOR')")
    public R<Map<String, Object>> clarifyStart(@PathVariable Long projectId,
                                               @RequestBody(required = false) Map<String, Object> body) {
        try {
            return R.ok(clarifyConversationService.start(projectId));
        } catch (IllegalArgumentException e) {
            return R.fail(400, e.getMessage());
        } catch (IllegalStateException e) {
            return R.fail(409, e.getMessage());
        } catch (Exception e) {
            return R.fail(500, "澄清会话启动失败: " + e.getMessage());
        }
    }

    /** C1 回答当前问题并推进一轮。body: {briefId, questionId, answer}。 */
    @PostMapping("/clarify/answer")
    @PreAuthorize("hasAnyRole('ADMIN','EDITOR')")
    public R<Map<String, Object>> clarifyAnswerTurn(@PathVariable Long projectId,
                                                    @RequestBody Map<String, Object> body) {
        try {
            Long briefId = Long.valueOf(String.valueOf(body.get("briefId")));
            String questionId = body.get("questionId") == null ? null : String.valueOf(body.get("questionId"));
            String answer = body.get("answer") == null ? null : String.valueOf(body.get("answer"));
            return R.ok(clarifyConversationService.answer(projectId, briefId, questionId, answer));
        } catch (IllegalArgumentException e) {
            return R.fail(400, e.getMessage());
        } catch (IllegalStateException e) {
            return R.fail(409, e.getMessage());
        } catch (Exception e) {
            return R.fail(500, "澄清会话推进失败: " + e.getMessage());
        }
    }

    /** C1 强制收敛并产出 TaskBrief。body: {briefId}。 */
    @PostMapping("/clarify/converge")
    @PreAuthorize("hasAnyRole('ADMIN','EDITOR')")
    public R<Map<String, Object>> clarifyConverge(@PathVariable Long projectId,
                                                  @RequestBody Map<String, Object> body) {
        try {
            Long briefId = Long.valueOf(String.valueOf(body.get("briefId")));
            return R.ok(clarifyConversationService.converge(projectId, briefId));
        } catch (IllegalArgumentException e) {
            return R.fail(400, e.getMessage());
        } catch (IllegalStateException e) {
            return R.fail(409, e.getMessage());
        } catch (Exception e) {
            return R.fail(500, "澄清会话收敛失败: " + e.getMessage());
        }
    }

    /** C1 中止会话。body: {briefId}。 */
    @PostMapping("/clarify/abort")
    @PreAuthorize("hasAnyRole('ADMIN','EDITOR')")
    public R<Map<String, Object>> clarifyAbort(@PathVariable Long projectId,
                                               @RequestBody Map<String, Object> body) {
        try {
            Long briefId = Long.valueOf(String.valueOf(body.get("briefId")));
            return R.ok(clarifyConversationService.abort(projectId, briefId));
        } catch (IllegalArgumentException e) {
            return R.fail(400, e.getMessage());
        } catch (IllegalStateException e) {
            return R.fail(409, e.getMessage());
        } catch (Exception e) {
            return R.fail(500, "澄清会话中止失败: " + e.getMessage());
        }
    }

    /** ③④ 并行研究+事实手册(异步,立即返回;前端轮询 /deep/status)。body: {briefId}。 */
    @PostMapping("/run")
    @PreAuthorize("hasAnyRole('ADMIN','EDITOR')")
    public R<Map<String, Object>> run(@PathVariable Long projectId, @RequestBody Map<String, Object> body) {
        try {
            Long briefId = Long.valueOf(String.valueOf(body.get("briefId")));
            return R.ok(researchService.run(projectId, briefId));
        } catch (IllegalArgumentException e) {
            return R.fail(400, e.getMessage());
        } catch (IllegalStateException e) {
            // 运行互斥/计划未就绪:409
            return R.fail(409, e.getMessage());
        } catch (Exception e) {
            return R.fail(500, "研究执行失败: " + e.getMessage());
        }
    }

    /**
     * ⑤⑥ 深度写作+数值回查(09-27-gen-async 批量异步化):同步毫秒级返回占位标记,后台 @Async 逐风格生成;
     * 前端靠项目状态轮询(GENERATING_VERSIONS→VERSIONS_READY)翻转刷新。
     * body: {briefId, styleIds:[...]}(批量,首选);兼容单 styleId(数组化)与旧 stylePrompt/styleName(deprecated)。
     */
    @PostMapping("/generate")
    @PreAuthorize("hasAnyRole('ADMIN','EDITOR')")
    public R<Map<String, Object>> generate(@PathVariable Long projectId, @RequestBody Map<String, Object> body) {
        try {
            Long briefId = Long.valueOf(String.valueOf(body.get("briefId")));
            // 10-27 P1a(R11):可选生成选项(缺省 compact + fewShot + auto);非法值 → 400。
            com.sparkora.deep.service.WriteOptions options =
                    com.sparkora.deep.service.WriteOptions.fromMap(body.get("writeOptions"));
            List<Long> styleIds = parseStyleIds(body);
            if (!styleIds.isEmpty()) {
                return R.ok(writerService.startBatch(projectId, briefId, styleIds, options));
            }
            // deprecated:兼容旧前端(直接传风格画像字符串);新前端恒传 styleIds[]
            String stylePrompt = body.get("stylePrompt") == null ? "" : String.valueOf(body.get("stylePrompt"));
            String styleName = body.get("styleName") == null ? "" : String.valueOf(body.get("styleName"));
            return R.ok(writerService.startBatchLegacy(projectId, briefId, stylePrompt, styleName, options));
        } catch (IllegalArgumentException e) {
            return R.fail(400, e.getMessage());
        } catch (IllegalStateException e) {
            return R.fail(409, e.getMessage());
        } catch (Exception e) {
            return R.fail(500, "深度写作失败: " + e.getMessage());
        }
    }

    /** 解析批量风格 id:styleIds[] 优先;兼容单 styleId(包装为单元素列表);两者均缺省返回空列表。 */
    private static List<Long> parseStyleIds(Map<String, Object> body) {
        List<Long> ids = new ArrayList<>();
        Object arr = body.get("styleIds");
        if (arr instanceof List<?> list) {
            for (Object o : list) {
                if (o == null || String.valueOf(o).isBlank()) continue;
                ids.add(Long.valueOf(String.valueOf(o)));
            }
        } else if (arr != null && !String.valueOf(arr).isBlank()) {
            ids.add(Long.valueOf(String.valueOf(arr)));
        }
        if (ids.isEmpty()) {
            Object single = body.get("styleId");
            if (single != null && !String.valueOf(single).isBlank()) {
                ids.add(Long.valueOf(String.valueOf(single)));
            }
        }
        return ids;
    }

    // ==================== 10-27 P1a:写作简报预览 / 写作选项 ====================

    /**
     * 预览写作简报(只读,不落库):输入当前(可未保存)蓝图 + writeOptions,返回与写作同源的投影。
     * body: {briefId, writingBlueprint?, writeOptions?};ADMIN/EDITOR/VIEWER 均可读;错误 400/404。
     */
    @PostMapping("/write-brief/preview")
    @PreAuthorize("hasAnyRole('ADMIN','EDITOR','VIEWER')")
    public R<Map<String, Object>> previewWriterBrief(@PathVariable Long projectId,
                                                     @RequestBody Map<String, Object> body) {
        try {
            Long briefId = Long.valueOf(String.valueOf(body.get("briefId")));
            String writingBlueprint = body.get("writingBlueprint") == null
                    ? null : String.valueOf(body.get("writingBlueprint"));
            com.sparkora.deep.service.WriteOptions options =
                    com.sparkora.deep.service.WriteOptions.fromMap(body.get("writeOptions"));
            return R.ok(writerService.previewWriterBrief(projectId, briefId, writingBlueprint, options));
        } catch (IllegalArgumentException e) {
            return R.fail(400, e.getMessage());
        } catch (Exception e) {
            return R.fail(500, "写作简报预览失败: " + e.getMessage());
        }
    }

    /**
     * 写作选项元信息(前端初始化设置):默认值 / 可选素材密度 / 每节事实上限 / 全局样本开关 / 可选套。
     */
    @GetMapping("/write-options")
    @PreAuthorize("hasAnyRole('ADMIN','EDITOR','VIEWER')")
    public R<Map<String, Object>> writeOptions(@PathVariable Long projectId) {
        Map<String, Object> defaults = new LinkedHashMap<>();
        defaults.put("materialMode", com.sparkora.deep.service.WriteOptions.MODE_COMPACT);
        defaults.put("fewShot", true);
        defaults.put("fewShotSet", com.sparkora.deep.service.WriteOptions.SET_AUTO);
        Map<String, Object> caps = new LinkedHashMap<>();
        caps.put("compact", com.sparkora.deep.service.WriterBriefProjector.CAP_COMPACT);
        caps.put("standard", com.sparkora.deep.service.WriterBriefProjector.CAP_STANDARD);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("defaults", defaults);
        // legacy 仅作后端回滚入口,不在 UI 暴露
        out.put("materialModes", List.of(com.sparkora.deep.service.WriteOptions.MODE_COMPACT,
                com.sparkora.deep.service.WriteOptions.MODE_STANDARD));
        out.put("caps", caps);
        out.put("fewShotAvailable", deepProps.isFewshotEnabled());
        out.put("fewShotSets", List.of(com.sparkora.deep.service.WriteOptions.SET_AUTO,
                com.sparkora.deep.service.WriteOptions.SET_A, com.sparkora.deep.service.WriteOptions.SET_B));
        return R.ok(out);
    }

    /** 基于事实手册生成简报(手动重试入口;研究完成后后端也会自动触发一次)。body: {briefId}。 */
    @PostMapping("/brief")
    @PreAuthorize("hasAnyRole('ADMIN','EDITOR')")
    public R<ArticleBriefEntity> deepBrief(@PathVariable Long projectId, @RequestBody Map<String, Object> body) {
        try {
            Long briefId = Long.valueOf(String.valueOf(body.get("briefId")));
            return R.ok(briefService.generateFromFactSheet(projectId, briefId));
        } catch (IllegalArgumentException e) {
            return R.fail(400, e.getMessage());
        } catch (IllegalStateException e) {
            return R.fail(409, e.getMessage());
        } catch (Exception e) {
            return R.fail(500, e.getMessage());
        }
    }

    /** 进度/产物查询(前端轮询;含逐 agent 状态与手册摘要)。 */
    @GetMapping("/status")
    @PreAuthorize("hasAnyRole('ADMIN','EDITOR','VIEWER')")
    public R<Map<String, Object>> status(@PathVariable Long projectId,
                                         @RequestParam(required = false) Long briefId) {
        try {
            ArticleBriefEntity b = briefId != null ? briefMapper.selectById(briefId)
                    : briefMapper.selectOne(new QueryWrapper<ArticleBriefEntity>()
                        .eq("project_id", projectId).eq("gen_mode", "DEEP")
                        .orderByDesc("id").last("LIMIT 1"));
            if (b == null) return R.ok(Map.of("stage", "NONE"));
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("briefId", b.getId());
            out.put("genMode", b.getGenMode());
            out.put("stage", stageOf(b));
            out.put("planStatus", b.getPlanStatus());
            // 工具健康(09-15):状态码 OK|DISABLED|UNCONFIGURED|FAILED,如实反映设置门控与配置态
            boolean webAllowed = deepProps.isSearchWebEnabled() && settingService.isWebSearchEnabled();
            Map<String, String> toolHealth = new LinkedHashMap<>();
            toolHealth.put("KB", settingService.isKbEnabled() ? "OK" : "DISABLED");
            toolHealth.put("SEARXNG", webHealth(webAllowed, searxngTool.configured(), searxngTool.lastCallOk()));
            toolHealth.put("TAVILY", webHealth(webAllowed, tavilyTool.configured(), tavilyTool.lastCallOk()));
            // 10-04 A-A7:Serper 增量键(未配置 → UNCONFIGURED,与 Tavily 现状一致;不破坏既有三键)
            toolHealth.put("SERPER", webHealth(webAllowed, serperTool.configured(), serperTool.lastCallOk()));
            out.put("toolHealth", toolHealth);
            // 10-05-tavily-endpoint-priority T-R6(增量):Tavily 双端点可用性(relay/official)。
            // 独立键,不改 toolHealth 既有 String 值域(旧前端不读不报错)。
            Map<String, String> tavilyEndpoints = new LinkedHashMap<>();
            tavilyEndpoints.put("relay", webAllowed
                    ? (tavilyTool.relayConfigured() ? "OK" : "UNCONFIGURED") : "DISABLED");
            tavilyEndpoints.put("official", webAllowed
                    ? (tavilyTool.officialConfigured() ? "OK" : "UNCONFIGURED") : "DISABLED");
            out.put("tavilyEndpoints", tavilyEndpoints);
            // 外部搜索策略(09-25):增量暴露有效策略(运行时设置优先 > 部署级默认),不改既有三键值域
            var snap = researchService.resolveSnapshot(b.getId());
            out.put("webStrategy", snap.strategyLabel());
            out.put("webProviderOrder", snap.strategyRaw());
            // 10-02 R2:澄清阶段 AI 思考过程(reasoning)增量透出;非推理模型/历史数据为 null 时不出现该字段
            if (b.getResearchReasoning() != null) out.put("planReasoning", b.getResearchReasoning());
            if (b.getResearchPlan() != null) out.put("researchPlan", b.getResearchPlan());
            if (b.getClarifyQuestions() != null) out.put("questions", b.getClarifyQuestions());
            if (b.getClarifyAnswers() != null) out.put("answers", b.getClarifyAnswers());
            if (b.getResearchNotes() != null) out.put("agents", b.getResearchNotes());
            if (b.getFactSheet() != null) out.put("factSheet", b.getFactSheet());
            // C1:意图澄清会话增量透出(存在才出现,旧契约零回归)
            if (b.getClarifyStatus() != null) out.put("clarifyStatus", b.getClarifyStatus());
            if (b.getClarifySession() != null) out.put("clarifySession", b.getClarifySession());
            if (b.getTaskBrief() != null) out.put("taskBrief", b.getTaskBrief());
            // C3:写作蓝图 + 评审门态 + 质量信号增量透出(存在才出现,旧契约零回归)
            if (b.getWritingBlueprint() != null) out.put("writingBlueprint", b.getWritingBlueprint());
            if (b.getBlueprintStatus() != null) out.put("blueprintStatus", b.getBlueprintStatus());
            if (b.getBlueprintQuality() != null) out.put("blueprintQuality", b.getBlueprintQuality());
            return R.ok(out);
        } catch (Exception e) {
            return R.fail(500, e.getMessage());
        }
    }

    /** WEB 工具健康状态码:门控关闭 > 未配置 > 最近调用失败 > 正常。 */
    private static String webHealth(boolean allowed, boolean configured, boolean lastCallOk) {
        if (!allowed) return "DISABLED";
        if (!configured) return "UNCONFIGURED";
        return lastCallOk ? "OK" : "FAILED";
    }

    /**
     * 深度流程阶段判定(首个命中即返回)。10-03-gen-cognitive-redesign C5:纳入 C1/C3 新列,
     * 使「纯澄清」与「蓝图评审」brief 也有明确阶段(旧实现只认 planStatus/factSheet 等,二者返回 NONE)。
     *
     * <p>优先级:PLANNING &gt; BLUEPRINT_REVIEW &gt; ASKING &gt; CONVERGED(无计划) &gt;
     * RESEARCH_DONE &gt; RESEARCHING &gt; CLARIFIED &gt; CLARIFYING &gt; NONE。
     * BLUEPRINT_REVIEW 必须先于 RESEARCH_DONE:研究完成后 fact_sheet 仍在,蓝图已自动生成时应进评审态。
     */
    private String stageOf(ArticleBriefEntity b) {
        // 09-11:研究计划异步生成中(clarify 占位行)优先暴露,先于 questions 判定
        if ("PLANNING".equals(b.getPlanStatus())) return "PLANNING";
        // C3:写作蓝图已生成(自动/手动重试) → 评审门;须先于 RESEARCH_DONE(fact_sheet 同时存在)
        if (b.getWritingBlueprint() != null && !b.getWritingBlueprint().isBlank()) return "BLUEPRINT_REVIEW";
        // C1:多轮澄清进行中
        if ("ASKING".equals(b.getClarifyStatus())) return "ASKING";
        // C1:澄清已收敛但尚无研究计划 → 待「开始研究」
        if ("CONVERGED".equals(b.getClarifyStatus())
                && (b.getResearchPlan() == null || b.getResearchPlan().isBlank())) return "CONVERGED";
        if (b.getFactSheet() != null && !b.getFactSheet().isBlank()) return "RESEARCH_DONE";
        if (b.getResearchNotes() != null && !b.getResearchNotes().isBlank()) return "RESEARCHING";
        if (b.getClarifyAnswers() != null && !b.getClarifyAnswers().isBlank()) return "CLARIFIED";
        if (b.getClarifyQuestions() != null && !b.getClarifyQuestions().isBlank()) return "CLARIFYING";
        return "NONE";
    }
}