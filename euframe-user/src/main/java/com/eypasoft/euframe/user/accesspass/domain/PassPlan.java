package com.eypasoft.euframe.user.accesspass.domain;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.user.ledger.domain.WalletPrice;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * 高级通行证套餐。当前目录仅销售30天和15天，旧记录仍可读取用于对账。
 * 改价、改时长不影响已经卖出的——买家的到期时刻在购买时就算定了。
 *
 * @param durationDays 一次购买得到的天数，空为永久
 * @param listed       是否在卖；下架不影响已经买到的通行证
 */
public record PassPlan(
        long id, String name, String description, PassRating rating, Integer durationDays,
        WalletPrice price, boolean listed, int sortOrder
) {

    public static final long UNSAVED_ID = 0L;
    public static final int NAME_MAX_LENGTH = 40;
    public static final int DESCRIPTION_MAX_LENGTH = 200;
    public static final int MAX_DURATION_DAYS = 3650;
    public static final int MAX_SORT_ORDER = 9999;
    /** 续期最多往后攒到距今这么久：防止手滑连买几十次，也让到期时刻始终是个有意义的日期。 */
    public static final Duration MAX_REMAINING = Duration.ofDays(MAX_DURATION_DAYS);

    public PassPlan {
        Objects.requireNonNull(price, "price");
        if (rating == null) throw invalid("content_pass.plan_rating_required", "请选择通行证分级");
        name = name == null ? "" : name.strip();
        if (name.isEmpty()) throw invalid("content_pass.plan_name_required", "请填写套餐名称");
        if (name.length() > NAME_MAX_LENGTH) {
            throw invalid("content_pass.plan_name_too_long", "套餐名称最多 " + NAME_MAX_LENGTH + " 个字");
        }
        description = description == null || description.isBlank() ? null : description.strip();
        if (description != null && description.length() > DESCRIPTION_MAX_LENGTH) {
            throw invalid("content_pass.plan_description_too_long", "简介最多 " + DESCRIPTION_MAX_LENGTH + " 个字");
        }
        if (durationDays != null && (durationDays < 1 || durationDays > MAX_DURATION_DAYS)) {
            throw invalid("content_pass.plan_duration_invalid", "时长要在 1 到 " + MAX_DURATION_DAYS + " 天之间，或设为永久");
        }
        if (sortOrder < 0 || sortOrder > MAX_SORT_ORDER) {
            throw invalid("content_pass.plan_sort_order_invalid", "排序值要在 0 到 " + MAX_SORT_ORDER + " 之间");
        }
    }

    public boolean isPermanent() {
        return durationDays == null;
    }

    public PassPlan withId(long newId) {
        return new PassPlan(newId, name, description, rating, durationDays, price, listed, sortOrder);
    }

    /** Whether this plan belongs to the current premium-pass catalogue. */
    public boolean supported() {
        return rating == PassRating.ADULT && (Integer.valueOf(15).equals(durationDays)
                || Integer.valueOf(30).equals(durationDays));
    }

    /** Both durations grant the same access and extend an active pass without losing remaining time. */
    public PlanOutcome outcomeFor(AccessPass current, Instant now) {
        if (!supported()) return new PlanOutcome.Unavailable(UnavailableReason.PLAN_RETIRED);
        if (current == null || !current.activeAt(now)) {
            return new PlanOutcome.Available(PassChange.GRANT, now.plus(Duration.ofDays(durationDays)), false);
        }
        if (current.isPermanent()) return new PlanOutcome.Unavailable(UnavailableReason.ALREADY_PERMANENT);
        Instant extended = current.expiresAt().plus(Duration.ofDays(durationDays));
        if (extended.isAfter(now.plus(MAX_REMAINING))) return new PlanOutcome.Unavailable(UnavailableReason.RENEWAL_LIMIT);
        return new PlanOutcome.Available(PassChange.EXTEND, extended, false);
    }

    private static BusinessException invalid(String code, String message) {
        return new BusinessException(400, code, message);
    }
}
