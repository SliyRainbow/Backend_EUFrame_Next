package com.eypasoft.euframe.commerce.merchant.application;

import com.eypasoft.euframe.commerce.application.port.in.AdministerMerchantUseCase;
import com.eypasoft.euframe.commerce.domain.MerchantStatus;
import com.eypasoft.euframe.commerce.merchant.application.port.out.MerchantPersistencePort;
import com.eypasoft.euframe.commerce.merchant.domain.Merchant;
import com.eypasoft.euframe.commerce.merchant.domain.MerchantEvent;
import com.eypasoft.euframe.commerce.merchant.domain.MerchantEvent.Action;
import com.eypasoft.euframe.commerce.merchant.domain.MerchantTier;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 平台对店铺的处置。
 *
 * <p>暂停与关店不用另去改商品或订单：能不能卖（{@link MerchantSalePolicy}）、货架上看不看得到、
 * 能不能改商品与发货，都在用到的那一刻读店铺状态。所以处置只有两件事——改店铺、留记录，同一事务。</p>
 */
@Service
public class MerchantAdministrationService implements AdministerMerchantUseCase {

    private final MerchantPersistencePort merchants;
    private final MerchantDirectory directory;
    private final IdentityAccountDirectory accounts;

    public MerchantAdministrationService(MerchantPersistencePort merchants, MerchantDirectory directory,
                                         IdentityAccountDirectory accounts) {
        this.merchants = merchants;
        this.directory = directory;
        this.accounts = accounts;
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<MerchantAdminView> list(MerchantStatus status, PageWindow window) {
        PageResult<Merchant> page = merchants.findAll(status, window);
        Map<String, MerchantTier> tiers = tiersByCode();
        Map<Long, IdentityAccountView> owners = accountsOf(page.content().stream().map(Merchant::ownerUserId).toList());
        Map<Long, MerchantSummary> cards = directory.summariesOfShops(page.content());
        return page.map(merchant -> toView(merchant, cards.get(merchant.id()), tiers, owners));
    }

    @Override
    @Transactional(readOnly = true)
    public MerchantAdminView get(long merchantId) {
        return toView(find(merchantId));
    }

    @Override
    @Transactional
    public MerchantAdminView suspend(long merchantId, long adminUserId, String reason) {
        return changeStatus(merchantId, MerchantStatus.SUSPENDED, Action.SUSPEND, adminUserId, reason);
    }

    @Override
    @Transactional
    public MerchantAdminView reactivate(long merchantId, long adminUserId, String reason) {
        return changeStatus(merchantId, MerchantStatus.ACTIVE, Action.REACTIVATE, adminUserId, reason);
    }

    @Override
    @Transactional
    public MerchantAdminView close(long merchantId, long adminUserId, String reason) {
        return changeStatus(merchantId, MerchantStatus.CLOSED, Action.CLOSE, adminUserId, reason);
    }

    @Override
    @Transactional
    public MerchantAdminView changeTier(long merchantId, long adminUserId, String tierCode, String reason) {
        String target = tierCode == null ? "" : tierCode.strip();
        if (!tiersByCode().containsKey(target)) {
            throw new BusinessException(400, "commerce.merchant.tier_not_found", "抽成分级不存在");
        }
        Merchant current = lock(merchantId);
        Merchant changed = current.withTier(target);
        return toView(merchants.recordAdministration(changed, MerchantEvent.of(merchantId, Action.CHANGE_TIER,
                current.tierCode(), target, adminUserId, reason)));
    }

    @Override
    @Transactional(readOnly = true)
    public List<MerchantEventView> events(long merchantId) {
        find(merchantId);
        List<MerchantEvent> history = merchants.findEvents(merchantId);
        Map<Long, IdentityAccountView> actors = accountsOf(history.stream().map(MerchantEvent::actorUserId).toList());
        return history.stream().map(event -> new MerchantEventView(event.id(), event.action().name(),
                event.fromValue(), event.toValue(), event.actorUserId(), nameOf(actors.get(event.actorUserId())),
                event.reason(), event.createdAt())).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<MerchantTierView> tiers() {
        return merchants.findTiers().stream().map(tier -> new MerchantTierView(tier.code(), tier.displayName(),
                tier.commissionRate(), tier.description())).toList();
    }

    private MerchantAdminView changeStatus(long merchantId, MerchantStatus target, Action action, long adminUserId,
                                           String reason) {
        Merchant current = lock(merchantId);
        Merchant changed = current.withStatus(target);
        return toView(merchants.recordAdministration(changed, MerchantEvent.of(merchantId, action,
                current.status().name(), target.name(), adminUserId, reason)));
    }

    /** 锁住店铺行再改：两个管理员同时处置同一家店时排队，后到的看到的是先到的结果。 */
    private Merchant lock(long merchantId) {
        return merchants.findByIdForUpdate(merchantId).orElseThrow(MerchantAdministrationService::notFound);
    }

    private Merchant find(long merchantId) {
        return merchants.findAllByIds(List.of(merchantId)).stream().findFirst()
                .orElseThrow(MerchantAdministrationService::notFound);
    }

    private MerchantAdminView toView(Merchant merchant) {
        return toView(merchant, directory.summaryOf(merchant), tiersByCode(), accountsOf(List.of(merchant.ownerUserId())));
    }

    private MerchantAdminView toView(Merchant merchant, MerchantSummary card, Map<String, MerchantTier> tiers,
                                     Map<Long, IdentityAccountView> owners) {
        MerchantTier tier = tiers.get(merchant.tierCode());
        IdentityAccountView owner = owners.get(merchant.ownerUserId());
        return new MerchantAdminView(merchant.id(), merchant.ownerUserId(), nameOf(owner), avatarOf(owner),
                merchant.displayName(), merchant.summary(), card == null ? null : card.avatarUrl(),
                merchant.status(), merchant.tierCode(), tier == null ? null : tier.displayName(),
                tier == null ? null : tier.commissionRate());
    }

    private Map<String, MerchantTier> tiersByCode() {
        return merchants.findTiers().stream().collect(Collectors.toMap(MerchantTier::code, Function.identity()));
    }

    private Map<Long, IdentityAccountView> accountsOf(Collection<Long> userIds) {
        return userIds.isEmpty() ? Map.of() : accounts.findByIds(userIds.stream().distinct().toList());
    }

    private static String nameOf(IdentityAccountView account) {
        return account == null ? null : account.displayName();
    }

    private static String avatarOf(IdentityAccountView account) {
        if (account == null || account.avatar() == null || account.avatar().isBlank()) {
            return null;
        }
        return account.avatar();
    }

    private static BusinessException notFound() {
        return new BusinessException(404, "commerce.merchant.not_found", "店铺不存在");
    }
}
