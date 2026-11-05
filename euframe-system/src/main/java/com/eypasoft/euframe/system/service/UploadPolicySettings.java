package com.eypasoft.euframe.system.service;

import com.eypasoft.euframe.common.model.UploadCategory;
import com.eypasoft.euframe.common.model.UploadPolicy;

import java.util.Arrays;
import java.util.Collection;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * upload_policy：全局 extensionMode / extensions，按媒体类别配置 <key>MaxSizeMb。
 * 两种名单模式都在受支持格式内求值；站内图片共用 IMAGE 的规则。
 * 旧的分类名单保守合并为全局白名单，管理端下次保存时写入统一结构，无需改表或重写历史迁移。
 */
final class UploadPolicySettings {
    static final String CONFIG_KEY = "upload_policy";
    private static final String MODE_FIELD = "extensionMode";
    private static final String EXTENSIONS_FIELD = "extensions";
    private static final long MB = 1024L * 1024;
    private static final List<UploadCategory> SIZE_CATEGORIES = Arrays.stream(UploadCategory.values())
            .filter(category -> category != UploadCategory.SITE_IMAGE).toList();

    private UploadPolicySettings() {
    }

    static Set<String> fields() {
        Set<String> fields = new LinkedHashSet<>(List.of(MODE_FIELD, EXTENSIONS_FIELD));
        SIZE_CATEGORIES.forEach(category -> fields.add(maxSizeField(category)));
        return Set.copyOf(fields);
    }

    private static String maxSizeField(UploadCategory category) {
        return category.key() + "MaxSizeMb";
    }

    /** 只校验本次提交的字段，配置补丁在持有数据库行锁时合并。 */
    static Map<String, Object> normalize(Map<String, Object> value) {
        Map<String, Object> normalized = new LinkedHashMap<>(value);
        if (value.containsKey(MODE_FIELD)) normalized.put(MODE_FIELD, extensionMode(value.get(MODE_FIELD)).name());
        if (value.containsKey(EXTENSIONS_FIELD)) {
            normalized.put(EXTENSIONS_FIELD, extensions(value.get(EXTENSIONS_FIELD)));
        }
        for (UploadCategory category : SIZE_CATEGORIES) {
            String field = maxSizeField(category);
            if (value.containsKey(field)) normalized.put(field, maxBytes(category, value.get(field)) / MB);
        }
        return normalized;
    }

    /**
     * 管理端与运行时共用同一配置解释。返回新 Map，不修改数据库实体或缓存中的原始配置。
     * 非法名单显示为关闭上传；非法大小保留原值，供管理端指出需要修复的字段。
     */
    static Map<String, Object> forEditing(Map<String, Object> config) {
        Objects.requireNonNull(config, "upload configuration is unavailable");
        Selection selection = readSelection(config);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put(MODE_FIELD, selection.mode().name());
        result.put(EXTENSIONS_FIELD, selection.extensions());
        for (UploadCategory category : SIZE_CATEGORIES) {
            String field = maxSizeField(category);
            if (config.containsKey(field)) result.put(field, config.get(field));
        }
        // 首次转换旧配置时采用两条图片限制中更严格的值，避免自动放宽已有约束。
        // 写入全局配置后只读取 imageMaxSizeMb，退役的站内小图字段不再生效。
        String legacyImageSize = maxSizeField(UploadCategory.SITE_IMAGE);
        if (!hasGlobalSelection(config) && config.containsKey(legacyImageSize)) {
            String imageSize = maxSizeField(UploadCategory.IMAGE);
            try {
                long imageLimit = config.containsKey(imageSize)
                        ? maxBytes(UploadCategory.IMAGE, config.get(imageSize)) : UploadCategory.IMAGE.defaultMaxBytes();
                long legacyLimit = maxBytes(UploadCategory.IMAGE, config.get(legacyImageSize));
                result.put(imageSize, Math.min(imageLimit, legacyLimit) / MB);
            } catch (IllegalArgumentException invalid) {
                result.put(imageSize, 0L);
            }
        }
        return result;
    }

    static UploadPolicy read(Map<String, Object> config) {
        Map<String, Object> normalized = forEditing(config);
        Selection selection = new Selection(extensionMode(normalized.get(MODE_FIELD)),
                extensions(normalized.get(EXTENSIONS_FIELD)));
        Map<UploadCategory, UploadPolicy.Rule> rules = new EnumMap<>(UploadCategory.class);
        for (UploadCategory category : SIZE_CATEGORIES) {
            List<String> allowed = category.defaultExtensions().stream().filter(selection::allows).toList();
            try {
                String field = maxSizeField(category);
                long limit = normalized.containsKey(field) ? maxBytes(category, normalized.get(field)) : category.defaultMaxBytes();
                rules.put(category, new UploadPolicy.Rule(allowed, limit));
            } catch (IllegalArgumentException invalid) {
                rules.put(category, new UploadPolicy.Rule(List.of(), category.defaultMaxBytes()));
            }
        }
        return new UploadPolicy(rules);
    }

    private static boolean hasGlobalSelection(Map<String, Object> config) {
        return config.containsKey(MODE_FIELD) || config.containsKey(EXTENSIONS_FIELD);
    }

    private static Selection readSelection(Map<String, Object> config) {
        if (!hasGlobalSelection(config)) return legacySelection(config);
        try {
            ExtensionMode mode = config.containsKey(MODE_FIELD) ? extensionMode(config.get(MODE_FIELD)) : ExtensionMode.ALLOWLIST;
            List<String> selected = config.containsKey(EXTENSIONS_FIELD) ? extensions(config.get(EXTENSIONS_FIELD))
                    : mode == ExtensionMode.BLOCKLIST ? List.of() : UploadCategory.supportedExtensions();
            return new Selection(mode, selected);
        } catch (IllegalArgumentException invalid) {
            return new Selection(ExtensionMode.ALLOWLIST, List.of());
        }
    }

    /** 同一后缀若曾在任一用途禁用，转换后也不自动放行。 */
    private static Selection legacySelection(Map<String, Object> config) {
        Set<String> allowed = new LinkedHashSet<>(UploadCategory.supportedExtensions());
        for (UploadCategory category : UploadCategory.values()) {
            String field = category.key() + "Extensions";
            if (!config.containsKey(field)) continue;
            List<String> selected;
            try {
                selected = category.normalizeExtensions(extensionValues(config.get(field)));
            } catch (IllegalArgumentException invalid) {
                selected = List.of();
            }
            Set<String> rejected = new LinkedHashSet<>(category.defaultExtensions());
            rejected.removeAll(selected);
            allowed.removeAll(rejected);
        }
        return new Selection(ExtensionMode.ALLOWLIST, List.copyOf(allowed));
    }

    private static ExtensionMode extensionMode(Object raw) {
        if (raw instanceof String value) {
            try {
                return ExtensionMode.valueOf(value.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ignored) {
                // Report an administrator-facing setting name.
            }
        }
        throw new InvalidPolicy("upload.policy_mode_invalid", "格式模式必须是白名单或黑名单");
    }

    private static List<String> extensions(Object raw) {
        try {
            return UploadCategory.normalizeSupportedExtensions(extensionValues(raw));
        } catch (IllegalArgumentException invalid) {
            throw new InvalidPolicy("upload.policy_extensions_invalid", "全局格式名单无效：" + invalid.getMessage(),
                    String.join(", ", UploadCategory.supportedExtensions()));
        }
    }

    private static List<String> extensionValues(Object raw) {
        if (!(raw instanceof Collection<?> items) || !items.stream().allMatch(String.class::isInstance)) {
            throw new IllegalArgumentException("格式必须是扩展名列表");
        }
        return items.stream().map(String.class::cast).toList();
    }

    private static long maxBytes(UploadCategory category, Object raw) {
        if (!(raw instanceof Number number) || number.doubleValue() != number.longValue()) {
            throw new InvalidPolicy("upload.policy_size_integer", label(category) + "的大小上限必须是整数（MB）", category.key());
        }
        try {
            return category.maxBytesFromMegabytes(number.longValue());
        } catch (IllegalArgumentException outOfRange) {
            throw new InvalidPolicy("upload.policy_size_range", label(category) + "的大小上限应在 " + outOfRange.getMessage() + " 之间",
                    category.key(), category.ceilingMegabytes());
        }
    }

    private static String label(UploadCategory category) {
        return switch (category) {
            case IMAGE, SITE_IMAGE -> "图片";
            case VIDEO -> "视频";
            case AUDIO -> "音频";
            case SUBTITLE -> "字幕";
            case LYRICS -> "歌词";
            case ARCHIVE -> "游戏资源";
            case DOCUMENT -> "文档";
        };
    }

    private enum ExtensionMode { ALLOWLIST, BLOCKLIST }

    static final class InvalidPolicy extends IllegalArgumentException {
        private final String messageKey;
        private final Object[] arguments;

        InvalidPolicy(String messageKey, String message, Object... arguments) {
            super(message);
            this.messageKey = messageKey;
            this.arguments = arguments.clone();
        }

        com.eypasoft.euframe.common.exception.BusinessException asBusinessException() {
            return new com.eypasoft.euframe.common.exception.BusinessException(400, messageKey, getMessage(), arguments);
        }
    }

    private record Selection(ExtensionMode mode, List<String> extensions) {
        boolean allows(String extension) {
            return mode == ExtensionMode.ALLOWLIST ? extensions.contains(extension) : !extensions.contains(extension);
        }
    }
}
