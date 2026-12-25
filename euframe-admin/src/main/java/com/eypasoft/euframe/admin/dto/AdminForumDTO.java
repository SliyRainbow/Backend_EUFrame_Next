package com.eypasoft.euframe.admin.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/** 论坛管理端请求 DTO。 */
public final class AdminForumDTO {
    private AdminForumDTO() { }

    @Data
    @NoArgsConstructor
    public static class BoardUpsertRequest {
        /** 创建必填；更新时忽略（slug 不可改，路由与迁移数据依赖）。 */
        @Size(max = 64, message = "版块标识最长 64 字符")
        @Pattern(regexp = "^$|^[a-z][a-z0-9-]{1,62}$", message = "版块标识需为 2-63 位小写字母/数字/连字符，且以字母开头")
        private String slug;

        @NotBlank(message = "版块名称不能为空")
        @Size(max = 64, message = "版块名称最长 64 字")
        private String name;

        @Size(max = 255, message = "版块简介最长 255 字")
        private String description;

        @Size(max = 128, message = "版块图标最长 128 字符")
        private String icon;

        @NotNull(message = "排序值不能为空")
        @Min(value = 0, message = "排序值不能为负")
        @Max(value = 100000, message = "排序值过大")
        private Integer sort;

        @Pattern(regexp = "(?i)ACTIVE|HIDDEN", message = "版块状态仅支持 ACTIVE/HIDDEN")
        private String status;

        /** 版块分类；null 表示未分类 */
        private Long categoryId;

        @Pattern(regexp = "(?i)PUBLIC|SIGNIN|VIP", message = "版块阅读权限仅支持 PUBLIC/SIGNIN/VIP")
        private String viewAccess;

        @Pattern(regexp = "(?i)ALL|SIGNIN|VIP|MODERATOR", message = "版块发帖权限仅支持 ALL/SIGNIN/VIP/MODERATOR")
        private String postAccess;
    }

    @Data
    @NoArgsConstructor
    public static class BoardCategoryRequest {
        @Size(max = 64, message = "分类标识最长 64 字符")
        @Pattern(regexp = "^$|^[a-z][a-z0-9-]{1,62}$", message = "分类标识需为 2-63 位小写字母/数字/连字符，且以字母开头")
        private String slug;

        @NotBlank(message = "分类名称不能为空")
        @Size(max = 64, message = "分类名称最长 64 字")
        private String name;

        @Min(value = 0, message = "排序值不能为负")
        @Max(value = 100000, message = "排序值过大")
        private Integer sort;
    }

    @Data
    @NoArgsConstructor
    public static class ReviewRequest {
        @NotBlank(message = "审核动作不能为空")
        @Pattern(regexp = "(?i)approve|reject", message = "审核动作仅支持 approve/reject")
        private String action;

        @Size(max = 500, message = "驳回原因最长 500 字")
        private String reason;
    }

    @Data
    @NoArgsConstructor
    public static class ModerateRequest {
        @Pattern(regexp = "(?i)NONE|BOARD|GLOBAL", message = "置顶范围仅支持 NONE/BOARD/GLOBAL")
        private String pinnedScope;
        private Boolean featured;
        private Boolean locked;
    }

    @Data
    @NoArgsConstructor
    public static class ReasonRequest {
        @Size(max = 500, message = "说明最长 500 字")
        private String reason;
    }

    @Data
    @NoArgsConstructor
    public static class HighlightReplyRequest {
        @NotNull(message = "精彩状态不能为空")
        private Boolean highlighted;
    }

    @Data
    @NoArgsConstructor
    public static class TakeDownRequest {
        @NotBlank(message = "请填写下架退回原因")
        @Size(max = 500, message = "下架退回原因最长 500 字")
        private String reason;
    }

    @Data
    @NoArgsConstructor
    public static class TopicRevisionRequest {
        @NotBlank(message = "标题不能为空")
        @Size(min = 2, max = 120, message = "标题长度需在 2-120 字之间")
        private String title;

        @NotBlank(message = "正文不能为空")
        @Size(max = 200_000, message = "正文内容过长")
        private String content;

        @Size(max = 512, message = "封面地址最长 512 字符")
        private String coverImage;

        @Pattern(regexp = "(?i)PUBLIC|SIGNIN|REPLY|VIP", message = "阅读门槛仅支持 PUBLIC/SIGNIN/REPLY/VIP")
        private String viewAccess;

        @Size(max = 24, message = "话题最长 24 字")
        private String topic;

        @Size(max = 5, message = "标签最多 5 个")
        private List<@Size(max = 24, message = "单个标签最长 24 字") String> tags;

        @NotBlank(message = "请填写修订说明")
        @Size(max = 500, message = "修订说明最长 500 字")
        private String note;
    }

}
