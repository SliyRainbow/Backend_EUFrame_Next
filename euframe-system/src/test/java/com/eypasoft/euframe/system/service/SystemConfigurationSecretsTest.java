package com.eypasoft.euframe.system.service;

import com.eypasoft.euframe.system.entity.SysConfig;
import com.eypasoft.euframe.system.repository.SysConfigRepository;
import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.transaction.PlatformTransactionManager;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SystemConfigurationSecretsTest {
    private final SysConfigRepository repository = mock(SysConfigRepository.class);
    private final ConfigurationSecretCipher cipher = new ConfigurationSecretCipher(
            "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=", new MockEnvironment(), JsonMapper.builder().build());
    private final SystemConfigurationSecrets secrets = new SystemConfigurationSecrets(repository, cipher, mock(PlatformTransactionManager.class));

    @Test void secretNeverRemainsInCacheableFieldsAndBlankUpdatesPreserveIt() {
        var entity = new SysConfig();
        entity.setConfigKey("oauth_config");
        secrets.protect(entity, new LinkedHashMap<>(Map.of("qqAppKey", "private-value", "qqAppId", "123")));
        assertThat(entity.getConfigValue()).containsEntry("qqAppKey", "");
        assertThat(entity.getEncryptedSecrets()).startsWith("v1.").doesNotContain("private-value");
        when(repository.findById("oauth_config")).thenReturn(Optional.of(entity));
        assertThat(secrets.read("oauth_config", "qqAppKey")).isEqualTo("private-value");
        secrets.protect(entity, new LinkedHashMap<>(Map.of("qqAppKey", "", "qqAppId", "456")));
        assertThat(secrets.read("oauth_config", "qqAppKey")).isEqualTo("private-value");
        assertThat(entity.getConfigValue()).containsEntry("qqAppId", "456");
    }

    @Test void copiedOrTamperedCiphertextCannotDecryptInAnotherConfiguration() {
        String encrypted = cipher.encrypt("configuration:oauth_config", Map.of("qqAppKey", "secret"));
        assertThatThrownBy(() -> cipher.decrypt("configuration:mail_config", encrypted)).isInstanceOf(IllegalStateException.class);
        String changed = encrypted.substring(0, 10) + (encrypted.charAt(10) == 'A' ? 'B' : 'A') + encrypted.substring(11);
        assertThatThrownBy(() -> cipher.decrypt("configuration:oauth_config", changed)).isInstanceOf(IllegalStateException.class);
    }

    @Test void rotationReadsOldCiphertextAndWritesOnlyWithTheNewKey() {
        String previous = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=";
        String next = java.util.Base64.getEncoder().encodeToString(new byte[32]);
        var rotating = new ConfigurationSecretCipher(next, new MockEnvironment()
                .withProperty("app.security.configuration-previous-master-key", previous), JsonMapper.builder().build());
        String oldValue = cipher.encrypt("configuration:oauth_config", Map.of("qqAppKey", "rotation-probe"));
        String newValue = rotating.reencryptIfRequired("configuration:oauth_config", oldValue);
        assertThat(rotating.reencryptIfRequired("configuration:oauth_config", newValue)).isEqualTo(newValue);
        assertThatThrownBy(() -> rotating.reencryptIfRequired("different-purpose", oldValue)).isInstanceOf(IllegalStateException.class);
        var restored = new ConfigurationSecretCipher(next, new MockEnvironment(), JsonMapper.builder().build());
        assertThat(restored.decrypt("configuration:oauth_config", newValue)).containsEntry("qqAppKey", "rotation-probe");
        assertThatThrownBy(() -> cipher.decrypt("configuration:oauth_config", newValue)).isInstanceOf(IllegalStateException.class);
    }
}
