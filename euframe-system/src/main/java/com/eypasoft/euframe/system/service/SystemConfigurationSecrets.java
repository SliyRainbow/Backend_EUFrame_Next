package com.eypasoft.euframe.system.service;

import com.eypasoft.euframe.system.entity.SysConfig;
import com.eypasoft.euframe.system.repository.SysConfigRepository;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.annotation.Transactional;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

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
    private final ConcurrentMap<String, Set<String>> configuredFieldsCache = new ConcurrentHashMap<>();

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
                    boolean hasLegacyEpayKey = "mall_payment".equals(key) && values.containsKey("epayKey");
                    if (cipher.rotationConfigured() || hasPlaintext || hasLegacyEpayKey) {
                        protect(entity, new LinkedHashMap<>(values));
                        repository.saveAndFlush(entity);
                    } else {
                        cacheConfiguredFields(key, cipher.decrypt("configuration:" + key, entity.getEncryptedSecrets()));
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
        cacheConfiguredFields(entity.getConfigKey(), values);
    }

    /** 读取尚未持久化的配置实体中的指定敏感字段（供保存前校验复用，不额外查库）。 */
    String secret(SysConfig entity, String field) {
        if (!FIELDS.getOrDefault(entity.getConfigKey(), Set.of()).contains(field)) throw new IllegalArgumentException("Unregistered configuration secret");
        return cipher.decrypt("configuration:" + entity.getConfigKey(), entity.getEncryptedSecrets()).getOrDefault(field, "");
    }

    @Transactional(readOnly = true)
    public String read(String key, String field) {
        if (!FIELDS.getOrDefault(key, Set.of()).contains(field)) throw new IllegalArgumentException("Unregistered configuration secret");
        return readGroup(key).getOrDefault(field, "");
    }

    @Transactional(readOnly = true)
    public Map<String, String> readGroup(String key) {
        if (!FIELDS.containsKey(key)) throw new IllegalArgumentException("Unregistered configuration secret");
        return repository.findById(key)
                .map(entity -> {
                    Map<String, String> decrypted = cipher.decrypt("configuration:" + key, entity.getEncryptedSecrets());
                    cacheConfiguredFields(key, decrypted);
                    return decrypted;
                })
                .orElse(Map.of());
    }

    /**
     * 判断配置组中的指定敏感字段是否均已非空配置（使用进程内非敏感存在性快照，不暴露密钥明文）。
     */
    public boolean hasConfiguredSecrets(String key, Set<String> requiredFields) {
        Set<String> registered = FIELDS.get(key);
        if (registered == null || !registered.containsAll(requiredFields)) {
            throw new IllegalArgumentException("Unregistered configuration secret");
        }
        Set<String> present = configuredFieldsCache.get(key);
        if (present == null) {
            present = repository.findById(key)
                    .map(entity -> cacheConfiguredFields(key, cipher.decrypt("configuration:" + key, entity.getEncryptedSecrets())))
                    .orElse(Set.of());
        }
        return present.containsAll(requiredFields);
    }

    public Set<String> configuredSecretFields(SysConfig entity) {
        if (entity == null || !FIELDS.containsKey(entity.getConfigKey())) return Set.of();
        String key = entity.getConfigKey();
        Set<String> present = configuredFieldsCache.get(key);
        if (present != null) return present;
        return cacheConfiguredFields(key, cipher.decrypt("configuration:" + key, entity.getEncryptedSecrets()));
    }

    private Set<String> cacheConfiguredFields(String key, Map<String, String> decrypted) {
        Set<String> present = new HashSet<>();
        for (String field : FIELDS.getOrDefault(key, Set.of())) {
            String value = decrypted.get(field);
            if (value != null && !value.isBlank()) {
                present.add(field);
            }
        }
        Set<String> snapshot = Set.copyOf(present);
        configuredFieldsCache.put(key, snapshot);
        return snapshot;
    }
}
