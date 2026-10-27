package com.sparkora.web.controller;

import com.sparkora.common.R;
import com.sparkora.security.SecurityUtil;
import com.sparkora.service.BydDynastyMediaService;
import com.sparkora.web.dto.BydMediaFromImageRequest;
import com.sparkora.web.dto.BydMediaReservationRequest;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.Map;

/** BYD 小程序正文媒体暂存接口；用户侧接口始终走 JWT，Agent 不能调用。 */
@RestController
@RequestMapping("/api/projects/{projectId}/byd-dynasty/media")
public class ProjectBydDynastyMediaController {

    private final BydDynastyMediaService mediaService;

    public ProjectBydDynastyMediaController(BydDynastyMediaService mediaService) {
        this.mediaService = mediaService;
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('ADMIN','EDITOR')")
    public R<Map<String, Object>> reserve(@PathVariable Long projectId,
                                          @RequestBody(required = false) BydMediaReservationRequest req) {
        try {
            return R.ok(mediaService.reserve(projectId, req, SecurityUtil.require().getUserId()));
        } catch (IllegalArgumentException | IllegalStateException ex) {
            return R.fail(400, ex.getMessage());
        } catch (Exception ex) {
            return R.fail(500, "创建媒体预留失败，请稍后重试");
        }
    }

    /** 原始请求体流式写入，不得改用 MultipartFile，避免 300MB 视频整体进入 JVM 内存。 */
    @PutMapping("/{mediaId}/content")
    @PreAuthorize("hasAnyRole('ADMIN','EDITOR')")
    public R<Map<String, Object>> upload(@PathVariable Long projectId,
                                         @PathVariable String mediaId,
                                         HttpServletRequest request) {
        try {
            return R.ok(mediaService.completeUpload(
                    projectId, mediaId, request.getContentLengthLong(), request.getInputStream()));
        } catch (IllegalArgumentException | IllegalStateException ex) {
            return R.fail(400, ex.getMessage());
        } catch (Exception ex) {
            return R.fail(500, "保存媒体文件失败，请稍后重试");
        }
    }

    @PostMapping("/from-image")
    @PreAuthorize("hasAnyRole('ADMIN','EDITOR')")
    public R<Map<String, Object>> fromImage(@PathVariable Long projectId,
                                            @RequestBody(required = false) BydMediaFromImageRequest req) {
        try {
            return R.ok(mediaService.registerFromImage(projectId, req, SecurityUtil.require().getUserId()));
        } catch (IllegalArgumentException | IllegalStateException ex) {
            return R.fail(400, ex.getMessage());
        } catch (Exception ex) {
            return R.fail(500, "登记图库媒体失败，请稍后重试");
        }
    }

    @GetMapping("/{mediaId}")
    @PreAuthorize("hasAnyRole('ADMIN','EDITOR','VIEWER')")
    public R<Map<String, Object>> get(@PathVariable Long projectId, @PathVariable String mediaId) {
        try {
            return R.ok(mediaService.get(projectId, mediaId));
        } catch (IllegalArgumentException | IllegalStateException ex) {
            return R.fail(400, ex.getMessage());
        } catch (Exception ex) {
            return R.fail(500, "查询媒体状态失败，请稍后重试");
        }
    }

    /**
     * 编辑步预览读取暂存图片内容（三角色只读）。
     *
     * <p><b>约定例外</b>：本接口返回二进制 {@link Resource} 而非 {@code R<T>}，以便浏览器按 blob
     * 读取并保留正确 MIME。前端必须用带 {@code Authorization} 的请求取 blob（{@code <img>} 不携带
     * JWT），且不得暴露静态目录直链。</p>
     *
     * <p>错误映射：媒体不存在/跨项目 404；来源不是暂存文件 400；未 READY 或文件缺失 409。</p>
     */
    @GetMapping("/{mediaId}/content")
    @PreAuthorize("hasAnyRole('ADMIN','EDITOR','VIEWER')")
    public ResponseEntity<?> content(@PathVariable Long projectId, @PathVariable String mediaId) {
        try {
            BydDynastyMediaService.MediaDownload download = mediaService.downloadForPreview(projectId, mediaId);
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(mediaTypeOf(download.mimeType()));
            headers.setContentLength(download.byteSize());
            headers.set(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline()
                    .filename(safeDownloadName(download.fileName()), StandardCharsets.UTF_8)
                    .build().toString());
            headers.setCacheControl("private, max-age=300");
            return new ResponseEntity<>(download.resource(), headers, HttpStatus.OK);
        } catch (BydDynastyMediaService.MediaNotFoundException ex) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(R.fail(404, ex.getMessage()));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(R.fail(400, ex.getMessage()));
        } catch (IllegalStateException ex) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(R.fail(409, ex.getMessage()));
        } catch (Exception ex) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(R.fail(500, "读取媒体内容失败，请稍后重试"));
        }
    }

    private static MediaType mediaTypeOf(String mimeType) {
        try {
            return mimeType == null || mimeType.isBlank()
                    ? MediaType.APPLICATION_OCTET_STREAM
                    : MediaType.parseMediaType(mimeType);
        } catch (IllegalArgumentException ex) {
            return MediaType.APPLICATION_OCTET_STREAM;
        }
    }

    private static String safeDownloadName(String value) {
        String name = value == null ? "" : value.trim()
                .replaceAll("[\\r\\n\\t\\x00-\\x1f\\x7f]", "_")
                .replace('\\', '_')
                .replace('/', '_')
                .replace('"', '_');
        if (name.isBlank()) return "byd-media";
        return name.length() <= 180 ? name : name.substring(name.length() - 180);
    }

    @DeleteMapping("/{mediaId}")
    @PreAuthorize("hasAnyRole('ADMIN','EDITOR')")
    public R<Void> delete(@PathVariable Long projectId, @PathVariable String mediaId) {
        try {
            mediaService.delete(projectId, mediaId);
            return R.ok();
        } catch (IllegalArgumentException | IllegalStateException ex) {
            return R.fail(400, ex.getMessage());
        } catch (Exception ex) {
            return R.fail(500, "删除媒体失败，请稍后重试");
        }
    }
}