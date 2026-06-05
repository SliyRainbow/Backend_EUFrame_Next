package com.eypasoft.euframe.system.service;

import com.eypasoft.euframe.system.entity.SysConfig;
import com.eypasoft.euframe.system.repository.SysConfigRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collections;
import java.util.Map;

@Slf4j
@Service
public class SysConfigService {

    @Autowired
    private SysConfigRepository sysConfigRepository;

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

        config.setConfigKey(key);
        config.setConfigValue(value);
        if (name != null) config.setConfigName(name);
        if (desc != null) config.setDescription(desc);

        sysConfigRepository.save(config);
        log.info("系统配置已更新: {}", key);
    }
}
