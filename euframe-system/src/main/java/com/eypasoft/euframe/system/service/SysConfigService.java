package com.eypasoft.euframe.system.service;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider.EpaySettings;
import com.eypasoft.euframe.system.entity.SysConfig;
import com.eypasoft.euframe.system.model.dto.SysConfigDTO;
import com.eypasoft.euframe.system.repository.SysConfigRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.List;
import org.springframework.cache.annotation.CacheConfig;

@Slf4j
@Service
@CacheConfig(cacheResolver = "revisionCacheResolver")
public class SysConfigService {

    private final SysConfigRepository sysConfigRepository;
    private final SystemConfigurationSecrets secrets;

    public SysConfigService(SysConfigRepository sysConfigRepository, SystemConfigurationSecrets secrets) {
        this.sysConfigRepository = sysConfigRepository;
        this.secrets = secrets;
    }

    /**
     * 敏感字段登记表：configKey -> 该组内不可外泄/不可回读的字段名。
     * 这些字段读取时一律打码（置空），保存时若入参为空则保留库中既有值（"留空表示不修改"）。
     */
    public static final Map<String, Set<String>> SENSITIVE_FIELDS = SystemConfigurationSecrets.FIELDS;

    private static final Map<String, Set<String>> ALLOWED_FIELDS = Map.ofEntries(
            Map.entry("site_basic", Set.of("siteName", "siteUrl", "logoUrl", "faviconUrl", "slogan", "description",
                    "keywords", "icpBeian", "policeBeian", "copyright", "contactEmail")),
            Map.entry(SiteQuotesSettings.CONFIG_KEY, Set.of("enabled", "entries")),
            Map.entry("feature_modules", Set.of("video", "music", "gallery", "literature", "games", "community", "market", "search")),
            Map.entry("user_policy", Set.of("allowRegistration", "requireEmailVerification", "allowGuestBrowse",
                    "allowChangeUsername", "defaultRole", "usernameMinLength", "passwordMinLength", "defaultAvatarUrl")),
            Map.entry("content_policy", Set.of("requireReviewBeforePublish", "allowComments", "commentRequireReview",
                    "allowDanmaku", "sensitiveWords")),
            Map.entry("community_policy", Set.of("allowNewThreads", "threadRequireReview", "allowGuestView", "dailyPostLimit", "minLevelToPost")),
            // 货币符号、积分兑换比例、全站运费已退役：只收人民币、积分与现金是两种独立的价格、运费由各店自定
            Map.entry("mall_policy", Set.of("mallEnabled", "allowPointsPayment", "minWithdrawAmount", "requireProductReview")),
            Map.entry("mall_payment", Set.of("epayEnabled", "epayGateway", "epayPid", "epayMerchantPrivateKey", "epayPlatformPublicKey",
                    "epayAlipayEnabled", "epayWechatEnabled", "rechargePresetAmounts", "rechargeNotice")),
            Map.entry(MailSettings.CONFIG_KEY, Set.of("mailEnabled", "smtpHost", "smtpPort", "smtpSecurity", "smtpAuth",
                    "smtpUsername", "smtpPassword", "fromAddress", "fromName", "subjectPrefix", "footerText")),
            Map.entry("announcement", Set.of("maintenanceMode", "maintenanceNotice", "announcementEnabled", "announcementText", "announcementLevel")),
            Map.entry("oauth_config", Set.of("qqEnabled", "qqAppId", "qqAppKey", "qqRedirectUri")),
            Map.entry("download_policy", Set.of("requireLogin", "userPerMinute", "userPerHour", "passPerMinute", "passPerHour", "ipPerHour", "linkHosts")),
            Map.entry(UploadPolicySettings.CONFIG_KEY, UploadPolicySettings.fields())
    );

    public static Set<String> allowedFields(String key) {
        return ALLOWED_FIELDS.getOrDefault(key, Set.of());
    }

    private static final Set<String> BOOLEAN_FIELDS = Set.of(
            "video", "music", "gallery", "literature", "games", "community", "market", "search",
            "allowRegistration", "requireEmailVerification", "allowGuestBrowse", "allowChangeUsername",
            "requireReviewBeforePublish", "allowComments", "commentRequireReview", "allowDanmaku",
            "allowNewThreads", "threadRequireReview", "allowGuestView",
            "mallEnabled", "allowPointsPayment", "requireProductReview", "epayEnabled", "epayAlipayEnabled", "epayWechatEnabled", "mailEnabled", "smtpAuth",
            "maintenanceMode", "announcementEnabled", "qqEnabled",
            "requireLogin"
    );

    /** 最低提现额的上限：再高就等于不让提现了。 */
    private static final BigDecimal MAX_MIN_WITHDRAW_AMOUNT = BigDecimal.valueOf(100_000);

    /** 金额：JSON 数字、大于 0、至多两位小数、不超过上限。 */
    private static boolean isMoney(Object raw, BigDecimal max) {
        if (!(raw instanceof Number)) return false;
        try {
            BigDecimal amount = new BigDecimal(raw.toString());
            return amount.signum() > 0 && amount.compareTo(max) <= 0 && amount.stripTrailingZeros().scale() <= 2;
        } catch (NumberFormatException notFinite) {
            return false;
        }
    }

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
                .map(this::configurationView)
                .toList();
    }

    @Transactional(readOnly = true)
    public SysConfigDTO.View getMaskedConfig(String key) {
        return sysConfigRepository.findById(key)
                .map(this::configurationView)
                .orElse(null);
    }

    private SysConfigDTO.View configurationView(SysConfig config) {
        SysConfigDTO.View view = SysConfigDTO.View.from(maskSensitive(config));
        if (!UploadPolicySettings.CONFIG_KEY.equals(view.configKey())) return view;
        return new SysConfigDTO.View(view.configKey(), view.configName(),
                UploadPolicySettings.forEditing(view.configValue() == null ? Map.of() : view.configValue()), view.description());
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
        value = UploadPolicySettings.CONFIG_KEY.equals(key) ? uploadRules(value) : new LinkedHashMap<>(value);
        if ("mall_payment".equals(key)) {
            var recharge = RechargeDisplaySettings.read(value);
            if (value.containsKey("rechargePresetAmounts")) value.put("rechargePresetAmounts", recharge.presetAmounts());
            if (value.containsKey("rechargeNotice")) value.put("rechargeNotice", recharge.notice());
        }
        if (SiteQuotesSettings.CONFIG_KEY.equals(key) && value.containsKey("entries")) {
            value.put("entries", SiteQuotesSettings.read(value).entries().stream()
                    .map(entry -> Map.of("text", entry.text(), "source", entry.source())).toList());
        }
        SysConfig config = sysConfigRepository.findByIdForUpdate(key).orElse(new SysConfig());
        // All callers submit patches. Merge under the row lock, including the two
        // announcement views and fields omitted by older clients.
        Map<String, Object> current = config.getConfigValue() == null ? Map.of() : config.getConfigValue();
        Map<String, Object> merged = UploadPolicySettings.CONFIG_KEY.equals(key)
                ? UploadPolicySettings.forEditing(current) : new LinkedHashMap<>(current);
        merged.putAll(value);
        // 已下线的字段（如早先只做展示的 maxUploadSizeMb）随下一次保存清掉，库里不留看似生效的旧值
        merged.keySet().retainAll(ALLOWED_FIELDS.get(key));
        value = merged;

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

        // 先校验再写：校验不过时库里读出来的这一行保持原样
        requireMailWhileVerificationRequired(key, config, value);
        config.setConfigKey(key);
        secrets.protect(config, value);
        if (name != null) config.setConfigName(name);
        if (desc != null) config.setDescription(desc);

        sysConfigRepository.save(config);
        log.info("系统配置已更新: {}", key);
    }

    /**
     * 注册要验证邮箱时邮件必须发得出去：先把邮件配好才能打开这个开关，开着的时候也不能把邮件停掉。
     * 否则新用户永远收不到验证码，注册入口实际上就关了。
     */
    private void requireMailWhileVerificationRequired(String key, SysConfig current, Map<String, Object> next) {
        if ("user_policy".equals(key)) {
            if (Boolean.TRUE.equals(next.get("requireEmailVerification")) && !savedMail().configured()) {
                throw new BusinessException("请先在「邮件」里开启发信并填好服务器与发件地址，再打开注册邮箱验证");
            }
        } else if (MailSettings.CONFIG_KEY.equals(key) && verificationRequired()) {
            // 密码留空表示沿用已存的那个
            Object submitted = next.get(MailSettings.PASSWORD_FIELD);
            String password = submitted instanceof String text && !text.isBlank() ? text
                    : current.getEncryptedSecrets() == null ? "" : secrets.secret(current, MailSettings.PASSWORD_FIELD);
            if (!MailSettings.read(next, password).configured()) {
                throw new BusinessException("注册需要验证邮箱，邮件发送不能停用、必填项不能留空；请先在「用户策略」里关闭注册邮箱验证");
            }
        }
    }

    private MailSettings savedMail() {
        return sysConfigRepository.findById(MailSettings.CONFIG_KEY)
                .map(saved -> MailSettings.read(saved.getConfigValue(), secrets.secret(saved, MailSettings.PASSWORD_FIELD)))
                .orElseGet(() -> MailSettings.read(Map.of(), ""));
    }

    private boolean verificationRequired() {
        return sysConfigRepository.findById("user_policy")
                .map(saved -> saved.getConfigValue() != null && Boolean.TRUE.equals(saved.getConfigValue().get("requireEmailVerification")))
                .orElse(false);
    }

    private static Map<String, Object> uploadRules(Map<String, Object> value) {
        try {
            return UploadPolicySettings.normalize(value);
        } catch (UploadPolicySettings.InvalidPolicy invalid) {
            throw invalid.asBusinessException();
        } catch (IllegalArgumentException invalid) {
            throw new BusinessException(400, "upload.policy_invalid", invalid.getMessage());
        }
    }

    /** 邮件设置：进邮件头的字段不能带换行，端口、加密方式、发件地址要能直接用 */
    private static void validateMail(Map<String, Object> value) {
        Object port = value.get("smtpPort");
        if (port != null && (!(port instanceof Number n) || n.doubleValue() != n.longValue() || n.longValue() < 1 || n.longValue() > 65_535)) {
            throw new BusinessException("SMTP 端口必须是 1 至 65535 的整数");
        }
        Object security = value.get("smtpSecurity");
        if (security != null && !Set.of("SSL", "STARTTLS", "NONE").contains(String.valueOf(security))) {
            throw new BusinessException("加密方式无效");
        }
        Object host = value.get("smtpHost");
        if (host != null && (String.valueOf(host).length() > 255 || String.valueOf(host).trim().chars().anyMatch(Character::isWhitespace))) {
            throw new BusinessException("SMTP 服务器地址格式不正确");
        }
        Object from = value.get("fromAddress");
        if (from != null && !String.valueOf(from).isBlank() && !MailSettings.isAddress(String.valueOf(from).trim())) {
            throw new BusinessException("发件人邮箱格式不正确");
        }
        for (Map.Entry<String, Integer> field : Map.of("fromName", MailSettings.MAX_FROM_NAME_LENGTH,
                "subjectPrefix", MailSettings.MAX_PREFIX_LENGTH).entrySet()) {
            Object text = value.get(field.getKey());
            if (text == null) continue;
            String raw = String.valueOf(text);
            if (raw.length() > field.getValue()) throw new BusinessException("发件人名称与标题前缀最长 " + field.getValue() + " 字");
            if (raw.contains("\n") || raw.contains("\r")) throw new BusinessException("发件人名称与标题前缀不能换行");
        }
        Object footer = value.get("footerText");
        if (footer != null && String.valueOf(footer).length() > MailSettings.MAX_FOOTER_LENGTH) {
            throw new BusinessException("邮件底部附加内容最长 " + MailSettings.MAX_FOOTER_LENGTH + " 字");
        }
    }

    private static boolean isRsaPaymentKey(String field) {
        return field.equals("epayMerchantPrivateKey") || field.equals("epayPlatformPublicKey");
    }

    private void validate(String key, Map<String, Object> value) {
        Set<String> allowed = ALLOWED_FIELDS.get(key);
        if (allowed == null || value == null) throw new BusinessException("不支持的配置项");
        if (!allowed.containsAll(value.keySet())) throw new BusinessException("配置包含未知字段");
        if (SiteQuotesSettings.CONFIG_KEY.equals(key)) SiteQuotesSettings.validate(value);
        for (Map.Entry<String, Object> e : value.entrySet()) {
            Object v = e.getValue();
            if (v instanceof String s && s.length() > (isRsaPaymentKey(e.getKey()) ? 16_384 : 4000)) throw new BusinessException("配置值过长");
            String f = e.getKey();
            if (BOOLEAN_FIELDS.contains(f) && !(v instanceof Boolean))
                throw new BusinessException("开关字段必须为布尔值");
            if ((f.endsWith("Url") || f.endsWith("Uri") || f.equals("siteUrl") || f.equals("cdnDomain")) && v != null && !String.valueOf(v).isBlank()) {
                boolean web;
                try {
                    String scheme = java.net.URI.create(String.valueOf(v)).getScheme();
                    web = "http".equals(scheme) || "https".equals(scheme);
                } catch (IllegalArgumentException invalid) {
                    web = false;
                }
                if (!web) throw new BusinessException("URL 必须使用 http 或 https");
            }
        }
        // 支付网关要求 HTTPS（回环测试地址除外），传输安全与 RSA 报文验证同时生效。
        for (String field : java.util.List.of("epayMerchantPrivateKey", "epayPlatformPublicKey")) {
            Object raw = value.get(field);
            if (raw instanceof String text && !text.isBlank()) {
                try {
                    if (field.equals("epayMerchantPrivateKey")) com.eypasoft.euframe.common.utils.RsaKeyMaterial.privateKey(text);
                    else com.eypasoft.euframe.common.utils.RsaKeyMaterial.publicKey(text);
                } catch (IllegalArgumentException invalid) {
                    throw new BusinessException(400, "commerce.payment.invalid_rsa_key", "RSA 密钥格式无效，至少需要 2048 位");
                }
            }
        }
        Object gateway = value.get("epayGateway");
        if (gateway != null && !String.valueOf(gateway).isBlank()
                && !EpaySettings.isSecureGateway(String.valueOf(gateway))) {
            throw new BusinessException("支付网关必须是 https 地址（本机回环地址可用 http），且不能带账号密码、查询参数或 # 片段");
        }
        Object level = value.get("announcementLevel");
        if (level != null && !Set.of("info", "warning", "critical").contains(String.valueOf(level))) throw new BusinessException("公告级别无效");
        Object maintenanceNotice = value.get("maintenanceNotice");
        if (maintenanceNotice != null && (!(maintenanceNotice instanceof String noticeText) || noticeText.length() > 1000)) {
            throw new BusinessException("维护公告不能超过 1000 个字符");
        }
        Object role = value.get("defaultRole");
        if (role != null && !Set.of("USER", "EDITOR").contains(String.valueOf(role))) throw new BusinessException("默认角色无效");
        validateBoundedInt(value, "usernameMinLength", 3, 20, "用户名最小长度必须是 3 至 20 的整数");
        validateBoundedInt(value, "passwordMinLength", 6, 32, "密码最小长度必须是 6 至 32 的整数");
        validateBoundedInt(value, "dailyPostLimit", 0, 10_000, "每日发帖上限必须是 0 至 10000 的整数");
        validateBoundedInt(value, "minLevelToPost", 0, 100, "发帖最低等级必须是 0 至 100 的整数");
        Object sensitiveWords = value.get("sensitiveWords");
        if (sensitiveWords != null) {
            if (!(sensitiveWords instanceof String rawWords)) {
                throw new BusinessException("敏感词配置必须为文本");
            }
            String[] words = rawWords.split("[,，\\r\\n]+");
            int nonEmpty = 0;
            for (String word : words) {
                String trimmed = word.strip();
                if (trimmed.isEmpty()) continue;
                if (trimmed.length() > 64) {
                    throw new BusinessException("单个敏感词长度不能超过 64 个字符");
                }
                nonEmpty++;
            }
            if (nonEmpty > 500) {
                throw new BusinessException("敏感词数量最多支持 500 个");
            }
        }
        for (String field : List.of("userPerMinute", "userPerHour", "passPerMinute", "passPerHour", "ipPerHour")) {
            Object raw = value.get(field);
            if (raw != null && (!(raw instanceof Number n) || n.doubleValue() != n.longValue()
                    || n.longValue() < 1 || n.longValue() > 1_000_000)) {
                throw new BusinessException("下载频率必须为 1 至 1000000 的整数");
            }
        }
        Object minWithdraw = value.get("minWithdrawAmount");
        if (minWithdraw != null && !isMoney(minWithdraw, MAX_MIN_WITHDRAW_AMOUNT)) {
            throw new BusinessException("最低提现额必须在 0.01 至 " + MAX_MIN_WITHDRAW_AMOUNT.toPlainString()
                    + " 元之间，最多两位小数");
        }
        Object linkHosts = value.get("linkHosts");
        if (linkHosts != null) {
            if (!(linkHosts instanceof String text)) throw new BusinessException("网盘域名白名单必须是文本");
            try {
                DownloadLinkHosts.parse(text);
            } catch (IllegalArgumentException invalid) {
                throw new BusinessException("网盘域名格式不正确：" + invalid.getMessage());
            }
        }
        validateMail(value);

    }

    private static void validateBoundedInt(Map<String, Object> value, String field, int min, int max, String message) {
        Object raw = value.get(field);
        if (raw == null) {
            return;
        }
        if (!(raw instanceof Number n) || n.doubleValue() != n.longValue()
                || n.longValue() < min || n.longValue() > max) {
            throw new BusinessException(message);
        }
    }
}
