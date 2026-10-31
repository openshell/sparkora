package com.sparkora.web.controller;

import com.sparkora.config.DeepProperties;
import com.sparkora.deep.search.WebProviderOrder;
import com.sparkora.deep.search.WebSearchSnapshot;
import com.sparkora.deep.service.BlueprintService;
import com.sparkora.deep.service.DeepResearchService;
import com.sparkora.deep.service.DeepWriterService;
import com.sparkora.deep.service.WriteOptions;
import com.sparkora.deep.service.ResearchPlannerService;
import com.sparkora.deep.tool.SearxngSearchTool;
import com.sparkora.deep.tool.SerperSearchTool;
import com.sparkora.deep.tool.TavilySearchTool;
import com.sparkora.domain.entity.ArticleBriefEntity;
import com.sparkora.mapper.ArticleBriefMapper;
import com.sparkora.service.BriefService;
import com.sparkora.service.SettingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DeepController HTTP 契约测试(09-25-brief-web-search AC-12/AC-13):
 * /run 前置/互斥错误码(400/409)+ /status 增量策略字段;既有 toolHealth 三键兼容。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DeepControllerContractTest {

    @Mock DeepResearchService researchService;
    @Mock DeepWriterService writerService;
    @Mock ArticleBriefMapper briefMapper;
    @Mock BriefService briefService;
    @Mock SearxngSearchTool searxngTool;
    @Mock TavilySearchTool tavilyTool;
    @Mock SerperSearchTool serperTool;
    @Mock SettingService settingService;
    @Mock com.sparkora.deep.service.ClarifyConversationService clarifyConversationService;
    @Mock ResearchPlannerService researchPlannerService;
    @Mock BlueprintService blueprintService;

    private MockMvc mvc;
    private DeepProperties props;

    @BeforeEach
    void setUp() {
        props = new DeepProperties();
        DeepController controller = new DeepController(researchService, writerService,
                briefMapper, briefService, searxngTool, tavilyTool, serperTool,
                props, settingService, clarifyConversationService, researchPlannerService, blueprintService);
        mvc = MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new ApiExceptionHandler()).build();
    }

    // ==================== C2 研究规划接口 ====================

    @Test
    void plan_成功_委托ResearchPlanner并返回brief() throws Exception {
        ArticleBriefEntity b = new ArticleBriefEntity();
        b.setId(9L);
        b.setProjectId(3L);
        b.setPlanStatus("READY");
        b.setResearchPlan("{\"keyQuestions\":[\"价格?\"]}");
        when(researchPlannerService.plan(3L, 9L)).thenReturn(b);

        mvc.perform(post("/api/projects/3/deep/plan").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"briefId\":9}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.id").value(9))
                .andExpect(jsonPath("$.data.planStatus").value("READY"));
    }

    @Test
    void plan_意图澄清未完成_409() throws Exception {
        when(researchPlannerService.plan(3L, 9L)).thenThrow(new IllegalStateException("意图澄清尚未完成"));

        mvc.perform(post("/api/projects/3/deep/plan").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"briefId\":9}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(409))
                .andExpect(jsonPath("$.msg").value("意图澄清尚未完成"));
    }

    @Test
    void plan_brief不存在_400() throws Exception {
        when(researchPlannerService.plan(3L, 9L)).thenThrow(new IllegalArgumentException("brief 不存在"));

        mvc.perform(post("/api/projects/3/deep/plan").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"briefId\":9}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    void run_服务抛参数错误_400() throws Exception {
        when(researchService.run(eq(3L), eq(9L))).thenThrow(new IllegalArgumentException("brief 不属于该项目"));
        mvc.perform(post("/api/projects/3/deep/run").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"briefId\":9}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.msg").value("brief 不属于该项目"));
    }

    @Test
    void run_重复触发_409() throws Exception {
        when(researchService.run(any(), any())).thenThrow(new IllegalStateException("该 brief 正在研究中，请勿重复触发"));
        mvc.perform(post("/api/projects/3/deep/run").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"briefId\":9}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(409));
    }

    @Test
    void run_成功_返回策略增量字段() throws Exception {
        when(researchService.run(eq(3L),
                eq(9L))).thenReturn(Map.of("briefId", 9L, "agents", 2, "started", true,
                "strategy", "TAVILY_FIRST", "webProviderOrder", "TAVILY,SEARXNG"));
        mvc.perform(post("/api/projects/3/deep/run").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"briefId\":9}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.strategy").value("TAVILY_FIRST"));
    }

    @Test
    void status_既有toolHealth三键_兼容且新增策略字段() throws Exception {
        ArticleBriefEntity b = new ArticleBriefEntity();
        b.setId(9L);
        b.setProjectId(3L);
        b.setGenMode("DEEP");
        b.setResearchNotes("[{\"agentId\":1,\"status\":\"DONE\"}]");
        when(briefMapper.selectById(9L)).thenReturn(b);
        when(settingService.isKbEnabled()).thenReturn(false);
        when(settingService.isWebSearchEnabled()).thenReturn(true);
        when(tavilyTool.configured()).thenReturn(true);
        when(tavilyTool.lastCallOk()).thenReturn(true);
        when(searxngTool.configured()).thenReturn(true);
        when(searxngTool.lastCallOk()).thenReturn(true);
        when(researchService.resolveSnapshot(9L))
                .thenReturn(WebSearchSnapshot.of(WebProviderOrder.defaults(), true, 9L, 5));

        mvc.perform(get("/api/projects/3/deep/status").param("briefId", "9"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.toolHealth.KB").value("DISABLED"))
                .andExpect(jsonPath("$.data.toolHealth.SEARXNG").value("OK"))
                .andExpect(jsonPath("$.data.toolHealth.TAVILY").value("OK"))   // 三键值域兼容
                .andExpect(jsonPath("$.data.webStrategy").value("TAVILY_FIRST"));   // AC-10 增量
    }

    /** 10-02:research_reasoning 非空 → status 增量透出 planReasoning;缺失不出现该字段(旧契约)。 */
    @Test
    void status_思考过程_增量透出planReasoning() throws Exception {
        ArticleBriefEntity b = new ArticleBriefEntity();
        b.setId(9L);
        b.setProjectId(3L);
        b.setGenMode("DEEP");
        b.setResearchReasoning("推理:先分析销量再结论");
        when(briefMapper.selectById(9L)).thenReturn(b);
        when(researchService.resolveSnapshot(9L))
                .thenReturn(WebSearchSnapshot.of(WebProviderOrder.defaults(), false, 9L, 0));

        mvc.perform(get("/api/projects/3/deep/status").param("briefId", "9"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.planReasoning").value("推理:先分析销量再结论"));

        // 无 reasoning(历史/非推理模型)→ 字段不出现
        ArticleBriefEntity b2 = new ArticleBriefEntity();
        b2.setId(10L);
        b2.setGenMode("DEEP");
        when(briefMapper.selectById(10L)).thenReturn(b2);
        when(researchService.resolveSnapshot(10L))
                .thenReturn(WebSearchSnapshot.of(WebProviderOrder.defaults(), false, 10L, 0));
        mvc.perform(get("/api/projects/3/deep/status").param("briefId", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.planReasoning").doesNotExist());
    }

    @Test
    void status_开关关闭_工具健康DISABLED() throws Exception {
        ArticleBriefEntity b = new ArticleBriefEntity();
        b.setId(9L);
        b.setGenMode("DEEP");
        when(briefMapper.selectById(9L)).thenReturn(b);
        props.setSearchWebEnabled(false);
        when(settingService.isWebSearchEnabled()).thenReturn(true);
        when(researchService.resolveSnapshot(9L))
                .thenReturn(WebSearchSnapshot.of(WebProviderOrder.defaults(), false, 9L, 0));

        mvc.perform(get("/api/projects/3/deep/status").param("briefId", "9"))
                .andExpect(jsonPath("$.data.toolHealth.SEARXNG").value("DISABLED"))
                .andExpect(jsonPath("$.data.toolHealth.TAVILY").value("DISABLED"));
        verify(tavilyTool, never()).search(any(), org.mockito.ArgumentMatchers.anyInt());
    }

    // ==================== 09-27-gen-async: /deep/generate 批量异步契约 ====================

    @Test
    void generate_批量styleIds_委托startBatch并返回占位标记() throws Exception {
        when(writerService.startBatch(eq(3L), eq(9L), eq(java.util.List.of(1L, 2L)), any(WriteOptions.class)))
                .thenReturn(Map.of("status", "GENERATING_VERSIONS", "styleCount", 2));

        mvc.perform(post("/api/projects/3/deep/generate").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"briefId\":9,\"styleIds\":[1,2]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.status").value("GENERATING_VERSIONS"))
                .andExpect(jsonPath("$.data.styleCount").value(2));

        verify(writerService, never()).startBatchLegacy(any(), any(), any(), any());
    }

    @Test
    void generate_单styleId兼容_数组化委托() throws Exception {
        when(writerService.startBatch(eq(3L), eq(9L), eq(java.util.List.of(5L)), any(WriteOptions.class)))
                .thenReturn(Map.of("status", "GENERATING_VERSIONS", "styleCount", 1));

        mvc.perform(post("/api/projects/3/deep/generate").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"briefId\":9,\"styleId\":5}"))
                .andExpect(jsonPath("$.code").value(0));
        verify(writerService).startBatch(eq(3L), eq(9L), eq(java.util.List.of(5L)), any(WriteOptions.class));
    }

    @Test
    void generate_旧stylePrompt兼容_走legacy入口() throws Exception {
        when(writerService.startBatchLegacy(eq(3L), eq(9L), eq("语气活泼"), eq("活泼"), any(WriteOptions.class)))
                .thenReturn(Map.of("status", "GENERATING_VERSIONS", "styleCount", 1));

        mvc.perform(post("/api/projects/3/deep/generate").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"briefId\":9,\"stylePrompt\":\"语气活泼\",\"styleName\":\"活泼\"}"))
                .andExpect(jsonPath("$.code").value(0));
        verify(writerService).startBatchLegacy(eq(3L), eq(9L), eq("语气活泼"), eq("活泼"), any(WriteOptions.class));
    }

    @Test
    void generate_重复触发_409() throws Exception {
        when(writerService.startBatch(any(), any(), any(), any(WriteOptions.class)))
                .thenThrow(new IllegalStateException("该项目正在生成中，请稍候（刷新页面可查看进度）"));

        mvc.perform(post("/api/projects/3/deep/generate").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"briefId\":9,\"styleIds\":[1]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(409));
    }

    @Test
    void generate_风格查无_400() throws Exception {
        when(writerService.startBatch(any(), any(), any(), any(WriteOptions.class)))
                .thenThrow(new IllegalArgumentException("风格不存在或已删除"));

        mvc.perform(post("/api/projects/3/deep/generate").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"briefId\":9,\"styleIds\":[99]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.msg").value("风格不存在或已删除"));
    }

    @Test
    void generate_未预期异常_500() throws Exception {
        when(writerService.startBatch(any(), any(), any(), any(WriteOptions.class)))
                .thenThrow(new RuntimeException("下游炸了"));

        mvc.perform(post("/api/projects/3/deep/generate").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"briefId\":9,\"styleIds\":[1]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(500));
    }

    // ==================== C1 意图澄清对话接口 ====================

    @Test
    void clarifyStart_成功_返回首题() throws Exception {
        when(clarifyConversationService.start(3L))
                .thenReturn(Map.of("briefId", 9L, "stage", "ASKING", "question", Map.of("id", "purpose")));

        mvc.perform(post("/api/projects/3/deep/clarify/start").contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.briefId").value(9))
                .andExpect(jsonPath("$.data.stage").value("ASKING"));
    }

    @Test
    void clarifyStart_并发冲突_409() throws Exception {
        when(clarifyConversationService.start(3L)).thenThrow(new IllegalStateException("已有进行中的意图澄清会话"));

        mvc.perform(post("/api/projects/3/deep/clarify/start").contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(409));
    }

    @Test
    void clarifyAnswer_收敛_返回TaskBrief() throws Exception {
        when(clarifyConversationService.answer(eq(3L), eq(9L), eq("tone"), eq("专业理性")))
                .thenReturn(Map.of("briefId", 9L, "converged", true, "taskBrief", Map.of("purpose", "目的")));

        mvc.perform(post("/api/projects/3/deep/clarify/answer").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"briefId\":9,\"questionId\":\"tone\",\"answer\":\"专业理性\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.converged").value(true))
                .andExpect(jsonPath("$.data.taskBrief.purpose").value("目的"));
    }

    @Test
    void clarifyAnswer_状态冲突_409() throws Exception {
        when(clarifyConversationService.answer(any(), any(), any(), any()))
                .thenThrow(new IllegalStateException("会话状态为「CONVERGED」，无法继续回答"));

        mvc.perform(post("/api/projects/3/deep/clarify/answer").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"briefId\":9,\"questionId\":\"tone\",\"answer\":\"x\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(409));
    }

    @Test
    void clarifyConverge_brief不存在_400() throws Exception {
        when(clarifyConversationService.converge(3L, 9L)).thenThrow(new IllegalArgumentException("brief 不存在"));

        mvc.perform(post("/api/projects/3/deep/clarify/converge").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"briefId\":9}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    void status_意图澄清增量字段_透出() throws Exception {
        ArticleBriefEntity b = new ArticleBriefEntity();
        b.setId(9L);
        b.setGenMode("DEEP");
        b.setClarifyStatus("ASKING");
        b.setClarifySession("{\"status\":\"ASKING\"}");
        b.setTaskBrief("{\"purpose\":{}}");
        when(briefMapper.selectById(9L)).thenReturn(b);
        when(researchService.resolveSnapshot(9L))
                .thenReturn(WebSearchSnapshot.of(WebProviderOrder.defaults(), false, 9L, 0));

        mvc.perform(get("/api/projects/3/deep/status").param("briefId", "9"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.clarifyStatus").value("ASKING"))
                .andExpect(jsonPath("$.data.clarifySession").exists())
                .andExpect(jsonPath("$.data.taskBrief").exists());
    }

    // ==================== C3 写作蓝图人工评审门 ====================

    @Test
    void blueprintConfirm_成功_置CONFIRMED() throws Exception {
        ArticleBriefEntity b = new ArticleBriefEntity();
        b.setId(9L);
        b.setProjectId(3L);
        b.setBlueprintStatus("CONFIRMED");
        when(blueprintService.confirm(eq(3L), eq(9L), any())).thenReturn(b);

        mvc.perform(post("/api/projects/3/deep/blueprint/confirm").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"briefId\":9}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.blueprintStatus").value("CONFIRMED"));
    }

    @Test
    void blueprintConfirm_无蓝图_409() throws Exception {
        when(blueprintService.confirm(eq(3L), eq(9L), any()))
                .thenThrow(new IllegalStateException("写作蓝图尚未生成，无法确认"));

        mvc.perform(post("/api/projects/3/deep/blueprint/confirm").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"briefId\":9}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(409));
    }

    @Test
    void blueprintConfirm_brief不存在_400() throws Exception {
        when(blueprintService.confirm(eq(3L), eq(9L), any()))
                .thenThrow(new IllegalArgumentException("brief 不存在"));

        mvc.perform(post("/api/projects/3/deep/blueprint/confirm").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"briefId\":9}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));
    }

    /** 10-04 A-A7:toolHealth 增量含 SERPER;未配置 → UNCONFIGURED,既有三键不破坏。 */
    @Test
    void status_toolHealth含SERPER_未配置为UNCONFIGURED() throws Exception {
        ArticleBriefEntity b = new ArticleBriefEntity();
        b.setId(9L);
        b.setProjectId(3L);
        b.setGenMode("DEEP");
        when(briefMapper.selectById(9L)).thenReturn(b);
        when(settingService.isKbEnabled()).thenReturn(true);
        when(settingService.isWebSearchEnabled()).thenReturn(true);
        when(tavilyTool.configured()).thenReturn(true);
        when(tavilyTool.lastCallOk()).thenReturn(true);
        when(searxngTool.configured()).thenReturn(false);   // SearxNG 未配置
        when(searxngTool.lastCallOk()).thenReturn(true);
        when(serperTool.configured()).thenReturn(false);     // Serper 未配置
        when(serperTool.lastCallOk()).thenReturn(true);
        when(researchService.resolveSnapshot(9L))
                .thenReturn(WebSearchSnapshot.of(WebProviderOrder.defaults(), true, 9L, 5));

        mvc.perform(get("/api/projects/3/deep/status").param("briefId", "9"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.toolHealth.SERPER").value("UNCONFIGURED"))
                .andExpect(jsonPath("$.data.toolHealth.TAVILY").value("OK"))
                .andExpect(jsonPath("$.data.toolHealth.SEARXNG").value("UNCONFIGURED"))
                .andExpect(jsonPath("$.data.toolHealth.KB").value("OK"));
    }

    @Test
    void status_写作蓝图增量字段_透出() throws Exception {
        ArticleBriefEntity b = new ArticleBriefEntity();
        b.setId(9L);
        b.setGenMode("DEEP");
        b.setWritingBlueprint("{\"thesis\":\"中心论点\"}");
        b.setBlueprintStatus("REVIEWING");
        b.setBlueprintQuality("{\"argumentDensity\":3}");
        when(briefMapper.selectById(9L)).thenReturn(b);
        when(researchService.resolveSnapshot(9L))
                .thenReturn(WebSearchSnapshot.of(WebProviderOrder.defaults(), false, 9L, 0));

        mvc.perform(get("/api/projects/3/deep/status").param("briefId", "9"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.writingBlueprint").exists())
                .andExpect(jsonPath("$.data.blueprintStatus").value("REVIEWING"))
                .andExpect(jsonPath("$.data.blueprintQuality").exists());

        // 无蓝图（历史/未生成）→ 字段不出现
        ArticleBriefEntity b2 = new ArticleBriefEntity();
        b2.setId(10L);
        b2.setGenMode("DEEP");
        when(briefMapper.selectById(10L)).thenReturn(b2);
        when(researchService.resolveSnapshot(10L))
                .thenReturn(WebSearchSnapshot.of(WebProviderOrder.defaults(), false, 10L, 0));
        mvc.perform(get("/api/projects/3/deep/status").param("briefId", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.writingBlueprint").doesNotExist())
                .andExpect(jsonPath("$.data.blueprintStatus").doesNotExist());
    }

    // ==================== C5 认知阶段 stageOf 契约 ====================

    /** 纯澄清进行中:clarify_status=ASKING(无 plan/无 factSheet)→ stage=ASKING。 */
    @Test
    void status_stage_澄清进行中_ASKING() throws Exception {
        ArticleBriefEntity b = new ArticleBriefEntity();
        b.setId(9L);
        b.setGenMode("DEEP");
        b.setClarifyStatus("ASKING");
        when(briefMapper.selectById(9L)).thenReturn(b);
        when(researchService.resolveSnapshot(9L))
                .thenReturn(WebSearchSnapshot.of(WebProviderOrder.defaults(), false, 9L, 0));

        mvc.perform(get("/api/projects/3/deep/status").param("briefId", "9"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.stage").value("ASKING"));
    }

    /** 澄清已收敛但尚未生成研究计划 → stage=CONVERGED。 */
    @Test
    void status_stage_澄清收敛无计划_CONVERGED() throws Exception {
        ArticleBriefEntity b = new ArticleBriefEntity();
        b.setId(9L);
        b.setGenMode("DEEP");
        b.setClarifyStatus("CONVERGED");
        when(briefMapper.selectById(9L)).thenReturn(b);
        when(researchService.resolveSnapshot(9L))
                .thenReturn(WebSearchSnapshot.of(WebProviderOrder.defaults(), false, 9L, 0));

        mvc.perform(get("/api/projects/3/deep/status").param("briefId", "9"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.stage").value("CONVERGED"));
    }

    /** 写作蓝图已生成(同时 factSheet 也在)→ stage=BLUEPRINT_REVIEW,须先于 RESEARCH_DONE。 */
    @Test
    void status_stage_蓝图已生成_BLUEPRINT_REVIEW() throws Exception {
        ArticleBriefEntity b = new ArticleBriefEntity();
        b.setId(9L);
        b.setGenMode("DEEP");
        b.setClarifyStatus("CONVERGED");
        b.setFactSheet("{\"entries\":[]}");
        b.setWritingBlueprint("{\"thesis\":\"中心论点\"}");
        when(briefMapper.selectById(9L)).thenReturn(b);
        when(researchService.resolveSnapshot(9L))
                .thenReturn(WebSearchSnapshot.of(WebProviderOrder.defaults(), false, 9L, 0));

        mvc.perform(get("/api/projects/3/deep/status").param("briefId", "9"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.stage").value("BLUEPRINT_REVIEW"));
    }

    // ==================== 10-27 P1a:写作选项 / 简报预览 ====================

    @Test
    void generate_带writeOptions_透传选项() throws Exception {
        when(writerService.startBatch(eq(3L), eq(9L), eq(java.util.List.of(1L)), any(WriteOptions.class)))
                .thenReturn(Map.of("status", "GENERATING_VERSIONS", "styleCount", 1));

        mvc.perform(post("/api/projects/3/deep/generate").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"briefId\":9,\"styleIds\":[1],"
                                + "\"writeOptions\":{\"materialMode\":\"standard\",\"fewShot\":false,\"fewShotSet\":\"B\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        ArgumentCaptor<WriteOptions> opts = ArgumentCaptor.forClass(WriteOptions.class);
        verify(writerService).startBatch(eq(3L), eq(9L), eq(java.util.List.of(1L)), opts.capture());
        assertEquals("standard", opts.getValue().materialMode());
        assertEquals(false, opts.getValue().fewShot());
        assertEquals("B", opts.getValue().fewShotSet());
    }

    @Test
    void generate_非法writeOptions_400且不调服务() throws Exception {
        mvc.perform(post("/api/projects/3/deep/generate").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"briefId\":9,\"styleIds\":[1],\"writeOptions\":{\"materialMode\":\"dense\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));

        verify(writerService, never()).startBatch(any(), any(), any(), any(WriteOptions.class));
    }

    @Test
    void preview_成功_返回投影stats与fewShot() throws Exception {
        when(writerService.previewWriterBrief(eq(3L), eq(9L), any(), any(WriteOptions.class)))
                .thenReturn(Map.of(
                        "thesis", "中心论点",
                        "sections", java.util.List.of(),
                        "stats", Map.of("keptSections", 2, "perSectionCap", 10),
                        "warnings", java.util.List.of(),
                        "fewShot", Map.of("enabled", true, "set", "auto")));

        mvc.perform(post("/api/projects/3/deep/write-brief/preview").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"briefId\":9,\"writeOptions\":{\"materialMode\":\"standard\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.stats.keptSections").value(2))
                .andExpect(jsonPath("$.data.stats.perSectionCap").value(10))
                .andExpect(jsonPath("$.data.fewShot.set").value("auto"));

        ArgumentCaptor<WriteOptions> opts = ArgumentCaptor.forClass(WriteOptions.class);
        verify(writerService).previewWriterBrief(eq(3L), eq(9L), any(), opts.capture());
        assertEquals("standard", opts.getValue().materialMode());
    }

    @Test
    void preview_服务抛参数错误_400() throws Exception {
        when(writerService.previewWriterBrief(any(), any(), any(), any(WriteOptions.class)))
                .thenThrow(new IllegalArgumentException("写作蓝图尚未生成,无法预览写作简报"));

        mvc.perform(post("/api/projects/3/deep/write-brief/preview").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"briefId\":9}"))
                .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    void writeOptions_返回默认值与上限() throws Exception {
        mvc.perform(get("/api/projects/3/deep/write-options"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.defaults.materialMode").value("compact"))
                .andExpect(jsonPath("$.data.defaults.fewShot").value(true))
                .andExpect(jsonPath("$.data.defaults.fewShotSet").value("auto"))
                .andExpect(jsonPath("$.data.caps.compact").value(6))
                .andExpect(jsonPath("$.data.caps.standard").value(10))
                .andExpect(jsonPath("$.data.fewShotAvailable").value(true))
                .andExpect(jsonPath("$.data.fewShotSets[0]").value("auto"));
    }
}
