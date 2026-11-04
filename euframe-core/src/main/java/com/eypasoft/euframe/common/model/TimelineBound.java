package com.eypasoft.euframe.common.model;

import java.time.Instant;
import java.util.Objects;

/**
 * 按发布时间倒序的时间线的 keyset 上界：只取 {@code (发布时间, id)} 严格小于 {@code (at, idBelow)} 的行，
 * SQL 统一写成 {@code (published_at, id) < (:at, :idBelow)}。
 *
 * <p>把几个来源合并成一条时间线（如关注动态里的作品与帖子）时，同一时刻的行在来源之间也得有固定先后，
 * 于是除了普通的「上一页末行」之外还需要两种上界：同一时刻的行全部保留，或全部排除。
 * 三种情况共用同一条 SQL，只是 idBelow 取值不同。</p>
 */
public record TimelineBound(Instant at, long idBelow) {

    public TimelineBound {
        Objects.requireNonNull(at, "at");
    }

    /** 排在 (at, id) 这一行之后的行：更早的，以及同一时刻 id 更小的。 */
    public static TimelineBound after(Instant at, long id) {
        return new TimelineBound(at, id);
    }

    /** 早于 at 的行，外加恰好在 at 这一时刻的全部行。 */
    public static TimelineBound atOrBefore(Instant at) {
        return new TimelineBound(at, Long.MAX_VALUE);
    }

    /** 严格早于 at 的行。 */
    public static TimelineBound before(Instant at) {
        return new TimelineBound(at, Long.MIN_VALUE);
    }
}
