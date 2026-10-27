package com.sparkora.web.dto;

/**
 * 王朝小程序草稿预览请求。
 *
 * <p>预览允许空正文/空标题，因此两个字段都可空且不做 {@code @Valid} 必填校验。
 * {@code null} 与空串等价。</p>
 */
public record BydPreviewRequest(String title, String contentMd) {
}
