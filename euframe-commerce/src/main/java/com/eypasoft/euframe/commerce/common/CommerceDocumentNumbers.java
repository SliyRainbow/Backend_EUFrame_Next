package com.eypasoft.euframe.commerce.common;

import com.eypasoft.euframe.common.utils.DocumentNumbers;

import java.time.Instant;

/**
 * 商城业务单号生成工具（{@code 前缀 + UTC 秒级时间戳 + 8 位随机后缀}）。
 */
public final class CommerceDocumentNumbers {

    private CommerceDocumentNumbers() {
    }

    /**
     * 生成业务单号：{@code prefix + yyyyMMddHHmmss(UTC) + 8 位随机 UUID 前缀}。
     */
    public static String next(String prefix, Instant now) {
        return DocumentNumbers.next(prefix, now);
    }
}
