package com.eypasoft.euframe.objectstorage;

import java.time.Duration;

/**
 * 签发读取授权的命令。
 *
 * @param object      目标对象
 * @param disposition 内联预览或附件下载
 * @param filename    下载时恢复的原始文件名（provider 负责安全编码）
 * @param ttl         期望有效期（provider 会用 readGrantMaxTtl 收敛上限）
 */
public record ReadGrantCommand(
        StorageObjectRef object,
        Disposition disposition,
        String filename,
        Duration ttl
) {
    public ReadGrantCommand {
        if (object == null) throw new IllegalArgumentException("object must not be null");
        if (disposition == null) disposition = Disposition.INLINE;
        filename = filename == null ? "" : filename.trim();
        if (ttl == null || ttl.isNegative() || ttl.isZero()) {
            throw new IllegalArgumentException("ttl must be positive");
        }
    }

    public enum Disposition { INLINE, ATTACHMENT }
}
