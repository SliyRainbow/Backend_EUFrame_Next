package com.eypasoft.euframe.system.service;

import com.eypasoft.euframe.system.entity.SysConfig;
import com.eypasoft.euframe.system.repository.SysConfigRepository;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.annotation.Transactional;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Credential encryption belongs to persistence; shared configuration caches contain public fields only. */
@Service
public class SystemConfigurationSecrets implements InitializingBean {
    static final Map<String, Set<String>> FIELDS = Map.of(
            "mail_config", Set.of("smtpPassword"),
            "oauth_config", Set.of("qqAppKey"),
            "mall_payment", Set.of("epayMerchantPrivateKey", "epayPlatformPublicKey"));
    private final SysConfigRepository repository;
    private final ConfigurationSecretCipher cipher;
    private final TransactionTemplate transaction;

    SystemConfigurationSecrets(SysConfigRepository repository, ConfigurationSecretCipher cipher, PlatformTransactionManager manager) {
        this.repository = repository;
        this.cipher = cipher;
        this.transaction = new TransactionTemplate(manager);
    }

    @Override
    public void afterPropertiesSet() {
        // Dependencies are initialized before runtime settings/controllers. Key or
        // migration failures stop application startup, never fall back to plaintext.
        transaction.executeWithoutResult(status -> FIELDS.keySet().stream().sorted().forEach(key ->
                repository.findByIdForUpdate(key).ifPresent(entity -> {
                    var values = entity.getConfigValue() == null ? Map.<String, Object>of() : entity.getConfigValue();
                    boolean hasPlaintext = FIELDS.get(key).stream()
                            .anyMatch(field -> values.get(field) instanceof String value && !value.isBlank());
                    if (cipher.rotationConfigured() || hasPlaintext || key.equals("mall_payment")) {
                        protect(entity, new LinkedHashMap<>(values));
                        repository.saveAndFlush(entity);
                    }
                })));
    }

    void protect(SysConfig entity, Map<String, Object> submitted) {
        Set<String> fields = FIELDS.getOrDefault(entity.getConfigKey(), Set.of());
        if (fields.isEmpty()) {
            entity.setConfigValue(submitted);
            return;
        }
        var values = new LinkedHashMap<String, String>(cipher.decrypt("configuration:" + entity.getConfigKey(), entity.getEncryptedSecrets()));
        if ("mall_payment".equals(entity.getConfigKey())) {
            values.remove("epayKey");
            submitted.remove("epayKey");
        }
        for (String field:fields) {
            Object value = submitted.remove(field);
            if (value instanceof String text && !text.isBlank()) values.put(field, text);
            submitted.put(field, "");
        }
        entity.setEncryptedSecrets(cipher.encrypt("configuration:" + entity.getConfigKey(), values));
        entity.setConfigValue(submitted);
    }

    /** 还没写回库的这一份配置里的密钥（保存前的校验用），不走数据库 */
    String secret(SysConfig entity, String field) {
        if (!FIELDS.getOrDefault(entity.getConfigKey(), Set.of()).contains(field)) throw new IllegalArgumentException("Unregistered configuration secret");
        return cipher.decrypt("configuration:" + entity.getConfigKey(), entity.getEncryptedSecrets()).getOrDefault(field, "");
    }

    @Transactional(readOnly = true)
    public String read(String key, String field) {
        if (!FIELDS.getOrDefault(key, Set.of()).contains(field)) throw new IllegalArgumentException("Unregistered configuration secret");
        return repository.findById(key).map(entity -> cipher.decrypt("configuration:" + key, entity.getEncryptedSecrets()).getOrDefault(field, "")).orElse("");
    }
}
