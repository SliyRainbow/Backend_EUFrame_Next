package com.eypasoft.euframe.commerce.merchant.application.port.out;

import com.eypasoft.euframe.commerce.domain.MerchantStatus;
import com.eypasoft.euframe.commerce.merchant.domain.Merchant;
import com.eypasoft.euframe.commerce.merchant.domain.MerchantEvent;
import com.eypasoft.euframe.commerce.merchant.domain.MerchantTier;
import com.eypasoft.euframe.commerce.merchant.domain.NewMerchant;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * 商户主体的持久化出站端口。
 *
 * <p>一家店只有一个管理账号——店主（{@code merchant.owner_user_id}）。商户范围内的每次授权
 * 都问「这家店的店主是不是当前用户」，不看用户的全局角色：角色是单值的，隔离不了商户 A 与 B。</p>
 */
public interface MerchantPersistencePort {

    /**
     * 开出商户。事务由应用层的 {@code @Transactional} 划定，适配器不自行开事务。
     *
     * @return 新商户 id
     */
    long create(NewMerchant merchant);

    /** 该用户是否已经拥有商户。owner 唯一由 uk_merchant_owner 保证，这里只做友好前置提示。 */
    boolean existsByOwner(long ownerUserId);

    /**
     * 该用户开的店；还没开店时为空。
     *
     * <p>{@code uk_merchant_owner} 保证一个用户至多一家店。不过滤商户状态——被停用的店也要能进后台
     * 看到「已停用」，否则店主只会看到一个无解的 404；能不能继续经营由 {@link Merchant#isActive()} 回答。</p>
     */
    Optional<Merchant> findByOwner(long ownerUserId);

    /**
     * 批量取商户，供店面、购物车、订单标注"由谁售出"（名片由 {@code MerchantDirectory} 拼），
     * 以及结算时核对店铺能否卖给这位买家。
     *
     * <p>收 {@code Collection} 而不是逐个查：店面一页有二十件商品，逐件查就是二十次往返。
     * 查不到的 id 不出现在结果里，调用方自行决定缺省展示。</p>
     */
    List<Merchant> findAllByIds(Collection<Long> merchantIds);

    /** 保存店铺资料。只用于店主改店名/简介/标识，状态与分级不经这里。 */
    Merchant save(Merchant merchant);

    // ------------------------------------------------------------------
    // 平台处置
    // ------------------------------------------------------------------

    /** 锁住这家店再读：平台处置在这里排队，读到的就是要改的那一份。 */
    Optional<Merchant> findByIdForUpdate(long merchantId);

    /** 后台的店铺列表，新开的在前；status 为 null 时不过滤。走 {@code idx_merchant_status (status, id)}。 */
    PageResult<Merchant> findAll(MerchantStatus status, PageWindow window);

    /**
     * 写下平台处置后的状态与分级，并追加这次处置的记录，同一事务。
     *
     * <p>与 {@link #save} 分开：店主改资料走那边，平台处置走这边，谁也改不到对方的字段。</p>
     */
    Merchant recordAdministration(Merchant merchant, MerchantEvent event);

    /** 这家店的处置记录，先发生的在前。 */
    List<MerchantEvent> findEvents(long merchantId);

    /** 全部抽成分级，按后台排序。 */
    List<MerchantTier> findTiers();
}
