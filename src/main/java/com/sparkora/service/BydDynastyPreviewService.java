package com.sparkora.service;

import com.sparkora.domain.entity.ArticleProjectEntity;
import com.sparkora.mapper.ArticleProjectMapper;
import com.sparkora.web.dto.BydPreviewRequest;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 王朝小程序草稿预览：只读地把正文编译结果映射给前端。
 *
 * <p>预览与推送同源——直接复用 {@link BydDynastyPlainTextRenderer#compile(String)}，
 * 不复制 Markdown 解析规则。该服务不写库、不延长媒体有效期、不创建任务，
 * 编译失败（公众号 token、损坏媒体地址等）原样抛出，由控制器转中文 400。</p>
 */
@Service
public class BydDynastyPreviewService {

    private static final String CHANNEL_BYD_MINIAPP = "byd_miniapp";

    private final ArticleProjectMapper projectMapper;

    public BydDynastyPreviewService(ArticleProjectMapper projectMapper) {
        this.projectMapper = projectMapper;
    }

    /** 返回 {@code {title, blocks}}；空正文返回空 blocks，由前端展示空态。 */
    public Map<String, Object> preview(Long projectId, BydPreviewRequest req) {
        requireBydProject(projectId);
        String contentMd = req == null || req.contentMd() == null ? "" : req.contentMd();
        String title = req == null || req.title() == null ? "" : req.title();

        List<Map<String, Object>> blocks = new ArrayList<>();
        for (BydDynastyPlainTextRenderer.Block block : BydDynastyPlainTextRenderer.compile(contentMd)) {
            blocks.add(toPreviewBlock(block));
        }

        String cleanTitle = BydDynastyPlainTextRenderer.renderInline(title);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("title", cleanTitle.isBlank() ? "无标题" : cleanTitle);
        data.put("blocks", blocks);
        return data;
    }

    private Map<String, Object> toPreviewBlock(BydDynastyPlainTextRenderer.Block block) {
        Map<String, Object> item = new LinkedHashMap<>();
        if (block instanceof BydDynastyPlainTextRenderer.TextBlock text) {
            item.put("type", "text");
            item.put("text", text.text());
            return item;
        }
        if (block instanceof BydDynastyPlainTextRenderer.ImageBlock image) {
            item.put("type", "image");
            if (looksLikeHttp(image.target())) {
                if (!isHttpUrl(image.target())) {
                    throw new IllegalArgumentException("正文图片地址不是有效的 http(s) URL");
                }
                item.put("url", image.target());
            } else {
                item.put("mediaId", image.target());
            }
            return item;
        }
        if (block instanceof BydDynastyPlainTextRenderer.VideoBlock video) {
            item.put("type", "video");
            item.put("mediaId", video.target());
            return item;
        }
        throw new IllegalArgumentException("正文内容无法编译为小程序预览");
    }

    private ArticleProjectEntity requireBydProject(Long projectId) {
        if (projectId == null) throw new IllegalArgumentException("项目 id 不能为空");
        ArticleProjectEntity project = projectMapper.selectById(projectId);
        if (project == null) throw new IllegalArgumentException("项目不存在");
        if (!CHANNEL_BYD_MINIAPP.equals(project.getChannel())) {
            throw new IllegalArgumentException("仅比亚迪王朝小程序项目可执行该操作");
        }
        return project;
    }

    /** 与推送链路一致：仅 http(s) 且带 host 的 URL 才作为历史兼容图片。 */
    private boolean isHttpUrl(String value) {
        if (!looksLikeHttp(value)) return false;
        try {
            URI uri = URI.create(value);
            return ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                    && uri.getHost() != null;
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    private boolean looksLikeHttp(String value) {
        if (value == null) return false;
        return value.regionMatches(true, 0, "http://", 0, 7)
                || value.regionMatches(true, 0, "https://", 0, 8);
    }
}
