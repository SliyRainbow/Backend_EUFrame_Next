package com.eypasoft.euframe.system.model.dto;

import com.eypasoft.euframe.system.entity.SysConfig;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.Map;

public final class SysConfigDTO {

    private SysConfigDTO() {
    }

    public record View(
            String configKey,
            String configName,
            Map<String, Object> configValue,
            String description
    ) {
        public static View from(SysConfig config) {
            return new View(
                    config.getConfigKey(),
                    config.getConfigName(),
                    config.getConfigValue(),
                    config.getDescription()
            );
        }
    }

    public record SaveRequest(
            @NotBlank @Size(max = 64) String configKey,
            @Size(max = 100) String configName,
            @NotNull @Size(max = 100) Map<String, Object> configValue,
            @Size(max = 500) String description
    ) {
    }
}
