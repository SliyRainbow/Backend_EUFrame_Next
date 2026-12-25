package com.eypasoft.euframe.user.api;

/**
 * 账号是否持有尚在经营或待履约结算店铺的治理查询契约（用户域定义契约，商城域提供实现）。
 *
 * <p>用于后台账号处置边界校验：持有活跃或暂停中店铺的账号涉及在途交易与资金结算，
 * 审核员不得直接执行封禁，须交由管理员统筹处置。</p>
 */
@FunctionalInterface
public interface MerchantAccountOwnershipQuery {

    MerchantAccountOwnershipQuery NONE = userId -> false;

    /**
     * 判断指定用户是否持有尚未关店（{@code ACTIVE} 或 {@code SUSPENDED}）的商户主体。
     */
    boolean ownsActiveOrSuspendedMerchant(long userId);
}
