package com.eypasoft.euframe.admin.dto;

import com.eypasoft.euframe.user.api.IdentityAdministration;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
/**
 管理端统一 DTO 容器
 */
public class AdminDTO {
    @Data
    @AllArgsConstructor
    @NoArgsConstructor
    public static class DashboardStats {
        private long totalUsers;
        private long totalContents;
        private long pendingReviews;
        private long publishedContents;
        private long rejectedContents;
        private long draftContents;
        private long archivedContents;
    }
    @Data
    @NoArgsConstructor
    public static class ReviewRequest {
        @NotBlank(message = "审核动作不能为空")
        @Pattern(regexp = "(?i)approve|reject", message = "审核动作仅支持 approve/reject")
        private String action; // "approve" or "reject"

        @Size(max = 500, message = "驳回原因最长 500 字")
        private String reason; // 驳回原因

        @Size(max = 64, message = "原因分类最长 64 字符")
        private String reasonCode;

        @Size(max = 1000, message = "内部备注最长 1000 字")
        private String note;

        @NotNull(message = "稿件版本不能为空")
        @Min(value = 0, message = "稿件版本无效")
        private Long version;
    }

    /** 下架退回、删除作品：原因分类与写给作者的原因都必填，内部备注只有审核员看得到 */
    @Data
    @NoArgsConstructor
    public static class ContentActionRequest {
        @NotBlank(message = "请选择原因分类")
        @Size(max = 64, message = "原因分类最长 64 字符")
        private String reasonCode;

        @NotBlank(message = "请填写原因")
        @Size(max = 500, message = "原因最长 500 字")
        private String reason;

        @Size(max = 1000, message = "内部备注最长 1000 字")
        private String note;

        @NotNull(message = "稿件版本不能为空")
        @Min(value = 0, message = "稿件版本无效")
        private Long version;
    }

    @Data
    @NoArgsConstructor
    public static class ReviewRevisionRequest {
        @NotBlank(message = "标题不能为空")
        @Size(max = 200, message = "标题最长 200 字")
        private String title;
        @Size(max = 500, message = "摘要最长 500 字")
        private String summary;
        @Size(max = 500_000, message = "正文内容过长")
        private String bodyHtml;
        @Positive(message = "封面素材 ID 无效")
        private Long coverAssetId;
        @Size(max = 30, message = "标签最多 30 个")
        private List<@NotBlank @Size(max = 60) String> tags = new ArrayList<>();
        @Size(max = 100, message = "附件最多 100 个")
        private List<@NotNull ReviewAttachmentRequest> attachments = new ArrayList<>();
        @Size(max = 100, message = "单次最多替换 100 个媒体引用")
        private List<@NotNull MediaReplacementRequest> mediaReplacements = new ArrayList<>();
        @NotBlank(message = "审核员修订说明不能为空")
        @Size(max = 1000, message = "修订说明最长 1000 字")
        private String note;
        @NotNull(message = "稿件版本不能为空")
        @Min(value = 0, message = "稿件版本无效")
        private Long version;
    }
    @Data
    @NoArgsConstructor
    public static class ReviewAttachmentRequest {
        @NotNull @Positive private Long assetId;
        @NotBlank @Pattern(regexp = "ATTACHMENT|SOURCE|DOWNLOAD|PROMOTION") private String role;
        @Size(max = 500) private String caption;
    }
    @Data
    @NoArgsConstructor
    public static class MediaReplacementRequest {
        @NotNull @Positive private Long oldAssetId;
        @NotNull @Positive private Long newAssetId;
    }
    @Data
    @NoArgsConstructor
    public static class UserUpdateReq {
        @Size(min = 3, max = 30, message = "用户名长度需在 3-30 位之间")
        @Pattern(regexp = "^$|^[A-Za-z0-9_\\-]+$", message = "用户名仅支持字母、数字、下划线、短横线")
        private String username;

        @Size(min = 6, max = 100, message = "密码长度需在 6-100 位之间")
        private String password; // 仅当需要修改密码时传值

        @Pattern(regexp = "^$|^(ADMIN|USER|EDITOR|MERCHANT|VIP)$", message = "角色取值非法")
        private String role;

        @Pattern(regexp = "^$|^(ACTIVE|BANNED)$", message = "状态取值非法")
        private String status;
    }
    @Data
    @NoArgsConstructor
    public static class WalletUpdateReq {
        /**
         * 直接覆盖余额。生产环境请尽量改用"调整 delta"型 API（含 +/-）+ 写流水。
         * 用 BigDecimal 避免 Double 精度坑（0.1 + 0.2 ≠ 0.3）。
         * 上限设为 1 亿，防止误操作灌入超大金额。
         */
        @DecimalMin(value = "0.00", message = "余额不能为负")
        @DecimalMax(value = "100000000.00", message = "余额超出上限")
        @Digits(integer = 17, fraction = 2, message = "余额最多保留两位小数")
        private java.math.BigDecimal balance;

        @Min(value = 0, message = "积分不能为负")
        @Max(value = 1000000000, message = "积分超出上限")
        private Long points;

        @NotBlank(message = "操作原因必填")
        @Size(max = 500, message = "操作原因最长 500 字")
        private String reason;

        @NotBlank(message = "幂等键必填")
        @Pattern(regexp = "^[0-9a-fA-F-]{36}$", message = "幂等键格式不正确")
        private String idempotencyKey;
    }

    /**
     * 管理后台返回的用户视图——**绝对不含 password 字段**。
     *
     * 即便是 BCrypt hash 也是敏感数据：泄露后可拿去离线爆破 / 比对其他站泄露库做信用填充。
     * 所以管理员列表 / 详情接口必须用这个 DTO 而非直接返回 User entity。
     */
    @Data
    @NoArgsConstructor
    public static class AdminUserView {
        @JsonSerialize(using = com.fasterxml.jackson.databind.ser.std.ToStringSerializer.class)
        private Long id;
        private String username;
        private String email;
        private String phone;
        private String nickname;
        private String avatar;
        private String role;
        private Integer status;
        private BigDecimal balance;
        private Long points;
        private Integer level;
        private Long experience;
        private Instant createdAt;
        private Instant updatedAt;

        public static AdminUserView from(IdentityAdministration.AdminAccountView u) {
            AdminUserView v = new AdminUserView();
            v.id = u.id();
            v.username = u.username();
            v.email = u.email();
            v.phone = u.phone();
            v.nickname = u.nickname();
            v.avatar = u.avatar();
            v.role = u.role();
            v.status = u.status();
            v.balance = u.balance();
            v.points = u.points();
            v.level = u.level();
            v.experience = u.experience();
            v.createdAt = u.createdAt();
            v.updatedAt = u.updatedAt();
            return v;
        }
    }
}
