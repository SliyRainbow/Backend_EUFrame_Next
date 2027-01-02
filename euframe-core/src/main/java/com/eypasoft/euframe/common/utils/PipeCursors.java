package com.eypasoft.euframe.common.utils;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Objects;

/**
 * 竖线分隔的 Base64URL（无填充）分页游标编解码工具。
 */
public final class PipeCursors {

    private static final String DELIMITER = "|";
    private static final String SPLIT_REGEX = "\\|";

    private PipeCursors() {
    }

    /**
     * 将各字段用 {@code |} 拼接后按 UTF-8 进行无填充 Base64URL 编码。
     */
    public static String encode(String... parts) {
        Objects.requireNonNull(parts, "parts");
        String payload = String.join(DELIMITER, parts);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(payload.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 将 Base64URL 游标解码为 UTF-8 字符串并按 {@code |} 拆分（保留尾部空字段）。
     *
     * @throws IllegalArgumentException 游标为 {@code null} 或不是合法的 Base64URL 字符串
     */
    public static String[] decode(String cursor) {
        if (cursor == null) {
            throw new IllegalArgumentException("cursor must not be null");
        }
        String payload = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
        return payload.split(SPLIT_REGEX, -1);
    }

    /**
     * 解码游标并校验版本号前缀与字段总数。
     *
     * @throws IllegalArgumentException 游标非法、字段数不匹配或版本前缀不匹配
     */
    public static String[] decodeVersioned(String cursor, String expectedVersion, int expectedParts) {
        Objects.requireNonNull(expectedVersion, "expectedVersion");
        if (expectedParts < 1) {
            throw new IllegalArgumentException("expectedParts must be >= 1");
        }
        String[] parts = decode(cursor);
        if (parts.length != expectedParts || !expectedVersion.equals(parts[0])) {
            throw new IllegalArgumentException("Invalid cursor format or version");
        }
        return parts;
    }
}
