package com.eypasoft.euframe.user.accesspass.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.BusinessClock;
import com.eypasoft.euframe.user.accesspass.application.port.out.AccessPassPersistencePort;
import com.eypasoft.euframe.user.accesspass.application.port.out.AccountBirthdayPort;
import com.eypasoft.euframe.user.accesspass.application.port.out.PassPlanPersistencePort;
import com.eypasoft.euframe.user.accesspass.application.port.out.PassPurchasePersistencePort;
import com.eypasoft.euframe.user.accesspass.application.port.out.PassPurchaseHistoryPort;
import com.eypasoft.euframe.user.accesspass.domain.PassMethod;
import com.eypasoft.euframe.user.accesspass.domain.AccessPass;
import com.eypasoft.euframe.user.accesspass.domain.PassPlan;
import com.eypasoft.euframe.user.accesspass.domain.PassPurchase;
import com.eypasoft.euframe.user.accesspass.domain.PlanOutcome;
import com.eypasoft.euframe.user.accesspass.domain.UnavailableReason;
import com.eypasoft.euframe.user.ledger.application.WalletCheckout;
import com.eypasoft.euframe.user.ledger.domain.WalletAsset;
import com.eypasoft.euframe.user.ledger.domain.WalletCharge;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.Period;
import java.util.List;
import java.util.Optional;

/** 高级通行证结账：服务端报价、成年校验、按用户加锁及幂等扣款；兑换与权益发放在同一事务中完成。 */
@Service
public class ContentPassShopService {

    /** 钱包流水的业务类型。 */
    static final String WALLET_BUSINESS_TYPE = "CONTENT_PASS_PURCHASE";
    /** 通行证购买单号的前缀，与充值单（R）、装扮（D）一眼可辨。 */
    private static final char PURCHASE_NO_PREFIX = 'P';
    static final int ADULT_AGE = 18;

    private final PassPlanPersistencePort plans;
    private final AccessPassPersistencePort passes;
    private final PassPurchasePersistencePort purchases;
    private final AccountBirthdayPort birthdays;
    private final WalletCheckout checkout;
    private final BusinessClock clock;
    private final PassPurchaseHistoryPort history;

    public ContentPassShopService(PassPlanPersistencePort plans, AccessPassPersistencePort passes,
                                  PassPurchasePersistencePort purchases, AccountBirthdayPort birthdays,
                                  WalletCheckout checkout, BusinessClock clock, PassPurchaseHistoryPort history) {
        this.plans = plans;
        this.passes = passes;
        this.purchases = purchases;
        this.birthdays = birthdays;
        this.checkout = checkout;
        this.clock = clock;
        this.history = history;
    }

    /** 自己的通行证，以及每一档在卖的套餐买下会怎样。按生日算未满 18 岁的，成人分级的几档直接标成不能买。 */
    @Transactional(readOnly = true)
    public PassOverview overviewOf(long userId) {
        Instant now = clock.now();
        AccessPass current = passes.findCurrent(userId).orElse(null);
        boolean minor = isKnownMinor(userId);
        List<PassOverview.PlanOffer> offers = plans.findListed().stream()
                .filter(PassPlan::supported)
                .map(plan -> PassOverview.PlanOffer.of(plan, minor && plan.rating().adultsOnly()
                        ? new PlanOutcome.Unavailable(UnavailableReason.UNDER_AGE)
                        : plan.outcomeFor(current, now), current == null ? null : current.expiresAt()))
                .toList();
        String name = current != null && current.method() == PassMethod.PURCHASE
                ? history.nameForGrant(userId, current.grantedAt()).orElse("高级通行证") : "高级通行证";
        return new PassOverview(current == null ? null : PassOverview.MyPass.of(current, now, name), offers);
    }

    /**
     * 买一档套餐。先锁住这个人的通行证再查幂等键：同一个键的并发重试排在后面，看得见先到的那一笔，
     * 原样拿回它的结果，不会扣第二次钱；同一个键换了套餐或付法是 409。
     *
     * <p>余额或积分不够是钱包抛出的 400（wallet.balance_insufficient），整笔回滚。</p>
     */
    @Transactional
    public PassPurchaseReceipt purchase(long userId, PurchaseCommand command) {
        String idempotencyKey = WalletCheckout.requireIdempotencyKey(command.idempotencyKey());
        passes.lock(userId);
        Optional<PassPurchase> previous = purchases.findByIdempotencyKey(userId, idempotencyKey);
        if (previous.isPresent()) return replay(previous.get(), command);

        PassPlan plan = plans.findById(command.planId()).filter(PassPlan::listed)
                .filter(PassPlan::supported)
                .orElseThrow(() -> new BusinessException(404, "content_pass.plan_not_found", "这档通行证不存在或已下架"));
        if (command.paymentMethod() != WalletAsset.POINTS) {
            throw new BusinessException(400, "wallet.payment_method_unavailable", "内容通行证仅支持积分兑换");
        }
        requireEligibleAge(userId, plan, command.ageAttested());
        WalletCharge charge = plan.price().chargeFor(WalletAsset.POINTS);
        if (!charge.matches(command.confirmedPrice())) {
            throw new BusinessException(409, "content_pass.price_changed", "价格有变动，请确认新的价格后再购买");
        }

        Instant now = clock.now();
        AccessPass current = passes.findCurrent(userId).orElse(null);
        PlanOutcome.Available outcome = switch (plan.outcomeFor(current, now)) {
            case PlanOutcome.Available available -> available;
            case PlanOutcome.Unavailable unavailable -> throw unavailable.reason().toException();
        };
        if (outcome.shortensCurrent() && !command.acceptShorterPass()) {
            throw new BusinessException(409, "content_pass.shortens_current", "升级该套餐会缩短当前通行证剩余有效期，请勾选确认后再购买");
        }
        String purchaseNo = WalletCheckout.newPurchaseNo(PURCHASE_NO_PREFIX, now);
        checkout.pay(userId, charge, WALLET_BUSINESS_TYPE, purchaseNo, "购买内容通行证「" + plan.name() + "」");
        passes.save(AccessPass.purchased(current, userId, plan.rating(), outcome.expiresAt(),
                "购买「" + plan.name() + "」（" + purchaseNo + "）", now));
        return PassPurchaseReceipt.of(purchases.save(PassPurchase.of(purchaseNo, userId, plan, charge, outcome,
                command.ageAttested(), idempotencyKey, now)));
    }

    private static PassPurchaseReceipt replay(PassPurchase previous, PurchaseCommand command) {
        if (!previous.isSameRequest(command.planId(), command.paymentMethod())) {
            throw new BusinessException(409, "content_pass.idempotency_conflict", "这次请求的标识已用于另一笔购买，请刷新后重试");
        }
        return PassPurchaseReceipt.of(previous);
    }

    /** 成人分级：必须声明已满 18 周岁；资料里的生日说没满的，声明了也不卖。 */
    private void requireEligibleAge(long userId, PassPlan plan, boolean ageAttested) {
        if (!plan.rating().adultsOnly()) return;
        if (!ageAttested) {
            throw new BusinessException(400, "content_pass.age_attestation_required", "购买这一档通行证需要确认你已年满 18 周岁");
        }
        if (isKnownMinor(userId)) throw UnavailableReason.UNDER_AGE.toException();
    }

    private boolean isKnownMinor(long userId) {
        return birthdays.birthdayOf(userId)
                .map(birthday -> Period.between(birthday, clock.today()).getYears() < ADULT_AGE)
                .orElse(false);
    }

    /**
     * @param confirmedPrice    买家看到的价钱（积分付是积分数，余额付是元）
     * @param acceptShorterPass 保留原请求协议；当前套餐均为续期，不会缩短权益
     * @param ageAttested       买家声明已满 18 周岁
     * @param idempotencyKey    请求头 Idempotency-Key：重试、双击都带同一个
     */
    public record PurchaseCommand(long planId, WalletAsset paymentMethod, BigDecimal confirmedPrice,
                                  boolean acceptShorterPass, boolean ageAttested, String idempotencyKey) { }
}
