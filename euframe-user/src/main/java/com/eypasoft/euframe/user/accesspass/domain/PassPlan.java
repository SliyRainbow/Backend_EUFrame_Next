package com.eypasoft.euframe.user.accesspass.domain;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.user.ledger.domain.WalletPrice;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * 内容与会员通行证套餐。
 *
 * <p>支持 {@link PassRating#TEEN}（全年龄会员通行证，享下载提速与会员专属内容，不涉及成人分级）与
 * {@link PassRating#ADULT}（成人与会员完整权益），时长支持永久（{@code durationDays == null}）或 1–3650 天。</p>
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
    /** 续期后允许保留的最长剩余有效期，自本次续期时刻起算。 */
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

    /** 当前套餐是否属于合法可售规格。 */
    public boolean supported() {
        return rating != null && (durationDays == null || (durationDays >= 1 && durationDays <= MAX_DURATION_DAYS));
    }

    /** 计算买家在持有 {@code current} 通行证时购买本套餐的变更结果（新开、续期、升级或不可购买原因）。 */
    public PlanOutcome outcomeFor(AccessPass current, Instant now) {
        if (!supported()) return new PlanOutcome.Unavailable(UnavailableReason.PLAN_RETIRED);
        Instant grantExpiry = durationDays == null ? null : now.plus(Duration.ofDays(durationDays));
        if (current == null || !current.activeAt(now)) {
            return new PlanOutcome.Available(PassChange.GRANT, grantExpiry, false);
        }
        if (current.rating().outranks(this.rating)) {
            return new PlanOutcome.Unavailable(UnavailableReason.HIGHER_RATING_HELD);
        }
        if (this.rating.outranks(current.rating())) {
            if (current.isPermanent() && !this.isPermanent()) {
                return new PlanOutcome.Unavailable(UnavailableReason.PERMANENT_LOWER_HELD);
            }
            boolean shortensCurrent = grantExpiry != null
                    && current.expiresAt() != null
                    && grantExpiry.isBefore(current.expiresAt());
            return new PlanOutcome.Available(PassChange.UPGRADE, grantExpiry, shortensCurrent);
        }
        if (current.isPermanent()) {
            return new PlanOutcome.Unavailable(UnavailableReason.ALREADY_PERMANENT);
        }
        if (this.isPermanent()) {
            return new PlanOutcome.Available(PassChange.EXTEND, null, false);
        }
        Instant extended = current.expiresAt().plus(Duration.ofDays(durationDays));
        if (extended.isAfter(now.plus(MAX_REMAINING))) {
            return new PlanOutcome.Unavailable(UnavailableReason.RENEWAL_LIMIT);
        }
        return new PlanOutcome.Available(PassChange.EXTEND, extended, false);
    }

    private static BusinessException invalid(String code, String message) {
        return new BusinessException(400, code, message);
    }
}
