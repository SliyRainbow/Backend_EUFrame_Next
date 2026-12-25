package com.eypasoft.euframe.message.realtime.adapter.in.websocket;

import com.eypasoft.euframe.content.api.danmaku.CreateVideoEpisodeDanmakuCommand;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * STOMP 弹幕发送帧载荷 DTO。
 */
@Data
public class VideoEpisodeDanmakuPayload {
    @NotBlank
    @Size(max = 100)
    private String text;

    @NotNull
    @DecimalMin("0.0")
    @DecimalMax("86400.0")
    private Double time;

    @Pattern(regexp = "^$|^#[0-9A-Fa-f]{3}([0-9A-Fa-f]{3})?$")
    private String color;

    @Min(0)
    @Max(2)
    private Integer mode;

    public CreateVideoEpisodeDanmakuCommand toCommand() {
        return new CreateVideoEpisodeDanmakuCommand(text, time, color, mode);
    }
}
