package com.sparkora.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Arrays;
import java.util.List;

/**
 * AI 模型配置（axonhub 统一入口）。对应 .env: AI_BASE_URL / AI_API_KEY / AI_MODEL / AI_IMAGE_MODEL(S) 等。
 */
@Data
@ConfigurationProperties(prefix = "sparkora.ai")
public class AiProperties {
    private String baseUrl = "https://axo.caiqz.cn";
    private String apiKey;
    private String model;
    /** 向量化模型(S6 车型知识库 RAG 用;实测 Qwen3-Embedding-8B,1024 维)。 */
    private String embeddingModel;
    /** 向量维度(09-27 知识域写入侧统一):embedList 返回值校验用,不符即抛 AiException;
     *  默认 1024 与现有 DDL 一致(不改变现状)。换模型须同步调大/调小该值与向量表 DDL。 */
    private int embeddingDim = 1024;
    private String imageModel;
    /** 逗号分隔的图片模型列表，按序轮询（图片模型不稳定）；为空时回退到 imageModel 单个。 */
    private String imageModels;
    private long timeoutMs = 120000;
    /** 全局兜底温度(C1 前所有链路统一用此值;保留以兼容旧配置与回退)。 */
    private double temperature = 0.7;

    // ==================== C1 任务级参数(design §3.2) ====================
    /** 结构化抽取类任务温度(Clarify/Brief/子代理/风格/参数清洗/车型匹配);默认 0.2(低温稳定 JSON)。 */
    private double temperatureStructured = 0.2;
    /** 正文创意类任务温度(深度写作);默认 0.7。 */
    private double temperatureProse = 0.7;
    /** 问答类任务温度;默认 0.5。 */
    private double temperatureQa = 0.5;

    /** 车型知识库 RAG:逐块相似度门槛,低于该值的检索块不注入 prompt(S6.1;默认 0.3,待按真实分数分布校准)。 */
    private double ragMinScore = 0.3;
    /** 车型知识库 RAG:整体置信度门槛,全部命中块的最高相似度低于该值时整体抛弃(S6.1;默认 0.5,须 >= ragMinScore,待校准)。 */
    private double ragRejectScore = 0.5;

    /** 通用知识库(KB)生成检索:单次注入通用域块数上限(S7;默认 4,与车型域配额独立互不挤占)。 */
    private int ragKbTopk = 4;
    /** 通用知识库(KB)总开关:关闭即回退 S6.2 纯车型域行为(异常时一键回滚点,S7)。 */
    private boolean ragKbEnabled = true;
    /** 统一检索锚点加权系数(S8):锚点车型(source=CAR 且 modelId∈anchor)块分数 × 该系数重排;默认 1.15。 */
    private double ragAnchorBoost = 1.15;

    /** 官方新闻域(NEWS)生成检索:单次注入新闻块数上限(C2;默认 4,与车型/KB 配额独立互不挤占;0=关闭 NEWS 注入)。 */
    private int ragNewsTopk = 4;

    /**
     * 通用信源(10-05-source-domain-retrieval E)生成检索:NEWS 域内 {@code sourceType=user-source} 的
     * 独立注入块数上限。默认 **0 = 关闭**——零回归:BYD 官方新闻走原 {@link #ragNewsTopk} 不受影响,
     * 用户采集源默认不注入;须显式开启灰度(design §10 Rollout)。
     */
    private int ragSourceTopk = 0;

    // ==================== A rerank(10-03-a-rerank,design §3.1) ====================
    /** LLM 重排总开关:false(默认)时 CarRagService 不调用 Reranker,检索行为与现状逐条一致(零回归)。 */
    private boolean ragRerankEnabled = false;
    /** 参与 LLM 重排的候选数上限(按原始相似度取前 N):控制 prompt token 与一次调用成本;默认 20。 */
    private int ragRerankTopN = 20;
    /**
     * LLM 重排单次超时预算(ms)。默认 10000(10s)——重排在生成同步链路上,是 best-effort 增强,
     * 超时即放弃并回退原序;刻意比 {@code AI_TIMEOUT_MS}(120s)更短,避免可选优化拖垮生成时延。
     */
    private long ragRerankTimeoutMs = 10000;

    /**
     * 问答事实路由开关(11-28-car-facts-p0):true=配置类问题(查值/对比/推荐)走结构化事实卡,
     * 叙述类仍走 RAG;false=完全回到改造前行为(一键回滚)。默认 true。
     */
    private boolean qaFactRouterEnabled = true;

    // ==================== 问答上下文预算（1M 上下文模型，2026-11-28） ====================
    /** 问答普通答案 max_tokens；默认 8192（原 2048 会因 reasoning/长表格被截断）。 */
    private int qaAnswerMaxTokens = 8192;
    /** 问答事实卡答案 max_tokens；默认 16384（对比题输出长，实测 16384 仍 < 4s 完成）。 */
    private int qaFactAnswerMaxTokens = 16384;
    /** 问答历史窗口条数；默认 40（原 12）。 */
    private int qaHistoryMessages = 40;
    /** 问答历史总字符上限；默认 100000（原 12000）。 */
    private int qaHistoryTotalMax = 100000;

    /** 图片语义检索相似度门槛（09-15 img-semantic-search）:低于该余弦相似度的图片命中被过滤;默认 0.3（对齐 AI_RAG_MIN_SCORE）。
     *  作用域仅**图库搜索**（{@code POST /api/images/search} 及问答语义配图等直接检索入口）;
     *  配图建议缺省门槛另见 {@link #illustrationMinScore}（10-11 img-suggest-threshold 解耦）。 */
    private double imageMinScore = 0.3;

    /**
     * 配图建议缺省相似度门槛（10-11 img-suggest-threshold）:{@code suggest} 未显式传 {@code minScore} 时使用。
     * 与图库搜索门槛 {@link #imageMinScore}（AI_IMAGE_MIN_SCORE=0.3）**解耦、独立校准**——
     * 10-11 评审结论:0.3 对「建议」场景偏宽松,弱相关候选出现在建议页会消耗用户信任;
     * 初定 0.4,真机校准结论留痕见 {@code docs/spec/image.md} §7.2。显式传参仍须在 [0,1]（越界 400）。
     */
    private double illustrationMinScore = 0.4;

    /** 配图建议锚点数上限（09-15 article-auto-illustrate）:单次建议最多取前 N 个可配图锚点,避免配图过密;默认 5。 */
    private int illustrationMaxAnchors = 5;
    /** 配图建议每锚点候选图数量（09-15 article-auto-illustrate）:逐锚点语义检索返回的候选条数;默认 3。 */
    private int illustrationTopN = 3;
    /** 配图建议生成总开关（09-15 article-auto-illustrate R6）:false 时 suggest 直接抛 IllegalArgumentException
     *  （控制器映射 400「配图建议功能已关闭」），不产生建议、不调 embedding。
     *  注意:关闭的是**建议的生成**,与「禁止自动写入正文」是两件事——本项关闭后系统仍不会自动写入,只是不再给建议。 */
    private boolean illustrationSuggestEnabled = true;

    /** 解析图片模型轮询列表：优先 imageModels，为空回退 imageModel。 */
    public List<String> imageModelList() {
        String raw = (imageModels != null && !imageModels.isBlank()) ? imageModels : imageModel;
        if (raw == null || raw.isBlank()) return List.of();
        return Arrays.stream(raw.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
    }
}
