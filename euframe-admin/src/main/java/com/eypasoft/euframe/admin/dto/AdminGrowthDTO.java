package com.eypasoft.euframe.admin.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 专门用于管理端成长体系的 DTO
 */
public class AdminGrowthDTO {

    @Data
    public static class AdjustReq {
        @NotNull(message = "调整数量必填")
        @Min(value = -1000000000, message = "调整数量超出范围")
        @Max(value = 1000000000, message = "调整数量超出范围")
        private Integer amount; // 数量 (正负)

        @NotNull(message = "调整类型必填")
        @Pattern(regexp = "POINTS|EXPERIENCE", message = "类型仅支持 POINTS / EXPERIENCE")
        private String type;

        @Size(max = 500, message = "原因最长 500 字")
        @NotBlank(message = "调整原因必填")
        private String reason;

        @NotBlank(message = "幂等键必填")
        @Pattern(regexp = "^[0-9a-fA-F-]{36}$", message = "幂等键格式不正确")
        private String idempotencyKey;
    }


}
