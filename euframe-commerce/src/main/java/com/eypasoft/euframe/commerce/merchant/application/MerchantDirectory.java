package com.eypasoft.euframe.commerce.merchant.application;

import com.eypasoft.euframe.commerce.merchant.application.port.out.MerchantStoragePort;
import com.eypasoft.euframe.commerce.merchant.domain.Merchant;
import com.eypasoft.euframe.common.utils.AvatarUrlNormalizer;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 店铺名片的唯一出处：店面、购物车、订单要标「由谁售出」都从这里取。
 *
 * <p>「店铺头像是哪张」是一条业务规则——店铺自己设了用自己的，没设就用店主的个人头像——
 * 只在这里定义一次；各处各自拼一遍，迟早有一处忘了兜底。</p>
 *
 * <p>店主头像按读取时取而不是开店时抄进店铺表：店主换了头像，没设店铺头像的店跟着换，
 * 抄进去的副本只会过期。地址按与用户头像同一口径过滤（{@link AvatarUrlNormalizer}），
 * 不安全的当作没设。</p>
 */
@Service
public class MerchantDirectory {

    private final MerchantStoragePort merchants;
    private final IdentityAccountDirectory accounts;

    public MerchantDirectory(MerchantStoragePort merchants, IdentityAccountDirectory accounts) {
        this.merchants = merchants;
        this.accounts = accounts;
    }

    /**
     * 批量取店铺名片。查不到的商户不在结果里，调用方自行兜底。
     *
     * <p>至多两次查询：商户一次；没设头像的店，店主一次性查齐——而不是每家店各问一次。</p>
     */
    @Transactional(readOnly = true)
    public Map<Long, MerchantSummary> summariesOf(Collection<Long> merchantIds) {
        if (merchantIds == null || merchantIds.isEmpty()) return Map.of();
        return summarize(merchants.findAllByIds(Set.copyOf(merchantIds)));
    }

    /** 单家店的名片；商户不存在时为空。 */
    @Transactional(readOnly = true)
    public Optional<MerchantSummary> summaryOf(long merchantId) {
        return Optional.ofNullable(summariesOf(List.of(merchantId)).get(merchantId));
    }

    /** 已经拿到商户的调用方（商户后台）直接出名片，不再回表查一次商户。 */
    public MerchantSummary summaryOf(Merchant merchant) {
        return summarize(List.of(merchant)).get(merchant.id());
    }

    /** 已经拿到一批商户的调用方（后台店铺列表）一次出齐名片：店主头像兜底一次批量查询。 */
    public Map<Long, MerchantSummary> summariesOfShops(List<Merchant> shops) {
        return shops.isEmpty() ? Map.of() : summarize(shops);
    }

    /** 店铺自己设的头像；不安全的地址当作没设（与用户头像同一口径）。 */
    public static String ownAvatarOf(Merchant merchant) {
        return safeAvatar(merchant.logoUrl());
    }

    private Map<Long, MerchantSummary> summarize(List<Merchant> found) {
        Map<Long, String> ownAvatars = new HashMap<>();
        for (Merchant merchant : found) {
            String own = ownAvatarOf(merchant);
            if (own != null) ownAvatars.put(merchant.id(), own);
        }
        Set<Long> ownersToAsk = found.stream()
                .filter(merchant -> !ownAvatars.containsKey(merchant.id()))
                .map(Merchant::ownerUserId)
                .collect(Collectors.toSet());
        Map<Long, IdentityAccountView> owners = ownersToAsk.isEmpty() ? Map.of() : accounts.findByIds(ownersToAsk);

        Map<Long, MerchantSummary> summaries = new HashMap<>();
        for (Merchant merchant : found) {
            String avatar = ownAvatars.get(merchant.id());
            if (avatar == null) {
                IdentityAccountView owner = owners.get(merchant.ownerUserId());
                avatar = owner == null ? null : safeAvatar(owner.avatar());
            }
            summaries.put(merchant.id(), new MerchantSummary(merchant.id(), merchant.displayName(), avatar));
        }
        return Map.copyOf(summaries);
    }

    private static String safeAvatar(String url) {
        String normalized = AvatarUrlNormalizer.normalizeForResponse(url);
        return normalized.isEmpty() ? null : normalized;
    }
}
