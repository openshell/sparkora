package com.sparkora.deep.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sparkora.ai.AiClient;
import com.sparkora.domain.entity.ArticleBriefEntity;
import com.sparkora.domain.entity.ArticleProjectEntity;
import com.sparkora.domain.entity.ArticleVersionEntity;
import com.sparkora.domain.entity.StyleProfileEntity;
import com.sparkora.mapper.ArticleBriefMapper;
import com.sparkora.mapper.ArticleProjectMapper;
import com.sparkora.mapper.ArticleVersionMapper;
import com.sparkora.mapper.StyleProfileMapper;
import com.sparkora.service.ProjectStatusService;
import com.sparkora.service.SettingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * C4(10-03-writer-evidence-projection)「写作按映射取用」单测。
 *
 * <p>覆盖:
 * <ul>
 *   <li>投影模式:每节仅注入该节 evidenceMap.entryKeys 对应条目,未映射条目的 value/claim 不进 prompt;</li>
 *   <li>MISSING 节证据不足就不写/可跳过,禁止向读者交代缺口;</li>
 *   <li>评审门:startBatch 在蓝图缺失/REVIEWING → 409 且未 claim/未调 AI;CONFIRMED → 放行;</li>
 *   <li>白名单数值回查:蓝图未映射条目的数值进入正文 → version.factRisks 含 high。</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DeepWriterServiceProjectionTest {

    private static final Long PROJECT_ID = 1L;
    private static final Long BRIEF_ID = 2L;

    /** 三条目手册:价格/续航 为 param,战略布局 为 background;仅映射 价格 + 战略布局。 */
    private static final String FACT_SHEET = "{\"entries\":["
            + "{\"key\":\"价格\",\"value\":\"239900\",\"kind\":\"param\",\"confidence\":0.9},"
            + "{\"key\":\"续航\",\"value\":\"700km\",\"kind\":\"param\",\"confidence\":0.9},"
            + "{\"key\":\"战略布局\",\"value\":\"\",\"kind\":\"background\",\"confidence\":0.4}"
            + "]}";

    /** 蓝图:映射 价格(COVERED) + 战略布局(MISSING);续航未映射。 */
    private static final String BLUEPRINT = "{"
            + "\"thesis\":\"价格与战略\",\"audienceAngle\":\"购车者\","
            + "\"argumentStructure\":["
            + "{\"sectionId\":\"S1\",\"heading\":\"价格定位\",\"role\":\"ARGUMENT\",\"claim\":\"价格有竞争力\"},"
            + "{\"sectionId\":\"S2\",\"heading\":\"战略规划\",\"role\":\"CONTEXT\",\"claim\":\"战略布局清晰\"}"
            + "],"
            + "\"evidenceMap\":["
            + "{\"sectionId\":\"S1\",\"entryKeys\":[\"价格\"],\"coverage\":\"COVERED\"},"
            + "{\"sectionId\":\"S2\",\"entryKeys\":[\"战略布局\"],\"coverage\":\"MISSING\"}"
            + "]}";

    @Mock AiClient aiClient;
    @Mock ArticleBriefMapper briefMapper;
    @Mock ArticleVersionMapper versionMapper;
    @Mock ArticleProjectMapper projectMapper;
    @Mock SettingService settingService;
    @Mock StyleProfileMapper styleMapper;
    @Mock ProjectStatusService statusService;

    DeepWriterService service;

    @BeforeEach
    void setUp() {
        service = new DeepWriterService(aiClient, new ObjectMapper(), briefMapper, versionMapper,
                projectMapper, settingService, styleMapper, statusService);
        when(settingService.isKbEnabled()).thenReturn(true);
        when(aiClient.chat(anyString(), anyString(), anyInt()))
                .thenReturn(new AiClient.ChatResult("正文内容", "m", 10));
    }

    private ArticleBriefEntity brief() {
        ArticleBriefEntity b = new ArticleBriefEntity();
        b.setId(BRIEF_ID);
        b.setProjectId(PROJECT_ID);
        b.setGenMode("DEEP");
        b.setFactSheet(FACT_SHEET);
        b.setWritingBlueprint(BLUEPRINT);
        b.setBlueprintStatus("CONFIRMED");
        return b;
    }

    private ArticleProjectEntity project(String status) {
        ArticleProjectEntity p = new ArticleProjectEntity();
        p.setId(PROJECT_ID);
        p.setTopic("主题");
        p.setStatus(status);
        return p;
    }

    private StyleProfileEntity style(Long id, String name) {
        StyleProfileEntity s = new StyleProfileEntity();
        s.setId(id);
        s.setName(name);
        s.setToneGuidance("语气" + name);
        return s;
    }

    /** 捕获 write 发出的 user prompt(首次 4096 调用)。 */
    private String capturedUserPrompt() throws Exception {
        service.write(PROJECT_ID, BRIEF_ID, "", "深度");
        ArgumentCaptor<String> user = ArgumentCaptor.forClass(String.class);
        verify(aiClient).chat(anyString(), user.capture(), eq(4096));
        return user.getValue();
    }

    // ==================== 投影:按 entryKeys 取用 ====================

    @Test
    void 投影_仅注入映射条目_未映射条目不进prompt() throws Exception {
        when(briefMapper.selectById(BRIEF_ID)).thenReturn(brief());

        String prompt = capturedUserPrompt();

        // 映射条目(价格 param + 战略布局 background)进 prompt
        assertTrue(prompt.contains("价格 = 239900"), "映射条目「价格」应注入本节证据");
        assertTrue(prompt.contains("战略布局"), "映射条目「战略布局」应注入本节证据");
        // 未映射条目「续航 / 700km」一律不进 prompt
        assertFalse(prompt.contains("续航"), "未映射条目「续航」不得进 prompt");
        assertFalse(prompt.contains("700km"), "未映射条目的数值不得进 prompt");
        // 逐节块头 + 蓝图论点(10-27:标题降级为「建议主题」并要求写作期改写)
        assertFalse(prompt.contains("## "), "不得再以蓝图 heading 直接作小标题");
        assertTrue(prompt.contains("第 1 节(建议主题:价格定位,需改写为面向读者的具体小标题,不得照抄)"), "应含节建议主题块");
        assertTrue(prompt.contains("第 2 节(建议主题:战略规划,需改写为面向读者的具体小标题,不得照抄)"), "应含节建议主题块");
        assertTrue(prompt.contains("本节要讲清:价格有竞争力"), "应含本节论点");
    }

    /** 10-27-ai-flavor-writing R2:作者侧元数据一律不下发,只留「全文主张」与「本节要讲清」。 */
    @Test
    void 投影_不含作者侧元数据且标题要求改写() throws Exception {
        when(briefMapper.selectById(BRIEF_ID)).thenReturn(brief());

        String prompt = capturedUserPrompt();

        for (String leaked : new String[]{"本节角色", "叙述意图", "与全文关系", "读者切入", "写作蓝图"}) {
            assertFalse(prompt.contains(leaked), "不得注入作者侧元数据: " + leaked);
        }
        assertTrue(prompt.contains("全文主张:价格与战略"), "thesis 以「全文主张」注入");
        assertTrue(prompt.contains("需改写"), "应要求改写小标题");
        assertTrue(prompt.contains("不得照抄"), "应禁止照抄建议主题");
        assertTrue(prompt.contains("不得使用「边界」「还缺哪些数据」「不确定」「行动清单」「三种预算」等元叙述标题"),
                "user 块也应禁止元叙述标题");
    }

    @Test
    void 投影_MISSING节追加缺口禁写指令() throws Exception {
        when(briefMapper.selectById(BRIEF_ID)).thenReturn(brief());

        String prompt = capturedUserPrompt();

        assertTrue(prompt.contains("本节证据不足:只写能定性说清的内容,不写数字;若没有可写内容,整节跳过,"
                        + "不得用「资料未给出/待补齐/无法确认」凑节。"),
                "MISSING 节应出现「证据不足可跳过/不得凑节」指令");
        assertFalse(prompt.contains("定性陈述"), "不得再用「定性陈述」诱导缺口落正文");
        assertTrue(prompt.contains("整节跳过"), "应允许跳过纯缺口节");
    }

    /**
     * 10-27-ai-flavor-writing Addendum R9 / design D3b:claim 命中取证说明时不下发原文,
     * 替换为中性写作指令;正常 claim 仍原样注入(过滤只作用于 claim,不影响 heading/coverage)。
     */
    @Test
    void 投影_metaClaim被替换为中性指令() throws Exception {
        ArticleBriefEntity b = brief();
        b.setWritingBlueprint("{"
                + "\"thesis\":\"价格\","
                + "\"argumentStructure\":["
                + "{\"sectionId\":\"S1\",\"heading\":\"价格定位\",\"claim\":\"目前能确认价格的只有两种版本,只能给出判断规则\"},"
                + "{\"sectionId\":\"S2\",\"heading\":\"配置取舍\",\"claim\":\"高配更适合长途\"}"
                + "],"
                + "\"evidenceMap\":["
                + "{\"sectionId\":\"S1\",\"entryKeys\":[\"价格\"],\"coverage\":\"COVERED\"},"
                + "{\"sectionId\":\"S2\",\"entryKeys\":[\"续航\"],\"coverage\":\"COVERED\"}]}");
        when(briefMapper.selectById(BRIEF_ID)).thenReturn(b);

        String prompt = capturedUserPrompt();

        assertFalse(prompt.contains("目前能确认价格的只有"), "取证说明 claim 不得原样下发");
        assertFalse(prompt.contains("只能给出判断规则"), "取证说明 claim 不得原样下发");
        assertTrue(prompt.contains("- 本节要讲清:本节只写有证据支撑的判断;"
                        + "未覆盖的版本或参数不写,也不要解释为什么没写"),
                "命中 claim 应替换为中性写作指令");
        assertTrue(prompt.contains("- 本节要讲清:高配更适合长途"), "未命中的正常 claim 仍原样注入");
        // 过滤不作用于 heading:建议主题逐字保留
        assertTrue(prompt.contains("第 1 节(建议主题:价格定位"), "heading 不受 claim 过滤影响");
    }

    @Test
    void 投影_PARTIAL节只写有证据部分() throws Exception {
        ArticleBriefEntity b = brief();
        b.setWritingBlueprint("{"
                + "\"thesis\":\"价格\",\"audienceAngle\":\"购车者\","
                + "\"argumentStructure\":[{\"sectionId\":\"S1\",\"heading\":\"价格定位\",\"claim\":\"价格\"}],"
                + "\"evidenceMap\":[{\"sectionId\":\"S1\",\"entryKeys\":[\"价格\"],\"coverage\":\"PARTIAL\"}]}");
        when(briefMapper.selectById(BRIEF_ID)).thenReturn(b);

        String prompt = capturedUserPrompt();

        assertTrue(prompt.contains("本节只写有证据支撑的部分;未列出的内容不写,不得向读者解释缺口。"),
                "PARTIAL 节应出现「只写有证据部分/不得解释缺口」指令");
        assertTrue(prompt.contains("价格 = 239900"), "PARTIAL 节仍注入已映射条目");
    }

    /** 多 evidence 项同 sectionId:entryKeys 合并去重,重复 key 不得重复注入条目。 */
    @Test
    void 投影_同一节多evidence项_合并去重() throws Exception {
        ArticleBriefEntity b = brief();
        b.setWritingBlueprint("{"
                + "\"thesis\":\"价格\",\"audienceAngle\":\"购车者\","
                + "\"argumentStructure\":[{\"sectionId\":\"S1\",\"heading\":\"价格定位\",\"claim\":\"价格\"}],"
                + "\"evidenceMap\":["
                + "{\"sectionId\":\"S1\",\"entryKeys\":[\"价格\"],\"coverage\":\"COVERED\"},"
                + "{\"sectionId\":\"S1\",\"entryKeys\":[\"价格\",\"续航\"],\"coverage\":\"COVERED\"}"
                + "]}");
        when(briefMapper.selectById(BRIEF_ID)).thenReturn(b);

        String prompt = capturedUserPrompt();

        // 合并后 价格/续航 均进本节证据
        assertTrue(prompt.contains("价格 = 239900"), "合并后应含价格条目");
        assertTrue(prompt.contains("续航 = 700km"), "合并后应含续航条目");
        // 「价格」被两项重复引用,去重后只出现一次条目行
        assertEquals(1, count(prompt, "- 价格 = 239900"), "重复 entryKey 去重后条目只注入一次");
    }

    /** entryKeys 引用了 fact_sheet 不存在的 key → 该节无证据(不得注入其它条目)。 */
    @Test
    void 投影_key不匹配_该节无证据且不注入其它条目() throws Exception {
        ArticleBriefEntity b = brief();
        b.setWritingBlueprint("{"
                + "\"thesis\":\"价格\",\"audienceAngle\":\"购车者\","
                + "\"argumentStructure\":[{\"sectionId\":\"S1\",\"heading\":\"价格定位\",\"claim\":\"价格\"}],"
                + "\"evidenceMap\":[{\"sectionId\":\"S1\",\"entryKeys\":[\"不存在的key\"],\"coverage\":\"MISSING\"}]}");
        when(briefMapper.selectById(BRIEF_ID)).thenReturn(b);

        String prompt = capturedUserPrompt();

        assertTrue(prompt.contains("(无)"), "key 不匹配时本节证据应显示 (无)");
        assertFalse(prompt.contains("价格 = 239900"), "key 不匹配不得回退注入其它条目");
        assertFalse(prompt.contains("续航 = 700km"), "key 不匹配不得回退注入其它条目");
    }

    private static int count(String s, String sub) {
        int c = 0, i = 0;
        while ((i = s.indexOf(sub, i)) >= 0) { c++; i += sub.length(); }
        return c;
    }

    @Test
    void 投影_system含蓝图硬约束() throws Exception {
        when(briefMapper.selectById(BRIEF_ID)).thenReturn(brief());

        service.write(PROJECT_ID, BRIEF_ID, "", "深度");
        ArgumentCaptor<String> system = ArgumentCaptor.forClass(String.class);
        verify(aiClient).chat(system.capture(), anyString(), eq(4096));

        assertTrue(system.getValue().contains("蓝图未映射到本节的任何事实/数值不得出现"),
                "system 应含蓝图硬约束");
        assertTrue(system.getValue().contains("按顺序组织各节"), "system 应把结构所有权交回写作");
        assertTrue(system.getValue().contains("禁止「边界」「还缺哪些数据」「不确定」「行动清单」「三种预算」等元叙述标题"),
                "system 应禁止元叙述标题");
        assertTrue(system.getValue().contains("证据不足就不写,必要时整节跳过"), "system 应禁止缺口落正文");
    }

    /** 无蓝图(降级模式)→ 仍注入整本手册(不崩,回归原有行为)。 */
    @Test
    void 降级_无蓝图注入整本手册() throws Exception {
        ArticleBriefEntity b = brief();
        b.setWritingBlueprint(null);
        when(briefMapper.selectById(BRIEF_ID)).thenReturn(b);

        String prompt = capturedUserPrompt();

        assertTrue(prompt.contains("事实手册(数值唯一来源):"), "降级模式应注入整本手册");
        assertTrue(prompt.contains("价格 = 239900") && prompt.contains("续航 = 700km"),
                "降级模式应含整本手册条目");
    }

    /** argumentStructure 为空数组 → 降级模式(不崩)。 */
    @Test
    void 降级_蓝图结构为空注入整本手册() throws Exception {
        ArticleBriefEntity b = brief();
        b.setWritingBlueprint("{\"argumentStructure\":[],\"evidenceMap\":[]}");
        when(briefMapper.selectById(BRIEF_ID)).thenReturn(b);

        String prompt = capturedUserPrompt();

        assertTrue(prompt.contains("事实手册(数值唯一来源):"), "空 argumentStructure 应降级整本手册");
    }

    // ==================== 评审门(同步 startBatch) ====================

    @Test
    void 评审门_蓝图REVIEWING_抛409且未claim未调AI() {
        ArticleBriefEntity b = brief();
        b.setBlueprintStatus("REVIEWING");
        when(briefMapper.selectById(BRIEF_ID)).thenReturn(b);
        when(projectMapper.selectById(PROJECT_ID)).thenReturn(project("READY"));

        assertThrows(IllegalStateException.class,
                () -> service.startBatch(PROJECT_ID, BRIEF_ID, null));
        verify(statusService, never()).claimDeepVersionsGenerating(any(), any(), anyString());
        verify(aiClient, never()).chat(anyString(), anyString(), anyInt());
    }

    @Test
    void 评审门_蓝图缺失_抛409且未claim未调AI() {
        ArticleBriefEntity b = brief();
        b.setWritingBlueprint(null);
        b.setBlueprintStatus(null);
        when(briefMapper.selectById(BRIEF_ID)).thenReturn(b);
        when(projectMapper.selectById(PROJECT_ID)).thenReturn(project("READY"));

        assertThrows(IllegalStateException.class,
                () -> service.startBatch(PROJECT_ID, BRIEF_ID, null));
        verify(statusService, never()).claimDeepVersionsGenerating(any(), any(), anyString());
        verify(aiClient, never()).chat(anyString(), anyString(), anyInt());
    }

    @Test
    void 评审门_蓝图CONFIRMED_放行并生成() {
        when(briefMapper.selectById(BRIEF_ID)).thenReturn(brief());
        when(projectMapper.selectById(PROJECT_ID)).thenReturn(project("READY"));
        when(styleMapper.selectBatchIds(List.of(1L))).thenReturn(List.of(style(1L, "正式")));
        when(aiClient.chat(anyString(), anyString(), anyInt()))
                .thenReturn(new AiClient.ChatResult("正文内容", "m", 10));
        doAnswer(inv -> { ((ArticleVersionEntity) inv.getArgument(0)).setId(501L); return 1; })
                .when(versionMapper).insert(any(ArticleVersionEntity.class));

        service.startBatch(PROJECT_ID, BRIEF_ID, List.of(1L));

        verify(statusService).claimDeepVersionsGenerating(eq(PROJECT_ID), any(), eq("生成版本"));
        verify(versionMapper).insert(any(ArticleVersionEntity.class));
        verify(statusService).advanceVersionsReady(PROJECT_ID, 501L, null);
    }

    // ==================== 10-27 P1a:写作档案 ====================

    /** R11:投影模式下 writeProfile 落库含投影 stats 与实际 few-shot 套。 */
    @Test
    void 投影模式_writeProfile含stats与实际样本套() throws Exception {
        when(briefMapper.selectById(BRIEF_ID)).thenReturn(brief());

        service.write(PROJECT_ID, BRIEF_ID, "", "深度",
                new WriteOptions(WriteOptions.MODE_COMPACT, true, WriteOptions.SET_B));

        ArgumentCaptor<ArticleVersionEntity> v = ArgumentCaptor.forClass(ArticleVersionEntity.class);
        verify(versionMapper).insert(v.capture());
        String profile = v.getValue().getWriteProfile();
        assertTrue(profile.contains("\"materialMode\":\"compact\""), "记录素材密度");
        assertTrue(profile.contains("\"fewShotSet\":\"B\""), "记录实际样本套");
        assertTrue(profile.contains("\"sourceSections\":2"), "记录源节数");
        assertTrue(profile.contains("\"keptSections\":2"), "记录保留节数");
        assertTrue(profile.contains("\"perSectionCap\":6"), "记录每节上限");
    }

    // ==================== 白名单数值回查 ====================

    /** 越界数值:正文含未映射条目「续航 700km」的数字 → factRisks high;映射条目数字不报。 */
    @Test
    void 白名单_未映射条目数值被标high_映射条目不报() throws Exception {
        when(briefMapper.selectById(BRIEF_ID)).thenReturn(brief());
        when(aiClient.chat(anyString(), anyString(), anyInt())).thenReturn(new AiClient.ChatResult(
                "售价239900元，续航达到700km。", "m", 10));

        service.write(PROJECT_ID, BRIEF_ID, "", "深度");

        ArgumentCaptor<ArticleVersionEntity> v = ArgumentCaptor.forClass(ArticleVersionEntity.class);
        verify(versionMapper).insert(v.capture());
        String risks = v.getValue().getFactRisks();
        assertTrue(risks.contains("700km"), "未映射条目的数值应被标 high: " + risks);
        assertTrue(risks.contains("high"), "风险级别应为 high");
        assertFalse(risks.contains("239900"), "映射条目(价格)的数值不得误报");
    }
}
