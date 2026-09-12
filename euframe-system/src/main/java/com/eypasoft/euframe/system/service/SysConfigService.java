package com.eypasoft.euframe.system.service;

import com.eypasoft.euframe.system.entity.SysConfig;
import com.eypasoft.euframe.system.model.dto.SysConfigDTO;
import com.eypasoft.euframe.system.repository.SysConfigRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.List;

@Slf4j
@Service
public class SysConfigService {

    private final SysConfigRepository sysConfigRepository;

    public SysConfigService(SysConfigRepository sysConfigRepository) {
        this.sysConfigRepository = sysConfigRepository;
    }

    /**
     * 敏感字段登记表：configKey -> 该组内不可外泄/不可回读的字段名。
     * 这些字段读取时一律打码（置空），保存时若入参为空则保留库中既有值（"留空表示不修改"）。
     */
    public static final Map<String, Set<String>> SENSITIVE_FIELDS = Map.of(
            "mail_config", Set.of("smtpPassword"),
            "oauth_config", Set.of("qqAppKey")
    );

    private static final Map<String, Set<String>> ALLOWED_FIELDS = Map.of(
            "site_basic", Set.of("siteName", "siteUrl", "logoUrl", "faviconUrl", "slogan", "description", "keywords", "icpBeian", "policeBeian", "copyright", "contactEmail"),
            "feature_modules", Set.of("video", "music", "gallery", "literature", "games", "community", "market", "search"),
            "user_policy", Set.of("allowRegistration", "requireEmailVerification", "allowGuestBrowse", "allowChangeUsername", "defaultRole", "usernameMinLength", "passwordMinLength", "defaultAvatarUrl"),
            "content_policy", Set.of("requireReviewBeforePublish", "allowComments", "commentRequireReview", "allowDanmaku", "sensitiveWords", "maxUploadSizeMb", "allowedFileTypes", "guestViewerRating", "defaultViewerRating"),
            "community_policy", Set.of("allowNewThreads", "threadRequireReview", "allowGuestView", "dailyPostLimit", "minLevelToPost"),
            "mall_policy", Set.of("mallEnabled", "currencySymbol", "pointsPerCurrency", "allowPointsPayment", "minWithdrawAmount", "shippingFee"),
            "mail_config", Set.of("smtpHost", "smtpPort", "smtpUsername", "smtpPassword", "fromAddress", "fromName", "useSsl"),
            "announcement", Set.of("maintenanceMode", "maintenanceNotice", "announcementEnabled", "announcementText", "announcementLevel"),
            "oauth_config", Set.of("qqEnabled", "qqAppId", "qqAppKey", "qqRedirectUri"),
            "download_policy", Set.of("requireLogin", "userPerMinute", "userPerHour", "passPerMinute", "passPerHour", "ipPerHour")
    );

    public static Set<String> allowedFields(String key) {
        return ALLOWED_FIELDS.getOrDefault(key, Set.of());
    }

    private static final Set<String> BOOLEAN_FIELDS = Set.of(
            "video", "music", "gallery", "literature", "games", "community", "market", "search",
            "allowRegistration", "requireEmailVerification", "allowGuestBrowse", "allowChangeUsername",
            "requireReviewBeforePublish", "allowComments", "commentRequireReview", "allowDanmaku",
            "allowNewThreads", "threadRequireReview", "allowGuestView",
            "mallEnabled", "allowPointsPayment", "useSsl",
            "maintenanceMode", "announcementEnabled", "qqEnabled",
            "requireLogin"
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

    @Transactional(readOnly = true)
    public List<SysConfigDTO.View> listMaskedConfigs() {
        return sysConfigRepository.findAll().stream()
                .map(this::maskSensitive)
                .map(SysConfigDTO.View::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public SysConfigDTO.View getMaskedConfig(String key) {
        return sysConfigRepository.findById(key)
                .map(this::maskSensitive)
                .map(SysConfigDTO.View::from)
                .orElse(null);
    }

    /**
     * 获取指定配置的值 (返回Map)。仅缓存内部配置原值，控制器返回前仍会独立脱敏。
     *
     * <p>调用方必须从外部调用本方法（如 RuntimeSettingsProviderImpl、SystemSettingsService），
     * 缓存才会生效。类内部的其它方法直接调用它会绕过 Spring 代理，{@code @Cacheable} 不起作用 ——
     * 早先的 {@code getConfigItem(key, itemKey)} 就是这样一个内部包装，已因无人调用而删除。
     * 若将来确有取单字段的需要，请让调用方自己 {@code getConfig(key).get(itemKey)}，
     * 而不是在本类里再包一层。</p>
     */
    @Cacheable(cacheNames = "system-config", key = "#key", sync = true)
    @Transactional(readOnly = true)
    public Map<String, Object> getConfig(String key) {
        return sysConfigRepository.findById(key)
                .map(SysConfig::getConfigValue)
                .orElse(Collections.emptyMap());
    }

    /**
     * 更新或保存配置
     */
    @Transactional
    @CacheEvict(cacheNames = "system-config", key = "#key")
    public void saveConfig(String key, String name, Map<String, Object> value, String desc) {
        validate(key, value);
        value = new LinkedHashMap<>(value);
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

    private void validate(String key, Map<String, Object> value) {
        Set<String> allowed = ALLOWED_FIELDS.get(key);
        if (allowed == null || value == null) throw new IllegalArgumentException("不支持的配置项");
        if (!allowed.containsAll(value.keySet())) throw new IllegalArgumentException("配置包含未知字段");
        for (Map.Entry<String, Object> e : value.entrySet()) {
            Object v = e.getValue();
            if (v instanceof String s && s.length() > 4000) throw new IllegalArgumentException("配置值过长");
            String f = e.getKey();
            if (BOOLEAN_FIELDS.contains(f) && !(v instanceof Boolean))
                throw new IllegalArgumentException("开关字段必须为布尔值");
            if ((f.endsWith("Url") || f.endsWith("Uri") || f.equals("siteUrl") || f.equals("cdnDomain")) && v != null && !String.valueOf(v).isBlank()) {
                try { java.net.URI uri = java.net.URI.create(String.valueOf(v)); if (!("http".equals(uri.getScheme()) || "https".equals(uri.getScheme()))) throw new Exception(); }
                catch (Exception ex) { throw new IllegalArgumentException("URL 必须使用 http 或 https"); }
            }
        }
        Object level = value.get("announcementLevel");
        if (level != null && !Set.of("info", "warning", "critical").contains(String.valueOf(level))) throw new IllegalArgumentException("公告级别无效");
        Object role = value.get("defaultRole");
        if (role != null && !Set.of("USER", "EDITOR").contains(String.valueOf(role))) throw new IllegalArgumentException("默认角色无效");
        // 分级门禁的两个层级字段：白名单校验，防止写入无法解析的值让门禁静默退回缺省
        for (String field : List.of("guestViewerRating", "defaultViewerRating")) {
            Object rating = value.get(field);
            if (rating != null && !Set.of("GENERAL", "TEEN", "MATURE", "ADULT").contains(String.valueOf(rating))) {
                throw new IllegalArgumentException("内容分级值无效");
            }
        }
    }
}
