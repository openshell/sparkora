package com.sparkora.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sparkora.ai.AiClient;
import com.sparkora.car.service.CarRagService;
import com.sparkora.domain.entity.ArticleProjectEntity;
import com.sparkora.domain.entity.ArticleVersionEntity;
import com.sparkora.mapper.ArticleBriefMapper;
import com.sparkora.mapper.ArticleProjectMapper;
import com.sparkora.mapper.ArticleVersionMapper;
import com.sparkora.mapper.StyleProfileMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 11-07-byd-title-length-limit：编辑步保存标题按渠道分流。
 *
 * <p>小程序渠道 5-25 字（trim + Unicode code point）；公众号保持空串清除 + 200 字上限。</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class VersionServiceUpdateTitleTest {

    @Mock ArticleProjectMapper projectMapper;
    @Mock ArticleBriefMapper briefMapper;
    @Mock ArticleVersionMapper versionMapper;
    @Mock StyleProfileMapper styleMapper;
    @Mock AiClient aiClient;
    @Mock CarRagService ragService;
    @Mock ArticleProjectCarService carService;
    @Mock ImitationService imitationService;
    @Mock ProjectStatusService statusService;

    private VersionService service;

    @BeforeEach
    void setUp() {
        service = new VersionService(projectMapper, briefMapper, versionMapper, styleMapper,
                aiClient, ragService, carService, new ObjectMapper(), imitationService, statusService);
    }

    @Test
    void 小程序四字标题_抛中文异常且不更新版本() {
        when(projectMapper.selectById(1L)).thenReturn(project("byd_miniapp"));
        when(versionMapper.selectById(2L)).thenReturn(version(1L));

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> service.updateTitle(1L, 2L, "新车提车"));

        assertEquals("标题需为 5-25 字", ex.getMessage());
        verify(versionMapper, never()).updateById(any(ArticleVersionEntity.class));
    }

    @Test
    void 小程序五字标题_保存strip后的值() {
        when(projectMapper.selectById(1L)).thenReturn(project("byd_miniapp"));
        when(versionMapper.selectById(2L)).thenReturn(version(1L));

        service.updateTitle(1L, 2L, "  新车提车记  ");

        ArgumentCaptor<ArticleVersionEntity> captor = ArgumentCaptor.forClass(ArticleVersionEntity.class);
        verify(versionMapper).updateById(captor.capture());
        assertEquals("新车提车记", captor.getValue().getTitle());
    }

    @Test
    void 小程序五emoji标题按五字通过() {
        when(projectMapper.selectById(1L)).thenReturn(project("byd_miniapp"));
        when(versionMapper.selectById(2L)).thenReturn(version(1L));

        service.updateTitle(1L, 2L, "🚗🚗🚗🚗🚗");

        ArgumentCaptor<ArticleVersionEntity> captor = ArgumentCaptor.forClass(ArticleVersionEntity.class);
        verify(versionMapper).updateById(captor.capture());
        assertEquals("🚗🚗🚗🚗🚗", captor.getValue().getTitle());
    }

    @Test
    void 小程序二十六字标题_抛中文异常且不更新版本() {
        when(projectMapper.selectById(1L)).thenReturn(project("byd_miniapp"));
        when(versionMapper.selectById(2L)).thenReturn(version(1L));

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> service.updateTitle(1L, 2L, "新车提车记新车提车记新车提车记新车提车记新车提车记新"));

        assertEquals("标题需为 5-25 字", ex.getMessage());
        verify(versionMapper, never()).updateById(any(ArticleVersionEntity.class));
    }

    @Test
    void 微信公众号空标题_清除为null() {
        when(projectMapper.selectById(1L)).thenReturn(project("gzh"));
        when(versionMapper.selectById(2L)).thenReturn(version(1L));

        service.updateTitle(1L, 2L, "   ");

        ArgumentCaptor<ArticleVersionEntity> captor = ArgumentCaptor.forClass(ArticleVersionEntity.class);
        verify(versionMapper).updateById(captor.capture());
        assertNull(captor.getValue().getTitle());
    }

    @Test
    void 公众号二十六字标题_按200字上限正常保存() {
        when(projectMapper.selectById(1L)).thenReturn(project("gzh"));
        when(versionMapper.selectById(2L)).thenReturn(version(1L));
        String title = "新车提车记新车提车记新车提车记新车提车记新车提车记新";

        service.updateTitle(1L, 2L, title);

        ArgumentCaptor<ArticleVersionEntity> captor = ArgumentCaptor.forClass(ArticleVersionEntity.class);
        verify(versionMapper).updateById(captor.capture());
        assertEquals(title, captor.getValue().getTitle());
    }

    @Test
    void 版本不属于当前项目_仍报版本错误() {
        when(projectMapper.selectById(1L)).thenReturn(project("byd_miniapp"));
        when(versionMapper.selectById(2L)).thenReturn(version(9L));

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> service.updateTitle(1L, 2L, "新车提车记"));

        assertEquals("版本不存在或不属于该项目", ex.getMessage());
        verify(versionMapper, never()).updateById(any(ArticleVersionEntity.class));
    }

    private static ArticleProjectEntity project(String channel) {
        ArticleProjectEntity p = new ArticleProjectEntity();
        p.setId(1L);
        p.setChannel(channel);
        return p;
    }

    private static ArticleVersionEntity version(Long projectId) {
        ArticleVersionEntity v = new ArticleVersionEntity();
        v.setId(2L);
        v.setProjectId(projectId);
        v.setTitle("原标题");
        return v;
    }
}
