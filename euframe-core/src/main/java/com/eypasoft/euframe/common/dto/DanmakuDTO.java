package com.eypasoft.euframe.common.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

@Data
@AllArgsConstructor
@NoArgsConstructor
public class DanmakuDTO implements Serializable {
    @NotBlank(message = "弹幕内容不能为空")
    @Size(max = 100, message = "弹幕最长 100 字")
    private String text;    // 弹幕内容 (Artplayer 字段)

    @NotNull(message = "时间点必填")
    @DecimalMin(value = "0.0", message = "时间点不能为负")
    private Double time;    // 视频时间点 (秒)

    /** 颜色：仅允许 #RGB / #RRGGBB 形式或留空 */
    @Pattern(regexp = "^$|^#[0-9A-Fa-f]{3}([0-9A-Fa-f]{3})?$", message = "颜色格式非法")
    private String color;

    @Min(value = 0, message = "弹幕模式非法")
    @Max(value = 2, message = "弹幕模式非法")
    private Integer mode;   // 模式: 0-滚动, 1-顶部, 2-底部

    private Long userId;    // 发送者ID（后端覆盖，前端传无效）
    private Long resourceId; // 视频资源ID
}
