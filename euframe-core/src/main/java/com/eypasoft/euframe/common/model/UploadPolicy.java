package com.eypasoft.euframe.common.model;

import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 管理员配置求值后的上传规则：每类实际允许的格式与单个文件上限。
 * 白名单与黑名单在配置边界统一为允许清单，业务调用方不重复解释模式。没配的类别用 {@link UploadCategory} 的缺省。
 *
 * @param rules 每个类别恰有一条（构造时补齐）
 */
public record UploadPolicy(Map<UploadCategory, Rule> rules) {

    public UploadPolicy {
        EnumMap<UploadCategory, Rule> complete = new EnumMap<>(UploadCategory.class);
        for (UploadCategory category : UploadCategory.values()) {
            Rule rule = rules == null ? null : rules.get(category);
            complete.put(category, rule == null ? Rule.defaults(category) : rule);
        }
        // 保留站内图片的公开键与用途协议，大小和格式始终来自同一条图片规则。
        complete.put(UploadCategory.SITE_IMAGE, complete.get(UploadCategory.IMAGE));
        rules = Collections.unmodifiableMap(complete);
    }

    public static UploadPolicy defaults() {
        return new UploadPolicy(Map.of());
    }

    public Rule rule(UploadCategory category) {
        return rules.get(category);
    }

    /**
     * @param extensions 允许的扩展名（小写，按清单顺序）；为空表示这一类暂不允许上传
     * @param maxBytes   单个文件上限
     */
    public record Rule(List<String> extensions, long maxBytes) {
        public Rule {
            extensions = List.copyOf(extensions);
            if (maxBytes <= 0) throw new IllegalArgumentException("upload limit must be positive");
        }

        public static Rule defaults(UploadCategory category) {
            return new Rule(category.defaultExtensions(), category.defaultMaxBytes());
        }

        public boolean allows(String extension) {
            return extension != null && extensions.contains(extension.toLowerCase(Locale.ROOT));
        }

        public boolean closed() {
            return extensions.isEmpty();
        }
    }
}
