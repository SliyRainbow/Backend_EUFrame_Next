package com.eypasoft.euframe.commerce.common;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Objects;
import java.util.UUID;

/**
 * 商城业务单号生成工具（{@code 前缀 + UTC 秒级时间戳 + 8 位随机后缀}）。
 */
public final class CommerceDocumentNumbers {

    private static final DateTimeFormatter UTC_SECOND =
            DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZoneOffset.UTC);

    private CommerceDocumentNumbers() {
    }

    /**
     * 生成业务单号：{@code prefix + yyyyMMddHHmmss(UTC) + 8 位随机 UUID 前缀}。
     */
    public static String next(String prefix, Instant now) {
        Objects.requireNonNull(prefix, "prefix");
        Objects.requireNonNull(now, "now");
        return prefix + UTC_SECOND.format(now) + UUID.randomUUID().toString().substring(0, 8);
    }
}
