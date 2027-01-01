package com.eypasoft.euframe.commerce.merchant.application;

import com.eypasoft.euframe.commerce.common.MallAvailabilityGuard;
import com.eypasoft.euframe.commerce.merchant.domain.Merchant;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.common.utils.AvatarUrlNormalizer;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 公开店铺资料及客服接待账号解析；消息投递仍由消息模块负责。 */
@Service
@Transactional(readOnly = true)
public class StorefrontShopService {
    private final MerchantDirectory merchants;
    private final IdentityAccountDirectory accounts;
    private final RuntimeSettingsProvider settings;

    public StorefrontShopService(MerchantDirectory merchants,
                                 IdentityAccountDirectory accounts, RuntimeSettingsProvider settings) {
        this.merchants = merchants;
        this.accounts = accounts;
        this.settings = settings;
    }

    public ShopView get(long merchantId) {
        return view(requireShop(merchantId));
    }

    /** 接待账号由店主关系确定，不允许调用方指定收件人。 */
    public ContactAccount contact(Long actorId, long merchantId) {
        if (actorId == null || actorId <= 0) {
            throw new BusinessException(401, "api.authentication_required", "请先登录");
        }
        Merchant merchant = requireShop(merchantId);
        var account = accounts.findById(merchant.ownerUserId()).filter(candidate -> candidate.active())
                .orElseThrow(() -> new BusinessException(409, "commerce.shop.contact_unavailable", "店铺客服暂不可用"));
        return new ContactAccount(view(merchant), Long.toString(account.id()), account.displayName(),
                AvatarUrlNormalizer.normalizeForResponse(account.avatar()));
    }

    private Merchant requireShop(long merchantId) {
        MallAvailabilityGuard.requireEnabled(settings);
        return merchants.requireActive(merchantId);
    }

    private ShopView view(Merchant merchant) {
        MerchantSummary summary = merchants.summaryOf(merchant);
        return new ShopView(Long.toString(merchant.id()), summary.displayName(), merchant.summary(), summary.avatarUrl());
    }

    public record ShopView(String id, String displayName, String summary, String avatarUrl) { }
    public record ContactAccount(ShopView shop, String userId, String displayName, String avatarUrl) { }
}
