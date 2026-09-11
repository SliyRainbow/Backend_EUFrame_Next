package com.eypasoft.euframe.system.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SystemSettingsServiceTest {

    private SysConfigService configs;
    private SystemSettingsService service;

    @BeforeEach
    void setUp() {
        configs = mock(SysConfigService.class);
        service = new SystemSettingsService(configs);
        when(configs.getConfig(anyString())).thenReturn(Collections.emptyMap());
    }

    @Test
    void mapsExplicitCommentTrueToPublicSettings() {
        when(configs.getConfig("content_policy")).thenReturn(Map.of("allowComments", true));

        assertThat(publicContent()).containsEntry("allowComments", true);
    }

    @Test
    void mapsExplicitCommentFalseToPublicSettings() {
        when(configs.getConfig("content_policy")).thenReturn(Map.of("allowComments", false));

        assertThat(publicContent()).containsEntry("allowComments", false);
    }

    @Test
    void mapsMissingCommentSettingToFalse() {
        when(configs.getConfig("content_policy")).thenReturn(Collections.emptyMap());

        assertThat(publicContent()).containsEntry("allowComments", false);
    }

    @Test
    void mapsStringCommentSettingToFalse() {
        when(configs.getConfig("content_policy")).thenReturn(Map.of("allowComments", "true"));

        assertThat(publicContent()).containsEntry("allowComments", false);
    }

    @Test
    void mapsNumericCommentSettingToFalse() {
        when(configs.getConfig("content_policy")).thenReturn(Map.of("allowComments", 1));

        assertThat(publicContent()).containsEntry("allowComments", false);
    }

    @Test
    void mapsNullCommentSettingToFalse() {
        Map<String, Object> contentPolicy = new HashMap<>();
        contentPolicy.put("allowComments", null);
        when(configs.getConfig("content_policy")).thenReturn(contentPolicy);

        assertThat(publicContent()).containsEntry("allowComments", false);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> publicContent() {
        return (Map<String, Object>) service.getPublicSettings().get("content");
    }
}
