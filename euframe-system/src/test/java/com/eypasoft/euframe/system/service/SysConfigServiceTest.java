package com.eypasoft.euframe.system.service;

import com.eypasoft.euframe.system.entity.SysConfig;
import com.eypasoft.euframe.system.repository.SysConfigRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SysConfigServiceTest {

    private SysConfigRepository repository;
    private SysConfigService service;

    @BeforeEach
    void setUp() {
        repository = mock(SysConfigRepository.class);
        service = new SysConfigService(repository);
    }

    @Test
    void rejectsUnknownConfigAndFieldsWithReadableMessages() {
        IllegalArgumentException unknownConfig = assertThrows(IllegalArgumentException.class,
                () -> service.saveConfig("unknown", null, Map.of(), null));
        assertEquals("不支持的配置项", unknownConfig.getMessage());

        IllegalArgumentException unknownField = assertThrows(IllegalArgumentException.class,
                () -> service.saveConfig("oauth_config", null, Map.of("secret", "x"), null));
        assertEquals("配置包含未知字段", unknownField.getMessage());
    }

    @Test
    void acceptsAllowedContentFileTypeLists() {
        when(repository.findById("content_policy")).thenReturn(Optional.empty());

        assertDoesNotThrow(() -> service.saveConfig("content_policy", null,
                Map.of("allowedFileTypes", "mp4,mp3,jpg,png,gif,pdf,epub"), null));

        verify(repository).save(org.mockito.ArgumentMatchers.argThat(config ->
                "content_policy".equals(config.getConfigKey())
                        && "mp4,mp3,jpg,png,gif,pdf,epub".equals(config.getConfigValue().get("allowedFileTypes"))));
    }

    @Test
    void acceptsTwoTierDownloadPolicy() {
        when(repository.findById("download_policy")).thenReturn(Optional.empty());

        assertDoesNotThrow(() -> service.saveConfig("download_policy", null, new HashMap<>(Map.of(
                "requireLogin", true,
                "userPerMinute", 20,
                "userPerHour", 200,
                "passPerMinute", 60,
                "passPerHour", 600,
                "ipPerHour", 400
        )), null));

        verify(repository).save(org.mockito.ArgumentMatchers.argThat(config ->
                "download_policy".equals(config.getConfigKey())
                        && Boolean.TRUE.equals(config.getConfigValue().get("requireLogin"))
                        && config.getConfigValue().get("passPerHour").equals(600)));
    }

    @Test
    void rejectsNonBooleanRequireLoginSwitch() {
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> service.saveConfig("download_policy", null, Map.of("requireLogin", "true"), null));
        assertEquals("开关字段必须为布尔值", exception.getMessage());
    }

    @Test
    void stillRejectsNonBooleanSwitchValues() {
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> service.saveConfig("content_policy", null, Map.of("allowComments", "true"), null));
        assertEquals("开关字段必须为布尔值", exception.getMessage());
    }

    @Test
    void preservesMaskedQqSecret() {
        SysConfig existing = new SysConfig();
        existing.setConfigKey("oauth_config");
        existing.setConfigValue(new HashMap<>(Map.of("qqAppKey", "saved")));
        when(repository.findById("oauth_config")).thenReturn(Optional.of(existing));

        service.saveConfig("oauth_config", null, new HashMap<>(Map.of(
                "qqEnabled", true,
                "qqAppId", "id",
                "qqAppKey", "",
                "qqRedirectUri", "https://example.com/callback"
        )), null);

        assertEquals("saved", existing.getConfigValue().get("qqAppKey"));
    }
}
