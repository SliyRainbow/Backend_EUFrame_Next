package com.eypasoft.euframe.system.model.vo;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.Map;

@Data
public class ThemeVo {

    @Size(max = 64)
    private String id;

    @NotBlank
    @Size(max = 100)
    private String name;

    private String author;
    private Long authorId;

    @Size(max = 500)
    private String description;

    @Pattern(regexp = "^(#[0-9a-fA-F]{3,8}|(?:rgb|hsl)a?\\([0-9.,%\\s]+\\)|[a-zA-Z]{1,20})$",
            message = "previewColor 格式不合法")
    private String previewColor;

    private Boolean isPublic;
    private Boolean allowFork;

    @Size(max = 64)
    private String forkFromId;

    @Valid
    private ThemeTokens tokens;

    private Long createTime;

    @Data
    public static class ThemeTokens {

        @Pattern(regexp = "^[0-9]{1,3}(?:\\.[0-9]{1,2})?(?:px|rem|em|%)$", message = "radius 格式不合法")
        private String radius;

        @Pattern(regexp = "^[0-9]{1,2}(?:\\.[0-9]{1,2})?(?:px|rem|em)$", message = "borderWidth 格式不合法")
        private String borderWidth;

        @Size(max = 64)
        private Map<@NotBlank @Size(max = 64) String,
                @NotBlank @Size(max = 128)
                @Pattern(regexp = "^[#(),.%/\\-+\\s0-9a-zA-Z]+$", message = "token 值包含非法字符") String> light;

        @Size(max = 64)
        private Map<@NotBlank @Size(max = 64) String,
                @NotBlank @Size(max = 128)
                @Pattern(regexp = "^[#(),.%/\\-+\\s0-9a-zA-Z]+$", message = "token 值包含非法字符") String> dark;
    }
}
