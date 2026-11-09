package com.eypasoft.euframe.system.service;

import com.eypasoft.euframe.common.exception.BusinessException;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 有界的站点一言配置；句库作为整体维护，复用系统设置的持久化与缓存。 */
public record SiteQuotesSettings(boolean enabled, List<Entry> entries) {
    public static final String CONFIG_KEY = "site_quotes";
    public static final int MAX_ENTRIES = 200;
    public static final int MAX_TEXT_LENGTH = 200;
    public static final int MAX_SOURCE_LENGTH = 80;
    private static final Set<String> ENTRY_FIELDS = Set.of("text", "source");

    public record Entry(String text, String source) { }

    public static SiteQuotesSettings read(Map<String, Object> config) {
        List<Entry> entries = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        if (config.get("entries") instanceof List<?> raw) {
            for (Object value : raw.subList(0, Math.min(raw.size(), MAX_ENTRIES))) {
                Entry entry = entry(value);
                if (entry != null && seen.add(entry.text())) entries.add(entry);
            }
        }
        return new SiteQuotesSettings(Boolean.TRUE.equals(config.get("enabled")), List.copyOf(entries));
    }

    /** 保存时严格校验，缺省字段仍按系统设置补丁规则保留。 */
    public static void validate(Map<String, Object> config) {
        if (config.containsKey("enabled") && !(config.get("enabled") instanceof Boolean)) {
            throw new BusinessException("一言开关必须为布尔值");
        }
        if (!config.containsKey("entries")) return;
        if (!(config.get("entries") instanceof List<?> raw) || raw.size() > MAX_ENTRIES) {
            throw new BusinessException("一言句库必须为列表，最多 " + MAX_ENTRIES + " 条");
        }
        Set<String> seen = new HashSet<>();
        for (Object value : raw) {
            Entry entry = entry(value);
            if (entry == null) {
                throw new BusinessException("一言正文不能为空且最多 200 字，出处最多 80 字，仅支持正文与出处字段");
            }
            if (!seen.add(entry.text())) throw new BusinessException("一言正文不能重复");
        }
    }

    private static Entry entry(Object value) {
        if (!(value instanceof Map<?, ?> fields) || !ENTRY_FIELDS.containsAll(fields.keySet())
                || !(fields.get("text") instanceof String text)) return null;
        Object rawSource = fields.get("source");
        if (rawSource != null && !(rawSource instanceof String)) return null;
        String source = rawSource instanceof String raw ? raw.strip() : "";
        text = text.strip();
        if (text.isEmpty() || text.length() > MAX_TEXT_LENGTH || source.length() > MAX_SOURCE_LENGTH) return null;
        return new Entry(text, source);
    }
}
