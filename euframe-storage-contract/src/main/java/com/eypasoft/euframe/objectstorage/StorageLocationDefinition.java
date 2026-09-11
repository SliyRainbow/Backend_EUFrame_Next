package com.eypasoft.euframe.objectstorage;

import java.time.Instant;
import java.util.Map;

/**
 * 一个不可变标识的真实存储位置。
 *
 * <p>{@code locationCode} 是落入上传会话和媒体资产的稳定 ID，例如
 * {@code r2-primary}/{@code aws-archive}；{@code providerKind} 才是适配器类型，
 * 例如 {@code s3}/{@code local}/{@code 123pan}。同一个适配器可以创建任意多个位置。</p>
 */
public record StorageLocationDefinition(
        String locationCode,
        String displayName,
        String providerKind,
        boolean enabled,
        boolean defaultUpload,
        String deliveryMode,
        String deliveryBaseUrl,
        Map<String, String> settings,
        Map<String, String> secrets,
        Instant updatedAt
) {
    public StorageLocationDefinition {
        locationCode = required(locationCode, "locationCode");
        displayName = required(displayName, "displayName");
        providerKind = required(providerKind, "providerKind");
        deliveryMode = required(deliveryMode, "deliveryMode");
        deliveryBaseUrl = deliveryBaseUrl == null ? "" : deliveryBaseUrl.trim();
        settings = settings == null ? Map.of() : Map.copyOf(settings);
        secrets = secrets == null ? Map.of() : Map.copyOf(secrets);
        updatedAt = updatedAt == null ? Instant.EPOCH : updatedAt;
    }

    private static String required(String value, String name) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(name + " must not be blank");
        return value.trim();
    }
}
