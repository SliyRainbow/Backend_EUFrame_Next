package com.eypasoft.euframe.system.application.port.in;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 系统全局配置管理入站契约：隔离系统配置持久化实体，仅暴露已脱敏视图、敏感凭据存在性摘要与局部字段补丁写入语义。
 */
public interface ManageSystemConfigUseCase {

    List<View> listMaskedConfigs();

    View getMaskedConfig(String key);

    void saveConfig(String key, String name, Map<String, Object> value, String description);

    default void saveConfig(String key, String name, Map<String, Object> value, String description, Long operatorUserId) {
        saveConfig(key, name, value, description);
    }

    record View(
            String configKey,
            String configName,
            Map<String, Object> configValue,
            String description,
            Set<String> configuredSecrets
    ) {
        public View {
            configuredSecrets = configuredSecrets == null ? Set.of() : Set.copyOf(configuredSecrets);
        }

        public View(
                String configKey,
                String configName,
                Map<String, Object> configValue,
                String description
        ) {
            this(configKey, configName, configValue, description, Set.of());
        }
    }
}
