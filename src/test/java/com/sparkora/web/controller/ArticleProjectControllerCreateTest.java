package com.sparkora.web.controller;

import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.sparkora.car.service.CarModelMatcherService;
import com.sparkora.common.R;
import com.sparkora.domain.dto.ProjectRequest;
import com.sparkora.domain.entity.ArticleProjectEntity;
import com.sparkora.domain.entity.ArticleVersionEntity;
import com.sparkora.mapper.ArticleProjectMapper;
import com.sparkora.mapper.ArticleVersionMapper;
import com.sparkora.security.CurrentUser;
import com.sparkora.security.SecurityUtil;
import com.sparkora.service.ArticleProjectCarService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.access.prepost.PreAuthorize;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * 11-04-byd-project-name-title：小程序创建项目必填项目名，并写入初始空草稿版本标题。
 *
 * <p>纯 Mockito 直接调用控制器，不启动 Spring；静态 mock {@link SecurityUtil#require()}
 * 提供当前用户。</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ArticleProjectControllerCreateTest {

    @Mock ArticleProjectMapper projectMapper;
    @Mock ArticleVersionMapper versionMapper;
    @Mock ArticleProjectCarService carService;
    @Mock CarModelMatcherService matcherService;

    private ArticleProjectController controller;

    @BeforeEach
    void setUp() {
        controller = new ArticleProjectController(projectMapper, versionMapper, carService, matcherService);
        // 项目/版本自增 id 由 insert 回填，模拟 MyBatis-Plus 自增主键行为。
        doAnswer(inv -> {
            ArticleProjectEntity p = inv.getArgument(0);
            p.setId(42L);
            return 1;
        }).when(projectMapper).insert(any(ArticleProjectEntity.class));
        doAnswer(inv -> {
            ArticleVersionEntity v = inv.getArgument(0);
            v.setId(77L);
            return 1;
        }).when(versionMapper).insert(any(ArticleVersionEntity.class));
    }

    private static ProjectRequest req(String channel, String topic) {
        ProjectRequest r = new ProjectRequest();
        r.setChannel(channel);
        r.setTopic(topic);
        return r;
    }

    // ==================== byd_miniapp 空项目名 ====================

    @Test
    void 小程序创建_空项目名_400且不插入项目与版本() {
        R<Long> res = controller.create(req("byd_miniapp", null));
        assertEquals(400, res.getCode());
        assertEquals("项目名不能为空", res.getMsg());
        verify(projectMapper, never()).insert(any(ArticleProjectEntity.class));
        verify(versionMapper, never()).insert(any(ArticleVersionEntity.class));
    }

    @Test
    void 小程序创建_纯空白项目名_400且不插入项目与版本() {
        // "\u3000" 全角空格 / "\u2003" 全角空格(EM SPACE):trim() 不处理,必须按纯空白拒绝。
        for (String blank : new String[]{"", "   ", "\n\t", "\u3000\u3000", "\u2003"}) {
            R<Long> res = controller.create(req("byd_miniapp", blank));
            assertEquals(400, res.getCode(), "topic=[" + blank + "]");
            assertEquals("项目名不能为空", res.getMsg());
        }
        verify(projectMapper, never()).insert(any(ArticleProjectEntity.class));
        verify(versionMapper, never()).insert(any(ArticleVersionEntity.class));
    }

    @Test
    void 小程序创建_项目名首尾全角空白也去除() {
        try (MockedStatic<SecurityUtil> ignored = mockSecurity()) {
            R<Long> res = controller.create(req("byd_miniapp", "\u3000新车提车记\u3000"));

            assertEquals(0, res.getCode());
            ArgumentCaptor<ArticleProjectEntity> projectCaptor = ArgumentCaptor.forClass(ArticleProjectEntity.class);
            verify(projectMapper).insert(projectCaptor.capture());
            assertEquals("新车提车记", projectCaptor.getValue().getTopic());

            ArgumentCaptor<ArticleVersionEntity> versionCaptor = ArgumentCaptor.forClass(ArticleVersionEntity.class);
            verify(versionMapper).insert(versionCaptor.capture());
            assertEquals("新车提车记", versionCaptor.getValue().getTitle());
        }
    }

    // ==================== byd_miniapp 项目名 5-25 字 ====================

    @Test
    void 小程序创建_四字项目名_400且不插入项目与版本() {
        R<Long> res = controller.create(req("byd_miniapp", "新车提车"));
        assertEquals(400, res.getCode());
        assertEquals("项目名需为 5-25 字", res.getMsg());
        verify(projectMapper, never()).insert(any(ArticleProjectEntity.class));
        verify(versionMapper, never()).insert(any(ArticleVersionEntity.class));
    }

    @Test
    void 小程序创建_五字项目名_成功() {
        try (MockedStatic<SecurityUtil> ignored = mockSecurity()) {
            R<Long> res = controller.create(req("byd_miniapp", "  新车提车记  "));

            assertEquals(0, res.getCode());
            ArgumentCaptor<ArticleVersionEntity> versionCaptor = ArgumentCaptor.forClass(ArticleVersionEntity.class);
            verify(versionMapper).insert(versionCaptor.capture());
            assertEquals("新车提车记", versionCaptor.getValue().getTitle());
        }
    }

    @Test
    void 小程序创建_二十五字项目名_成功() {
        try (MockedStatic<SecurityUtil> ignored = mockSecurity()) {
            String name = "新车提车记新车提车记新车提车记新车提车记新车提车记";
            R<Long> res = controller.create(req("byd_miniapp", name));

            assertEquals(0, res.getCode());
            ArgumentCaptor<ArticleVersionEntity> versionCaptor = ArgumentCaptor.forClass(ArticleVersionEntity.class);
            verify(versionMapper).insert(versionCaptor.capture());
            assertEquals(name, versionCaptor.getValue().getTitle());
        }
    }

    @Test
    void 小程序创建_二十六字项目名_400且不插入项目与版本() {
        R<Long> res = controller.create(req("byd_miniapp", "新车提车记新车提车记新车提车记新车提车记新车提车记新"));
        assertEquals(400, res.getCode());
        assertEquals("项目名需为 5-25 字", res.getMsg());
        verify(projectMapper, never()).insert(any(ArticleProjectEntity.class));
        verify(versionMapper, never()).insert(any(ArticleVersionEntity.class));
    }

    @Test
    void 小程序创建_五个emoji项目名按五字通过() {
        try (MockedStatic<SecurityUtil> ignored = mockSecurity()) {
            String emoji = "🚗🚗🚗🚗🚗";
            R<Long> res = controller.create(req("byd_miniapp", emoji));

            assertEquals(0, res.getCode());
            ArgumentCaptor<ArticleVersionEntity> versionCaptor = ArgumentCaptor.forClass(ArticleVersionEntity.class);
            verify(versionMapper).insert(versionCaptor.capture());
            assertEquals(emoji, versionCaptor.getValue().getTitle());
        }
    }

    // ==================== byd_miniapp 合法项目名 ====================

    @Test
    void 小程序创建_项目名去空白_同时写入项目topic与初始版本标题() {
        try (MockedStatic<SecurityUtil> ignored = mockSecurity()) {
            R<Long> res = controller.create(req("byd_miniapp", "  新车提车记  "));

            assertEquals(0, res.getCode());
            assertEquals(42L, res.getData());

            ArgumentCaptor<ArticleProjectEntity> projectCaptor = ArgumentCaptor.forClass(ArticleProjectEntity.class);
            verify(projectMapper).insert(projectCaptor.capture());
            ArticleProjectEntity project = projectCaptor.getValue();
            assertEquals("新车提车记", project.getTopic());
            assertEquals("byd_miniapp", project.getChannel());

            ArgumentCaptor<ArticleVersionEntity> versionCaptor = ArgumentCaptor.forClass(ArticleVersionEntity.class);
            verify(versionMapper).insert(versionCaptor.capture());
            ArticleVersionEntity version = versionCaptor.getValue();
            assertEquals("新车提车记", version.getTitle());
            assertEquals("", version.getContentMd());
            assertEquals(0, version.getWordCount());
            assertEquals(42L, version.getProjectId());

            @SuppressWarnings("unchecked")
            ArgumentCaptor<UpdateWrapper<ArticleProjectEntity>> wrapperCaptor =
                    ArgumentCaptor.forClass(UpdateWrapper.class);
            verify(projectMapper).update(any(), wrapperCaptor.capture());
            assertNotNull(wrapperCaptor.getValue().getSqlSet());
            assertTrue(wrapperCaptor.getValue().getSqlSet().contains("current_version_id"),
                    wrapperCaptor.getValue().getSqlSet());
        }
    }

    // ==================== gzh 回归 ====================

    @Test
    void 公众号创建_空主题_仍400主题不能为空() {
        for (String blank : new String[]{null, "", "   "}) {
            R<Long> res = controller.create(req("gzh", blank));
            assertEquals(400, res.getCode(), "topic=[" + blank + "]");
            assertEquals("主题不能为空", res.getMsg());
        }
        verify(projectMapper, never()).insert(any(ArticleProjectEntity.class));
        verify(versionMapper, never()).insert(any(ArticleVersionEntity.class));
    }

    // ==================== 角色守卫声明 ====================

    @Test
    void 创建端点_ADMIN与EDITOR_不放行VIEWER() throws Exception {
        Method m = ArticleProjectController.class.getMethod("create", ProjectRequest.class);
        PreAuthorize p = m.getAnnotation(PreAuthorize.class);
        assertNotNull(p, "create 必须带 @PreAuthorize");
        assertTrue(p.value().contains("ADMIN") && p.value().contains("EDITOR"), p.value());
        assertTrue(!p.value().contains("VIEWER"), p.value());
    }

    private static MockedStatic<SecurityUtil> mockSecurity() {
        MockedStatic<SecurityUtil> mocked = org.mockito.Mockito.mockStatic(SecurityUtil.class);
        mocked.when(SecurityUtil::require).thenReturn(new CurrentUser(1L, "tester", "EDITOR"));
        return mocked;
    }
}
