package com.eypasoft.euframe.system.service;

import com.eypasoft.euframe.system.entity.SysConfig;
import com.eypasoft.euframe.system.repository.SysConfigRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

@Slf4j
@Service
public class SysConfigService {

    @Autowired
    private SysConfigRepository sysConfigRepository;

    /**
     * 敏感字段登记表：configKey -> 该组内不可外泄/不可回读的字段名。
     * 这些字段读取时一律打码（置空），保存时若入参为空则保留库中既有值（"留空表示不修改"）。
     */
    public static final Map<String, Set<String>> SENSITIVE_FIELDS = Map.of(
            "mail_config", Set.of("smtpPassword"),
            "storage_config", Set.of("accessKeySecret")
    );

    private static boolean isBlank(Object v) {
        return v == null || String.valueOf(v).isEmpty();
    }

    /**
     * 返回打码后的副本：把敏感字段置空，绝不把密码 / 密钥回传给前端（即便管理员）。
     * 非敏感配置原样返回。不会改动入参实体本身。
     */
    public SysConfig maskSensitive(SysConfig config) {
        if (config == null) return null;
        Set<String> fields = SENSITIVE_FIELDS.get(config.getConfigKey());
        if (fields == null || config.getConfigValue() == null) return config;

        Map<String, Object> masked = new LinkedHashMap<>(config.getConfigValue());
        boolean changed = false;
        for (String f : fields) {
            if (!isBlank(masked.get(f))) {
                masked.put(f, "");
                changed = true;
            }
        }
        if (!changed) return config;

        SysConfig copy = new SysConfig();
        copy.setConfigKey(config.getConfigKey());
        copy.setConfigName(config.getConfigName());
        copy.setDescription(config.getDescription());
        copy.setConfigValue(masked);
        return copy;
    }

    /**
     * 获取指定配置的值 (返回Map)
     * 建议此处添加 @Cacheable(value = "sys_config", key = "#key")
     */
    public Map<String, Object> getConfig(String key) {
        return sysConfigRepository.findById(key)
                .map(SysConfig::getConfigValue)
                .orElse(Collections.emptyMap());
    }

    /**
     * 获取指定配置下的某个具体字段 (如只获取 site_basic 下的 siteName)
     */
    public Object getConfigItem(String key, String itemKey) {
        Map<String, Object> config = getConfig(key);
        return config.get(itemKey);
    }

    /**
     * 更新或保存配置
     * 建议此处添加 @CacheEvict(value = "sys_config", key = "#key")
     */
    @Transactional
    public void saveConfig(String key, String name, Map<String, Object> value, String desc) {
        SysConfig config = sysConfigRepository.findById(key).orElse(new SysConfig());

        // 敏感字段「留空表示不修改」：入参为空则沿用库中既有值，避免被打码的读取值回写后清空密钥。
        Set<String> sensitive = SENSITIVE_FIELDS.get(key);
        if (sensitive != null && value != null && config.getConfigValue() != null) {
            Map<String, Object> existing = config.getConfigValue();
            for (String f : sensitive) {
                if (isBlank(value.get(f)) && existing.containsKey(f)) {
                    value.put(f, existing.get(f));
                }
            }
        }

        config.setConfigKey(key);
        config.setConfigValue(value);
        if (name != null) config.setConfigName(name);
        if (desc != null) config.setDescription(desc);

        sysConfigRepository.save(config);
        log.info("系统配置已更新: {}", key);
    }
}
