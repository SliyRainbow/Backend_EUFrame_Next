package com.eypasoft.euframe.recommendation.engine.domain;

import com.eypasoft.euframe.content.application.query.ContentScope;
import com.eypasoft.euframe.common.exception.BusinessException;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * 推荐会话里的翻页位置：哪个种子的会话、从第几部往后。
 * 种子写在游标里：前端翻页只带游标，服务端据此接着同一串往下给。
 */
public record SessionPosition(long seed, int offset, ContentScope scope) {

    private static final String CURSOR_VERSION = "r2";

    public SessionPosition(long seed, int offset) {
        this(seed, offset, ContentScope.ALL);
    }

    public SessionPosition {
        if (seed <= 0) throw new IllegalArgumentException("seed");
        if (offset < 0) throw new IllegalArgumentException("offset");
    }

    /** 游标包含种子、偏移、分区及分类；旧版 r1 仅适用于全站推荐。 */
    public String toCursor() {
        String payload = String.join("|", CURSOR_VERSION, Long.toString(seed), Integer.toString(offset),
                scope.type() == null ? "all" : scope.type().name(), scope.category() == null ? "" : scope.category());
        return Base64.getUrlEncoder().withoutPadding().encodeToString(payload.getBytes(StandardCharsets.UTF_8));
    }

    public static SessionPosition fromCursor(String cursor) {
        try {
            String[] parts = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8).split("\\|", -1);
            if (parts.length == 3 && "r1".equals(parts[0])) {
                return new SessionPosition(Long.parseLong(parts[1]), Integer.parseInt(parts[2]));
            }
            if (parts.length != 5 || !CURSOR_VERSION.equals(parts[0])) throw invalidCursor();
            return new SessionPosition(Long.parseLong(parts[1]), Integer.parseInt(parts[2]), ContentScope.parse(parts[3], parts[4]));
        } catch (IllegalArgumentException exception) {
            throw invalidCursor();
        }
    }

    private static BusinessException invalidCursor() {
        return new BusinessException(400, "推荐游标无效");
    }
}
