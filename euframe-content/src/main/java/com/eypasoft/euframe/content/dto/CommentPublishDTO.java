package com.eypasoft.euframe.content.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 资源评论发布请求体。
 *
 * 把原来的 `Map<String, Object>` 替换成强类型 DTO，便于 Bean Validation 卡掉超长 / 空内容；
 * 同时统一了字段名，避免前端误传 `parent_id` / `parentid` 等下划线变体造成静默丢失。
 */
@Data
public class CommentPublishDTO {
    @NotBlank(message = "评论内容不能为空")
    @Size(max = 2000, message = "评论最长 2000 字")
    private String content;

    /** 父评论 id，根评论时为 null */
    private Long parentId;

    /** 被回复的目标用户 id，仅在二级回复时有意义 */
    private Long replyToUserId;
}
