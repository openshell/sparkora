package com.sparkora.web.controller;

import com.sparkora.common.R;
import com.sparkora.domain.dto.PageResult;
import com.sparkora.security.SecurityUtil;
import com.sparkora.service.BydDynastyGenerateService;
import com.sparkora.service.BydDynastyPreviewService;
import com.sparkora.service.BydDynastyPushService;
import com.sparkora.web.dto.BydActivityGenerateRequest;
import com.sparkora.web.dto.BydPreviewRequest;
import com.sparkora.web.dto.BydPushJobCreateRequest;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * 项目 BYD 王朝推送子域接口。
 *
 * <p>与公众号发布字段隔离：本控制器只创建/查询 BYD 任务，不调用公众号状态机。</p>
 */
@RestController
@RequestMapping("/api/projects/{projectId}")
public class ProjectBydDynastyController {

    private final BydDynastyPushService pushService;
    private final BydDynastyGenerateService generateService;
    private final BydDynastyPreviewService previewService;

    public ProjectBydDynastyController(BydDynastyPushService pushService,
                                       BydDynastyGenerateService generateService,
                                       BydDynastyPreviewService previewService) {
        this.pushService = pushService;
        this.generateService = generateService;
        this.previewService = previewService;
    }

    /** BYD 推送准备状态（本地 Agent、预检摘要、项目最近结果）。 */
    @GetMapping("/byd-dynasty/state")
    @PreAuthorize("hasAnyRole('ADMIN','EDITOR','VIEWER')")
    public R<Map<String, Object>> state(@PathVariable Long projectId) {
        try {
            return R.ok(pushService.state(projectId, SecurityUtil.require().getUserId()));
        } catch (IllegalArgumentException | IllegalStateException ex) {
            return R.fail(400, ex.getMessage());
        } catch (Exception ex) {
            return R.fail(500, "查询 BYD 推送状态失败: " + ex.getMessage());
        }
    }

    /** 活动发文生成（ADMIN/EDITOR）：同步占位后异步生成新版本，前端轮询 generate-state。 */
    @PostMapping("/byd-dynasty/generate")
    @PreAuthorize("hasAnyRole('ADMIN','EDITOR')")
    public R<Map<String, Object>> generate(@PathVariable Long projectId,
                                           @Valid @RequestBody BydActivityGenerateRequest req) {
        try {
            return R.ok(generateService.startGenerate(projectId, req, SecurityUtil.require().getUserId()));
        } catch (IllegalArgumentException | IllegalStateException ex) {
            return R.fail(400, ex.getMessage());
        } catch (Exception ex) {
            return R.fail(500, "生成小程序文章失败: " + ex.getMessage());
        }
    }

    /** 活动发文生成状态（三角色只读）。 */
    @GetMapping("/byd-dynasty/generate-state")
    @PreAuthorize("hasAnyRole('ADMIN','EDITOR','VIEWER')")
    public R<Map<String, Object>> generateState(@PathVariable Long projectId) {
        try {
            return R.ok(generateService.state(projectId));
        } catch (IllegalArgumentException ex) {
            return R.fail(400, ex.getMessage());
        } catch (Exception ex) {
            return R.fail(500, "查询小程序生成状态失败: " + ex.getMessage());
        }
    }

    /**
     * 编辑步草稿预览（三角色只读）。
     *
     * <p>直接调用推送同源 renderer 编译传入的标题/正文，不读取也不修改当前版本；
     * 编译失败（公众号 token、损坏媒体地址等）返回中文 400。</p>
     */
    @PostMapping("/byd-dynasty/preview")
    @PreAuthorize("hasAnyRole('ADMIN','EDITOR','VIEWER')")
    public R<Map<String, Object>> preview(@PathVariable Long projectId,
                                          @RequestBody(required = false) BydPreviewRequest req) {
        try {
            return R.ok(previewService.preview(projectId, req));
        } catch (IllegalArgumentException | IllegalStateException ex) {
            return R.fail(400, ex.getMessage());
        } catch (Exception ex) {
            return R.fail(500, "生成小程序预览失败: " + ex.getMessage());
        }
    }

    /** 创建推送任务（ADMIN/EDITOR）。Server 编译 payload，本机 Agent 稍后领取执行。 */
    @PostMapping("/byd-dynasty/push-jobs")
    @PreAuthorize("hasAnyRole('ADMIN','EDITOR')")
    public R<Map<String, Object>> createJob(@PathVariable Long projectId,
                                            @RequestBody(required = false) BydPushJobCreateRequest req) {
        try {
            return R.ok(pushService.createJob(projectId, req, SecurityUtil.require().getUserId()));
        } catch (IllegalArgumentException | IllegalStateException ex) {
            return R.fail(400, ex.getMessage());
        } catch (Exception ex) {
            return R.fail(500, "创建 BYD 推送任务失败: " + ex.getMessage());
        }
    }

    /** 项目推送历史（三角色只读，最新在前；不返回 payload）。 */
    @GetMapping("/byd-dynasty/push-jobs")
    @PreAuthorize("hasAnyRole('ADMIN','EDITOR','VIEWER')")
    public R<PageResult<Map<String, Object>>> listJobs(@PathVariable Long projectId,
                                                       @RequestParam(defaultValue = "1") long page,
                                                       @RequestParam(defaultValue = "10") long size) {
        try {
            return R.ok(pushService.listJobs(projectId, page, size));
        } catch (IllegalArgumentException | IllegalStateException ex) {
            return R.fail(400, ex.getMessage());
        } catch (Exception ex) {
            return R.fail(500, "查询 BYD 推送历史失败: " + ex.getMessage());
        }
    }

    /** 查询单个任务状态和结果。 */
    @GetMapping("/byd-dynasty/push-jobs/{jobId}")
    @PreAuthorize("hasAnyRole('ADMIN','EDITOR','VIEWER')")
    public R<Map<String, Object>> getJob(@PathVariable Long projectId, @PathVariable String jobId) {
        try {
            return R.ok(pushService.getJob(projectId, jobId));
        } catch (IllegalArgumentException | IllegalStateException ex) {
            return R.fail(400, ex.getMessage());
        } catch (Exception ex) {
            return R.fail(500, "查询 BYD 推送任务失败: " + ex.getMessage());
        }
    }
}
