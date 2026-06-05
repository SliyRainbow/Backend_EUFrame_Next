package com.eypasoft.euframe.system.model.vo;

import lombok.Data;
import java.util.Map;

@Data
public class ThemeVo {
    private String id;
    private String name;
    private String author;
    private String description;
    private String previewColor;

    private Boolean isPublic;
    private Boolean allowFork;
    private String forkFromId;

    private ThemeTokens tokens;

    private String customCssLight;
    private String customJsLight;
    private String customHtmlLight;

    private String customCssDark;
    private String customJsDark;
    private String customHtmlDark;

    private Long createTime;

    @Data
    public static class ThemeTokens {
        private String radius;
        private String borderWidth;
        private Map<String, String> light;
        private Map<String, String> dark;
    }
}
