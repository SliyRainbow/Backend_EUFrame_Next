package com.eypasoft.euframe.system.entity;

import com.eypasoft.euframe.common.utils.JsonMapConverter;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.util.Map;

/**
 * 全局系统配置表
 * 存储如: 网站名称, LOGO, SEO关键词, 备案号, 注册开关等
 */
@Getter
@Setter
@Entity
@Table(schema = "system", name = "configuration")
public class SysConfig {

    /**
     * 配置键 (唯一标识)
     * 例如: "site_basic", "oss_config", "mail_config"
     */
    @Id
    @Column(name = "config_key", nullable = false, unique = true)
    private String configKey;

    /**
     * 配置名称 (用于后台显示)
     * 例如: "网站基础设置"
     */
    @Column(name = "config_name")
    private String configName;

    /**
     * 配置值 (JSON对象)
     * 数据库存储: {"siteName":"EUFrame","allowReg":true}
     * Java实体: Map<String, Object>
     */
    @Convert(converter = JsonMapConverter.class)
    @Column(name = "config_value", columnDefinition = "TEXT")
    private Map<String, Object> configValue;

    @Column(name = "encrypted_secrets", nullable = false, columnDefinition = "TEXT")
    private String encryptedSecrets = "";

    /**
     * 备注说明
     */
    private String description;
}
