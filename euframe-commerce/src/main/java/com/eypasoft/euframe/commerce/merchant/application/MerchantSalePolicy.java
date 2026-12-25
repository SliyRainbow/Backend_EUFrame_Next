package com.eypasoft.euframe.commerce.merchant.application;

import com.eypasoft.euframe.commerce.merchant.application.port.out.MerchantPersistencePort;
import com.eypasoft.euframe.commerce.merchant.domain.Merchant;
import com.eypasoft.euframe.common.exception.BusinessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;
import java.util.Set;

/**
 * 店铺能不能把东西卖给这位买家——加购与结算都问这里。
 *
 * <p>规则本身在 {@link Merchant#requireCanSellTo}（店在营业、买家不是店主）；这里负责
 * 一次取齐一批店铺：跨店结算涉及几家店都只查一次，而不是每家店问一遍。</p>
 */
@Service
public class MerchantSalePolicy {

    private final MerchantPersistencePort merchants;

    public MerchantSalePolicy(MerchantPersistencePort merchants) {
        this.merchants = merchants;
    }

    /**
     * @throws BusinessException 409 店铺暂停营业或不存在；403 买家就是店主
     */
    @Transactional(readOnly = true)
    public void requireCanSellTo(Collection<Long> merchantIds, long buyerUserId) {
        Set<Long> wanted = Set.copyOf(merchantIds);
        List<Merchant> found = merchants.findAllByIds(wanted);
        if (found.size() != wanted.size()) {
            // 商品的 merchant_id 有外键，正常走不到这里；真走到了也不该让人下单到一家不存在的店
            throw new BusinessException(409, "commerce.merchant.not_trading", "店铺不存在或已关闭，无法下单");
        }
        found.forEach(merchant -> merchant.requireCanSellTo(buyerUserId));
    }
}
