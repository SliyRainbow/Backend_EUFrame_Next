package com.eypasoft.euframe.admin.dto;
import com.eypasoft.euframe.user.entity.User;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;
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
    }
    @Data
    @NoArgsConstructor
    public static class ReviewRequest {
        @NotBlank(message = "审核动作不能为空")
        @Pattern(regexp = "(?i)approve|reject", message = "审核动作仅支持 approve/reject")
        private String action; // "approve" or "reject"

        @Size(max = 500, message = "驳回原因最长 500 字")
        private String reason; // 驳回原因
    }
    @Data
    @NoArgsConstructor
    public static class UserUpdateReq {
        @Size(min = 3, max = 30, message = "用户名长度需在 3-30 位之间")
        @Pattern(regexp = "^$|^[A-Za-z0-9_\\-]+$", message = "用户名仅支持字母、数字、下划线、短横线")
        private String username;

        @Size(min = 6, max = 100, message = "密码长度需在 6-100 位之间")
        private String password; // 仅当需要修改密码时传值

        @Pattern(regexp = "^$|^(ADMIN|USER|EDITOR|MERCHANT|VIP|SUPER_ADMIN)$", message = "角色取值非法")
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
        private java.math.BigDecimal balance;

        @Min(value = 0, message = "积分不能为负")
        @Max(value = 1000000000, message = "积分超出上限")
        private Integer points;

        /** 操作原因，会写入 UserTransaction 流水，便于审计 */
        @Size(max = 500, message = "操作原因最长 500 字")
        private String reason;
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
        private Long id;
        private String username;
        private String email;
        private String phone;
        private String nickname;
        private String avatar;
        private String role;
        private Integer status;
        private BigDecimal balance;
        private Integer points;
        private Integer level;
        private Integer experience;
        private LocalDateTime createdAt;
        private LocalDateTime updatedAt;

        /** 从 User entity 复制非敏感字段。**故意**不放 password 字段，防止未来误改。 */
        public static AdminUserView from(User u) {
            AdminUserView v = new AdminUserView();
            v.id = u.getId();
            v.username = u.getUsername();
            v.email = u.getEmail();
            v.phone = u.getPhone();
            v.nickname = u.getNickname();
            v.avatar = u.getAvatar();
            v.role = u.getRole();
            v.status = u.getStatus();
            v.balance = u.getBalance();
            v.points = u.getPoints();
            v.level = u.getLevel();
            v.experience = u.getExperience();
            v.createdAt = u.getCreatedAt();
            v.updatedAt = u.getUpdatedAt();
            return v;
        }
    }
}
