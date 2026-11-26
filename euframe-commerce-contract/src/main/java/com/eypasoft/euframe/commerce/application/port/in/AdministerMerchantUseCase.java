package com.eypasoft.euframe.commerce.application.port.in;

import com.eypasoft.euframe.commerce.domain.MerchantStatus;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * 管理后台对店铺的处置：查看、暂停、恢复、关店、调整抽成分级。
 *
 * <p>与入驻审核（{@link ReviewMerchantApplicationUseCase}）同一约定：处置人由调用方传入，
 * 权限由 Web 层的方法级鉴权把关，本接口只负责业务规则。每次处置都留一条记录（谁、何时、为什么）。</p>
 */
public interface AdministerMerchantUseCase {

    /** 店铺列表，新开的在前；status 为 null 时不过滤。 */
    PageResult<MerchantAdminView> list(MerchantStatus status, PageWindow window);

    MerchantAdminView get(long merchantId);

    /** 暂停：商品撤下货架、不再接新单，已付款的单仍要发货。原因必填。 */
    MerchantAdminView suspend(long merchantId, long adminUserId, String reason);

    /** 恢复经营。 */
    MerchantAdminView reactivate(long merchantId, long adminUserId, String reason);

    /** 关店，终态。原因必填。 */
    MerchantAdminView close(long merchantId, long adminUserId, String reason);

    /** 调整抽成分级。 */
    MerchantAdminView changeTier(long merchantId, long adminUserId, String tierCode, String reason);

    /** 这家店的处置记录，先发生的在前。 */
    List<MerchantEventView> events(long merchantId);

    /** 可选的抽成分级。 */
    List<MerchantTierView> tiers();

    /**
     * 后台看到的店铺。
     *
     * @param ownerName      店主的展示名；账号已注销时为 null
     * @param ownerAvatarUrl 店主个人头像；账号已注销或未设置时为 null
     * @param avatarUrl      生效的店铺头像（自己设的，否则店主的个人头像）；都没有时为 null
     */
    record MerchantAdminView(long id, long ownerUserId, String ownerName, String ownerAvatarUrl,
                             String displayName, String summary, String avatarUrl, MerchantStatus status,
                             String tierCode, String tierName, BigDecimal commissionRate) { }

    /**
     * 一次处置。
     *
     * @param action    SUSPEND / REACTIVATE / CLOSE / CHANGE_TIER
     * @param fromValue 处置前的值：状态或分级代码
     * @param actorName 处置人的展示名；账号已注销时为 null
     */
    record MerchantEventView(long id, String action, String fromValue, String toValue, long actorUserId,
                             String actorName, String reason, Instant createdAt) { }

    /** @param commissionRate 现金成交的抽成比例（积分付款不抽成） */
    record MerchantTierView(String code, String displayName, BigDecimal commissionRate, String description) { }
}
