package com.eypasoft.euframe.system.service;

import java.util.Map;

/**
 * 配置 Map 的空安全取值与基础类型转换工具，供 {@code com.eypasoft.euframe.system.service} 内部复用。
 */
final class ConfigMapValues {

    private ConfigMapValues() {}

    static String stringValue(Map<String, Object> map, String key, String defaultValue) {
        if (map == null) return defaultValue;
        Object value = map.get(key);
        return value == null ? defaultValue : String.valueOf(value);
    }

    static boolean booleanValue(Map<String, Object> map, String key, boolean defaultValue) {
        if (map == null) return defaultValue;
        return booleanValue(map.get(key), defaultValue);
    }

    static boolean booleanValue(Object value, boolean defaultValue) {
        if (value == null) return defaultValue;
        if (value instanceof Boolean b) return b;
        return Boolean.parseBoolean(String.valueOf(value));
    }
}
