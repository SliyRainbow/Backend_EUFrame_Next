package com.eypasoft.euframe.commerce.merchant.application;

import com.eypasoft.euframe.commerce.merchant.application.port.out.MerchantPersistencePort;
import com.eypasoft.euframe.commerce.merchant.domain.Merchant;
import com.eypasoft.euframe.common.exception.BusinessException;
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
 * 为店面、购物车和订单批量提供店铺名片。
 *
 * <p>优先使用店铺头像，否则读取店主当前头像；地址通过 {@link AvatarUrlNormalizer} 校验。</p>
 */
@Service
public class MerchantDirectory {

    private final MerchantPersistencePort merchants;
    private final IdentityAccountDirectory accounts;

    public MerchantDirectory(MerchantPersistencePort merchants, IdentityAccountDirectory accounts) {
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

    /** 公开店面仅允许访问营业中的店铺。 */
    @Transactional(readOnly = true)
    public Merchant requireActive(long merchantId) {
        return merchants.findAllByIds(List.of(merchantId)).stream()
                .filter(merchant -> merchant.id() == merchantId && merchant.isActive())
                .findFirst()
                .orElseThrow(() -> new BusinessException(404, "commerce.merchant.not_found", "店铺不存在"));
    }

    /** 判断店铺是否已处于永久关停（CLOSED）状态，供售后与平台仲裁跳过失效店主流程。 */
    @Transactional(readOnly = true)
    public boolean isClosed(long merchantId) {
        return merchants.findAllByIds(List.of(merchantId)).stream()
                .anyMatch(merchant -> merchant.id() == merchantId
                        && merchant.status() == com.eypasoft.euframe.commerce.domain.MerchantStatus.CLOSED);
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
            summaries.put(merchant.id(), new MerchantSummary(merchant.id(), merchant.displayName(), avatar, merchant.isActive()));
        }
        return Map.copyOf(summaries);
    }

    private static String safeAvatar(String url) {
        String normalized = AvatarUrlNormalizer.normalizeForResponse(url);
        return normalized.isEmpty() ? null : normalized;
    }
}
