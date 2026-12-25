package com.eypasoft.euframe.discovery.feed.following.domain;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.TimelineBound;

import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.Objects;

/**
 * 一条记录在合并时间线里的位置，排序键是 (发布时间, 来源, id)：越新越靠前；同一时刻按来源的声明顺序；
 * 同来源、同一时刻 id 大的在前。三者合起来是全序，所以「上一页最后一条的位置」就能当游标用。
 */
public record TimelinePosition(Instant publishedAt, TimelineSource source, long id)
        implements Comparable<TimelinePosition> {

    private static final String CURSOR_VERSION = "v1";

    public TimelinePosition {
        Objects.requireNonNull(publishedAt, "publishedAt");
        Objects.requireNonNull(source, "source");
    }

    @Override
    public int compareTo(TimelinePosition other) {
        int byTime = other.publishedAt.compareTo(publishedAt);
        if (byTime != 0) return byTime;
        int bySource = source.compareTo(other.source);
        if (bySource != 0) return bySource;
        return Long.compare(other.id, id);
    }

    /** 目标来源里「排在本位置之后」的那一段，换算成该来源自己的 keyset 上界。 */
    public TimelineBound boundFor(TimelineSource target) {
        if (target == source) return TimelineBound.after(publishedAt, id);
        // 同一时刻：声明在前的来源已经全部排在本位置之前，声明在后的一条都还没出
        return target.compareTo(source) < 0
                ? TimelineBound.before(publishedAt)
                : TimelineBound.atOrBefore(publishedAt);
    }

    /**
     * 游标 = base64url("v1|发布时间的纪元微秒|来源|id")。
     * 用微秒而不是毫秒：数据库存到微秒，截成毫秒后同一毫秒里的记录会在翻页时被跳过或重复。
     */
    public String toCursor() {
        String payload = String.join("|", CURSOR_VERSION,
                Long.toString(ChronoUnit.MICROS.between(Instant.EPOCH, publishedAt)), source.name(), Long.toString(id));
        return Base64.getUrlEncoder().withoutPadding().encodeToString(payload.getBytes(StandardCharsets.UTF_8));
    }

    public static TimelinePosition fromCursor(String cursor) {
        try {
            String[] parts = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8).split("\\|", -1);
            if (parts.length != 4 || !CURSOR_VERSION.equals(parts[0])) throw invalidCursor();
            Instant publishedAt = Instant.EPOCH.plus(Long.parseLong(parts[1]), ChronoUnit.MICROS);
            long id = Long.parseLong(parts[3]);
            if (id <= 0) throw invalidCursor();
            return new TimelinePosition(publishedAt, TimelineSource.valueOf(parts[2]), id);
        } catch (IllegalArgumentException | DateTimeException | ArithmeticException exception) {
            throw invalidCursor();
        }
    }

    private static BusinessException invalidCursor() {
        return new BusinessException(400, "动态游标无效");
    }
}
