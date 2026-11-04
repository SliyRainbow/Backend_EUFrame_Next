package com.eypasoft.euframe.user.accesspass.domain;

import java.time.Instant;
import java.util.Objects;

/**
 * 一个人当前的内容通行证：未撤销的那一条，可能已经到期。
 *
 * <p>一个用户至多一条未撤销记录（{@code uk_content_access_pass_active}）：重新授予、购买续期都改原行，
 * 所以新的通行证沿用当前那一条的 id，没有才新开。撤销之后那一行成为历史，不在这里出现。</p>
 *
 * @param grantedBy 授予的管理员；购买与老站迁移的为空
 * @param grantedAt 最近一次授予（或购买）的时刻
 * @param expiresAt 到期时刻，空为永久
 */
public record AccessPass(
        long id, long userId, PassRating rating, PassMethod method, Long grantedBy,
        Instant grantedAt, Instant expiresAt, String note
) {

    /** 还没落库的新通行证用它占位。 */
    public static final long UNSAVED_ID = 0L;
    public static final int NOTE_MAX_LENGTH = 500;

    public AccessPass {
        Objects.requireNonNull(rating, "rating");
        Objects.requireNonNull(method, "method");
        Objects.requireNonNull(grantedAt, "grantedAt");
        if (expiresAt != null && !expiresAt.isAfter(grantedAt)) {
            throw new IllegalArgumentException("a pass must expire after it is granted");
        }
        note = normalizedNote(note);
    }

    /** 管理员授予或调整。已有未撤销的（含到期的）就改它。 */
    public static AccessPass grantedByAdmin(AccessPass current, long userId, PassRating rating, Instant expiresAt,
                                            long operatorId, String note, Instant now) {
        return new AccessPass(idOf(current), userId, rating, PassMethod.ADMIN_GRANT, operatorId, now, expiresAt, note);
    }

    /** 买下套餐之后的通行证。已有未撤销的（含到期的）就改它。 */
    public static AccessPass purchased(AccessPass current, long userId, PassRating rating, Instant expiresAt,
                                       String note, Instant now) {
        return new AccessPass(idOf(current), userId, rating, PassMethod.PURCHASE, null, now, expiresAt, note);
    }

    /** 此刻还管不管用：永久的一直管用，限时的到期那一刻起就不管用。 */
    public boolean activeAt(Instant now) {
        return expiresAt == null || expiresAt.isAfter(now);
    }

    public boolean isPermanent() {
        return expiresAt == null;
    }

    private static long idOf(AccessPass current) {
        return current == null ? UNSAVED_ID : current.id();
    }

    /** 空白当没写；超长截断（备注只是给管理员看的说明，不值得为它拒绝一次授予）。 */
    private static String normalizedNote(String note) {
        if (note == null || note.isBlank()) return null;
        String trimmed = note.strip();
        return trimmed.length() > NOTE_MAX_LENGTH ? trimmed.substring(0, NOTE_MAX_LENGTH) : trimmed;
    }
}
