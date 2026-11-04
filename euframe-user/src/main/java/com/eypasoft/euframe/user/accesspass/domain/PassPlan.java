package com.eypasoft.euframe.user.accesspass.domain;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.user.ledger.domain.WalletPrice;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * 用户中心卖的一档内容通行证套餐：哪个分级、多少天（空为永久）、积分价 / 余额价。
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

    /**
     * 买下这一档会怎样。只看分级与到期，不看手上的通行证是怎么来的（购买、管理员授予、老站迁移一视同仁）：
     * <ul>
     *   <li>没有通行证或已到期：新开，从现在起算；</li>
     *   <li>同一分级：续期，从当前到期时刻往后顺延；永久的不能再买，续完离现在超过十年的也不卖；</li>
     *   <li>更低的分级：不卖——买了只会降级；</li>
     *   <li>更高的分级：升级，从现在起算。手上是永久的，只能用永久套餐升级（否则到期后连原来的分级也没了）；
     *       手上是限时的、升级后反而更早到期的，买家会少一段原分级的时间，要他明确同意。</li>
     * </ul>
     */
    public PlanOutcome outcomeFor(AccessPass current, Instant now) {
        Instant fromNow = expiryAfter(now);
        if (current == null || !current.activeAt(now)) {
            return new PlanOutcome.Available(PassChange.GRANT, fromNow, false);
        }
        if (current.rating().outranks(rating)) return new PlanOutcome.Unavailable(UnavailableReason.HIGHER_RATING_HELD);
        if (current.rating() == rating) return renewalOf(current, now);
        if (current.isPermanent() && !isPermanent()) {
            return new PlanOutcome.Unavailable(UnavailableReason.PERMANENT_LOWER_HELD);
        }
        boolean shortens = fromNow != null && current.expiresAt() != null && fromNow.isBefore(current.expiresAt());
        return new PlanOutcome.Available(PassChange.UPGRADE, fromNow, shortens);
    }

    private PlanOutcome renewalOf(AccessPass current, Instant now) {
        if (current.isPermanent()) return new PlanOutcome.Unavailable(UnavailableReason.ALREADY_PERMANENT);
        if (isPermanent()) return new PlanOutcome.Available(PassChange.EXTEND, null, false);
        Instant extended = current.expiresAt().plus(Duration.ofDays(durationDays));
        if (extended.isAfter(now.plus(MAX_REMAINING))) return new PlanOutcome.Unavailable(UnavailableReason.RENEWAL_LIMIT);
        return new PlanOutcome.Available(PassChange.EXTEND, extended, false);
    }

    private Instant expiryAfter(Instant start) {
        return isPermanent() ? null : start.plus(Duration.ofDays(durationDays));
    }

    private static BusinessException invalid(String code, String message) {
        return new BusinessException(400, code, message);
    }
}
