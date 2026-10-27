package com.sparkora.service;

import com.sparkora.domain.entity.ArticleProjectEntity;
import com.sparkora.mapper.ArticleProjectMapper;
import com.sparkora.web.dto.BydPreviewRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/** 王朝小程序草稿预览：与推送同源编译、只读、渠道门禁。 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class BydDynastyPreviewServiceTest {

    @Mock ArticleProjectMapper projectMapper;

    private BydDynastyPreviewService service;

    @BeforeEach
    void setUp() {
        service = new BydDynastyPreviewService(projectMapper);
        when(projectMapper.selectById(1L)).thenReturn(project());
    }

    @Test
    void 预览按正文顺序映射文本图片视频且标题同步清洗() {
        String markdown = """
                # 第一段

                **粗体** 和 [链接](https://example.com/docs)

                ![插图](sparkora-byd-media:image_01)

                尾段

                ![视频](sparkora-byd-video:video-01)

                ![历史图](https://images.example.com/legacy.jpg)
                """;

        Map<String, Object> result = service.preview(1L,
                new BydPreviewRequest("**粗体** [链接](https://example.com/a) 标题", markdown));

        assertEquals("粗体 链接 标题", result.get("title"));
        List<Map<String, Object>> blocks = blocks(result);
        assertEquals(List.of("text", "image", "text", "video", "image"),
                blocks.stream().map(block -> block.get("type")).toList());
        Map<String, Object> image = blocks.get(1);
        assertEquals("image_01", image.get("mediaId"));
        assertFalse(image.containsKey("url"));
        Map<String, Object> video = blocks.get(3);
        assertEquals("video-01", video.get("mediaId"));
        Map<String, Object> legacy = blocks.get(4);
        assertEquals("https://images.example.com/legacy.jpg", legacy.get("url"));
        assertFalse(legacy.containsKey("mediaId"));
        assertTrue(String.valueOf(blocks.get(0).get("text")).contains("第一段"));
        assertTrue(String.valueOf(blocks.get(0).get("text")).contains("粗体"));
        assertFalse(String.valueOf(blocks.get(0).get("text")).contains("https://"));
    }

    @Test
    void 空标题回退无标题空正文返回空blocks() {
        Map<String, Object> empty = service.preview(1L, new BydPreviewRequest("", ""));

        assertEquals("无标题", empty.get("title"));
        assertTrue(blocks(empty).isEmpty());

        Map<String, Object> nullRequest = service.preview(1L, null);
        assertEquals("无标题", nullRequest.get("title"));
        assertTrue(blocks(nullRequest).isEmpty());

        Map<String, Object> markdownOnly = service.preview(1L,
                new BydPreviewRequest("** **", "正文"));
        assertEquals("无标题", markdownOnly.get("title"));
    }

    @Test
    void 公众号token和损坏媒体地址抛出中文异常() {
        IllegalArgumentException gzhToken = assertThrows(IllegalArgumentException.class,
                () -> service.preview(1L, new BydPreviewRequest("标题", "![](sparkora-img:abc)")));
        assertTrue(gzhToken.getMessage().contains("公众号暂存图片"));

        IllegalArgumentException malformed = assertThrows(IllegalArgumentException.class,
                () -> service.preview(1L, new BydPreviewRequest("标题", "![](sparkora-byd-media:abc!)")));
        assertTrue(malformed.getMessage().contains("媒体标识无效"));
    }

    @Test
    void gzh项目和不存在项目均拒绝且不读取版本或媒体() {
        ArticleProjectEntity gzh = project();
        gzh.setChannel("gzh");
        when(projectMapper.selectById(2L)).thenReturn(gzh);

        IllegalArgumentException channel = assertThrows(IllegalArgumentException.class,
                () -> service.preview(2L, new BydPreviewRequest("标题", "正文")));
        assertTrue(channel.getMessage().contains("仅比亚迪王朝小程序项目"));

        IllegalArgumentException missing = assertThrows(IllegalArgumentException.class,
                () -> service.preview(99L, new BydPreviewRequest("标题", "正文")));
        assertTrue(missing.getMessage().contains("项目不存在"));
    }

    @Test
    void 预览只读取项目记录不产生任何写入() {
        Map<String, Object> result = service.preview(1L, new BydPreviewRequest("标题", "正文"));

        assertEquals("标题", result.get("title"));
        verify(projectMapper, times(1)).selectById(1L);
        verifyNoMoreInteractions(projectMapper);
    }

    private ArticleProjectEntity project() {
        ArticleProjectEntity p = new ArticleProjectEntity();
        p.setId(1L);
        p.setChannel("byd_miniapp");
        return p;
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> blocks(Map<String, Object> result) {
        return (List<Map<String, Object>>) result.get("blocks");
    }
}
