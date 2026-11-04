package com.eypasoft.euframe.system.service;

import com.eypasoft.euframe.common.model.UploadCategory;
import com.eypasoft.euframe.common.model.UploadPolicy;

import java.util.Collection;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * 配置组 {@code upload_policy}：每个上传类别两个字段——{@code <key>Extensions}（扩展名数组）
 * 与 {@code <key>MaxSizeMb}（整数 MB）。
 *
 * <p>保存时严格：清单外的格式、越界的大小都拒绝，并告诉管理员是哪一类出的错。
 * 读取时宽松：某个字段读到坏值只让那一类退回缺省，不牵连其它类别。</p>
 */
final class UploadPolicySettings {
    static final String CONFIG_KEY = "upload_policy";

    private UploadPolicySettings() {
    }

    static Set<String> fields() {
        Set<String> fields = new LinkedHashSet<>();
        for (UploadCategory category : UploadCategory.values()) {
            fields.add(extensionsField(category));
            fields.add(maxSizeField(category));
        }
        return Set.copyOf(fields);
    }

    static String extensionsField(UploadCategory category) {
        return category.key() + "Extensions";
    }

    static String maxSizeField(UploadCategory category) {
        return category.key() + "MaxSizeMb";
    }

    /**
     * 保存前规范化提交的字段：扩展名小写、去重、按清单排序，大小存成整数 MB。
     * 只处理出现的字段——配置保存是按字段合并的。
     *
     * @throws IllegalArgumentException 不合法，消息直接给管理员看
     */
    static Map<String, Object> normalize(Map<String, Object> value) {
        Map<String, Object> normalized = new LinkedHashMap<>(value);
        for (UploadCategory category : UploadCategory.values()) {
            Object extensions = value.get(extensionsField(category));
            if (extensions != null) normalized.put(extensionsField(category), extensions(category, extensions));
            Object maxSize = value.get(maxSizeField(category));
            if (maxSize != null) normalized.put(maxSizeField(category), maxBytes(category, maxSize) / (1024 * 1024));
        }
        return normalized;
    }

    static UploadPolicy read(Map<String, Object> config) {
        Map<UploadCategory, UploadPolicy.Rule> rules = new EnumMap<>(UploadCategory.class);
        for (UploadCategory category : UploadCategory.values()) {
            UploadPolicy.Rule defaults = UploadPolicy.Rule.defaults(category);
            Object extensions = config.get(extensionsField(category));
            Object maxSize = config.get(maxSizeField(category));
            rules.put(category, new UploadPolicy.Rule(
                    extensions == null ? defaults.extensions() : orDefault(() -> extensions(category, extensions), defaults.extensions()),
                    maxSize == null ? defaults.maxBytes() : orDefault(() -> maxBytes(category, maxSize), defaults.maxBytes())));
        }
        return new UploadPolicy(rules);
    }

    private static <T> T orDefault(Supplier<T> parse, T fallback) {
        try {
            return parse.get();
        } catch (IllegalArgumentException invalid) {
            return fallback;
        }
    }

    private static List<String> extensions(UploadCategory category, Object raw) {
        if (!(raw instanceof Collection<?> items) || !items.stream().allMatch(String.class::isInstance)) {
            throw new IllegalArgumentException(label(category) + "的格式必须是扩展名列表");
        }
        try {
            return category.normalizeExtensions(items.stream().map(String.class::cast).toList());
        } catch (IllegalArgumentException unknown) {
            throw new IllegalArgumentException(label(category) + "不支持这些格式：" + unknown.getMessage());
        }
    }

    private static long maxBytes(UploadCategory category, Object raw) {
        if (!(raw instanceof Number number) || number.doubleValue() != number.longValue()) {
            throw new IllegalArgumentException(label(category) + "的大小上限必须是整数（MB）");
        }
        try {
            return category.maxBytesFromMegabytes(number.longValue());
        } catch (IllegalArgumentException outOfRange) {
            throw new IllegalArgumentException(label(category) + "的大小上限应在 " + outOfRange.getMessage() + " 之间");
        }
    }

    private static String label(UploadCategory category) {
        return switch (category) {
            case IMAGE -> "图片";
            case VIDEO -> "视频";
            case AUDIO -> "音频";
            case SUBTITLE -> "字幕";
            case LYRICS -> "歌词";
            case ARCHIVE -> "游戏资源";
            case DOCUMENT -> "文档";
            case SITE_IMAGE -> "站内小图";
        };
    }
}
