package com.eypasoft.euframe.commerce.merchant.application;

import com.eypasoft.euframe.commerce.merchant.application.port.out.MerchantPersistencePort;
import com.eypasoft.euframe.commerce.merchant.domain.Merchant;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.utils.AvatarUrlNormalizer;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/**
 * 商户工作台的身份入口：回答「我的店是哪家、现在能不能经营」。
 *
 * <p>一家店只有一个管理账号——店主。商户后台的每个用例都从这里取「我的店」，而不是各自去查：
 * 「怎样算有权进这个后台」只有一处定义。</p>
 *
 * <p>与入驻（{@link MerchantOnboardingService}）分开：那是「还不是商户的人怎么成为商户」，
 * 这里是「已经是商户的人怎么经营」。两件事的读者、权限与生命周期都不同。</p>
 */
@Service
public class MerchantWorkspaceService {

    private final MerchantPersistencePort merchants;
    private final MerchantDirectory directory;

    public MerchantWorkspaceService(MerchantPersistencePort merchants, MerchantDirectory directory) {
        this.merchants = merchants;
        this.directory = directory;
    }

    /**
     * 商户后台看到的「我的店」：店铺 + 生效的店铺头像。
     *
     * @param avatarUrl 店铺头像（自己设的，否则店主头像，见 {@link MerchantDirectory}）；都没有时为 null
     */
    public record Workspace(Merchant merchant, String avatarUrl) {
    }

    /**
     * 我的店铺；还没开店时为空。
     *
     * <p>返回 {@code Optional} 而不是抛异常：前端要据此决定显示「进入商户中心」
     * 还是「申请入驻」，用异常表达一个正常状态会逼调用方把错误当控制流。</p>
     */
    @Transactional(readOnly = true)
    public Optional<Workspace> findMine(long userId) {
        return merchants.findByOwner(userId).map(this::toWorkspace);
    }

    /**
     * 我的店，没有就是 403。
     *
     * <p>这里用 403 而不是商户侧惯用的 404：被拒的不是某个具体对象，而是整个后台，
     * 不存在「用状态码枚举出别人的东西」的问题，而前端需要据此把用户导去入驻页。</p>
     */
    @Transactional(readOnly = true)
    public Merchant requireMerchant(long userId) {
        return merchants.findByOwner(userId).orElseThrow(() ->
                new BusinessException(403, "commerce.merchant.not_found", "你还没有开店"));
    }

    /**
     * 我的店，并要求它可经营。
     *
     * <p>被平台停用/关闭的店仍能进后台查看（否则店主只看到一个无解的错误），
     * 但不能再发货、改商品——那些用例走这个方法。</p>
     */
    @Transactional(readOnly = true)
    public Merchant requireActiveMerchant(long userId) {
        Merchant merchant = requireMerchant(userId);
        if (!merchant.isActive()) {
            throw new BusinessException(403, "commerce.merchant.not_active", "店铺当前不可经营，请联系平台");
        }
        return merchant;
    }

    /**
     * 我的店，并要求它还能履约（发货、售后）。
     *
     * <p>被平台暂停的店不能再卖、不能改商品，但买家已经付了款的单仍要发出去——钱付了不能因为店被暂停而落空；
     * 关闭的店不能，它名下没完成的单由平台处理。</p>
     */
    @Transactional(readOnly = true)
    public Merchant requireFulfillingMerchant(long userId) {
        Merchant merchant = requireMerchant(userId);
        if (!merchant.canFulfilOrders()) {
            throw new BusinessException(403, "commerce.merchant.closed", "店铺已关闭，请联系平台");
        }
        return merchant;
    }

    /**
     * 店主改店铺资料。店铺状态与抽成分级是平台的事，不经这里。
     *
     * <p>店铺头像与用户头像同一口径（{@link AvatarUrlNormalizer}）：站内上传的地址或 https 地址，
     * 其余拒收——它会出现在每个买家看的商品页上。留空即「不设，用店主头像」。</p>
     */
    @Transactional
    public Workspace updateProfile(long userId, String displayName, String summary, String logoUrl) {
        Merchant merchant = requireActiveMerchant(userId);
        String logo = AvatarUrlNormalizer.normalizeForWrite(logoUrl);
        return toWorkspace(merchants.save(merchant.withProfile(displayName, summary, logo.isEmpty() ? null : logo)));
    }

    private Workspace toWorkspace(Merchant merchant) {
        return new Workspace(merchant, directory.summaryOf(merchant).avatarUrl());
    }
}
