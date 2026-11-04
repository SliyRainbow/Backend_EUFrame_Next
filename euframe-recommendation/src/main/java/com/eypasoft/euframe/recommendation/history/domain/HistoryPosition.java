package com.eypasoft.euframe.recommendation.history.domain;

import com.eypasoft.euframe.common.exception.BusinessException;

import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.Objects;

/**
 * 历史页的排序键 (最近浏览时间, 作品 id)：越近越靠前，同一时刻作品 id 大的在前。
 * 两者合起来是全序，「上一页最后一条的位置」就能当游标用。
 */
public record HistoryPosition(Instant viewedAt, long articleId) {

    private static final String CURSOR_VERSION = "h1";

    public HistoryPosition {
        Objects.requireNonNull(viewedAt, "viewedAt");
    }

    /** 游标 = base64url("h1|浏览时间的纪元微秒|作品 id")；用微秒是因为库里存到微秒，截到毫秒会跳过或重复。 */
    public String toCursor() {
        String payload = String.join("|", CURSOR_VERSION,
                Long.toString(ChronoUnit.MICROS.between(Instant.EPOCH, viewedAt)), Long.toString(articleId));
        return Base64.getUrlEncoder().withoutPadding().encodeToString(payload.getBytes(StandardCharsets.UTF_8));
    }

    public static HistoryPosition fromCursor(String cursor) {
        try {
            String[] parts = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8).split("\\|", -1);
            if (parts.length != 3 || !CURSOR_VERSION.equals(parts[0])) throw invalidCursor();
            Instant viewedAt = Instant.EPOCH.plus(Long.parseLong(parts[1]), ChronoUnit.MICROS);
            long articleId = Long.parseLong(parts[2]);
            if (articleId <= 0) throw invalidCursor();
            return new HistoryPosition(viewedAt, articleId);
        } catch (IllegalArgumentException | DateTimeException | ArithmeticException exception) {
            throw invalidCursor();
        }
    }

    private static BusinessException invalidCursor() {
        return new BusinessException(400, "浏览历史游标无效");
    }
}
