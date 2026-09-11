package com.eypasoft.euframe.content.domain.model;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

public record MediaAsset(
        long id,
        long ownerId,
        String storageProvider,
        String bucketName,
        String storageKey,
        String providerObjectId,
        String originalFilename,
        MediaKind kind,
        String mimeType,
        long byteSize,
        String sha256,
        Integer width,
        Integer height,
        Long durationMs,
        MediaAssetStatus status,
        Map<String, Object> technicalMetadata,
        Instant createdAt,
        Instant updatedAt,
        long version
) {
    private static final Pattern SHA_256 = Pattern.compile("[0-9a-f]{64}");

    public MediaAsset {
        if (id <= 0 || ownerId <= 0) throw new IllegalArgumentException("asset and owner IDs must be positive");
        storageProvider = requireText(storageProvider, "storage provider");
        bucketName = bucketName == null ? "" : bucketName.trim();
        storageKey = requireText(storageKey, "storage key");
        providerObjectId = providerObjectId == null || providerObjectId.isBlank()
                ? null : providerObjectId.trim();
        kind = Objects.requireNonNull(kind, "kind");
        mimeType = requireText(mimeType, "MIME type");
        if (byteSize < 0) throw new IllegalArgumentException("asset size must not be negative");
        if (sha256 == null || !SHA_256.matcher(sha256).matches()) throw new IllegalArgumentException("SHA-256 must be lowercase hexadecimal");
        if ((width != null && width <= 0) || (height != null && height <= 0)) throw new IllegalArgumentException("asset dimensions must be positive");
        if (durationMs != null && durationMs < 0) throw new IllegalArgumentException("asset duration must not be negative");
        status = Objects.requireNonNull(status, "status");
        technicalMetadata = Collections.unmodifiableMap(new LinkedHashMap<>(Objects.requireNonNull(technicalMetadata, "technicalMetadata")));
        createdAt = Objects.requireNonNull(createdAt, "createdAt");
        updatedAt = Objects.requireNonNull(updatedAt, "updatedAt");
        if (version < 0) throw new IllegalArgumentException("asset version must not be negative");
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(field + " must not be blank");
        return value.trim();
    }
}
