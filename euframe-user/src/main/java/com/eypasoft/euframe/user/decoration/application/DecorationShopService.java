package com.eypasoft.euframe.user.decoration.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.user.api.DecorationKind;
import com.eypasoft.euframe.user.decoration.application.port.out.DecorationCatalogPersistencePort;
import com.eypasoft.euframe.user.decoration.application.port.out.PurchasePersistencePort;
import com.eypasoft.euframe.user.decoration.application.port.out.WardrobePersistencePort;
import com.eypasoft.euframe.user.decoration.domain.CatalogItem;
import com.eypasoft.euframe.user.decoration.domain.OwnedItem;
import com.eypasoft.euframe.user.decoration.domain.Purchase;
import com.eypasoft.euframe.user.ledger.application.WalletCheckout;
import com.eypasoft.euframe.user.ledger.domain.WalletAsset;
import com.eypasoft.euframe.user.ledger.domain.WalletCharge;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;

/**
 * 系统商城：列出在卖的装扮，用钱包（积分或余额）买下。
 *
 * <p>钱只认服务端：扣多少由库里的标价决定。买家提交的确认价只用来发现「看到的价已经变了」，
 * 对不上就 409、一分不扣，请买家看过新价再买；它从不作为扣款金额。</p>
 *
 * <p>扣款与发放在同一个事务里：钱包扣了、装扮没到手（或反过来）的状态不会被提交。</p>
 */
@Service
public class DecorationShopService {

    /** 钱包流水的业务类型。 */
    static final String WALLET_BUSINESS_TYPE = "DECORATION_PURCHASE";
    /** 装扮购买单号的前缀，与充值单（R）、内容通行证（P）一眼可辨。 */
    private static final char PURCHASE_NO_PREFIX = 'D';

    private final DecorationCatalogPersistencePort catalog;
    private final WardrobePersistencePort wardrobe;
    private final PurchasePersistencePort purchases;
    private final WalletCheckout checkout;
    private final Clock clock;

    @Autowired
    DecorationShopService(DecorationCatalogPersistencePort catalog, WardrobePersistencePort wardrobe,
                          PurchasePersistencePort purchases, WalletCheckout checkout) {
        this(catalog, wardrobe, purchases, checkout, Clock.systemUTC());
    }

    DecorationShopService(DecorationCatalogPersistencePort catalog, WardrobePersistencePort wardrobe,
                          PurchasePersistencePort purchases, WalletCheckout checkout, Clock clock) {
        this.catalog = catalog;
        this.wardrobe = wardrobe;
        this.purchases = purchases;
        this.checkout = checkout;
        this.clock = clock;
    }

    /** 在卖的装扮。@param kind 空为全部种类 */
    @Transactional(readOnly = true)
    public PageResult<DecorationItemView> listForSale(DecorationKind kind, PageWindow page) {
        return catalog.findListed(kind, page).map(DecorationItemView::of);
    }

    /**
     * 买一件装扮：第一次买到从现在起算，再买是续费（永久拥有的不能再买）。
     *
     * <p>先锁这个人的衣柜再查幂等键：同一个键的并发重试排在后面，看得见先到的那一笔，
     * 原样拿回它的结果，不会扣第二次钱。同一个键换了装扮或付法是 409。</p>
     *
     * <p>余额或积分不够是钱包抛出的 400（wallet.balance_insufficient），整笔回滚。</p>
     */
    @Transactional
    public PurchaseReceipt purchase(long userId, PurchaseCommand command) {
        String idempotencyKey = WalletCheckout.requireIdempotencyKey(command.idempotencyKey());
        wardrobe.lock(userId);
        Optional<Purchase> previous = purchases.findByIdempotencyKey(userId, idempotencyKey);
        if (previous.isPresent()) return replay(previous.get(), command);

        CatalogItem item = catalog.findById(command.itemId()).filter(CatalogItem::listed)
                .orElseThrow(() -> new BusinessException(404, "decoration.item_not_found", "这件装扮不存在或已下架"));
        if (command.paymentMethod() != WalletAsset.POINTS) {
            throw new BusinessException(400, "wallet.payment_method_unavailable", "装扮商城仅支持积分兑换");
        }
        WalletCharge charge = item.price().chargeFor(WalletAsset.POINTS);
        if (!charge.matches(command.confirmedPrice())) {
            throw new BusinessException(409, "decoration.price_changed", "价格有变动，请确认新的价格后再购买");
        }

        Instant now = clock.instant();
        OwnedItem owned = wardrobe.findOwned(userId, item.id())
                .map(existing -> existing.renew(item.durationDays(), now))
                .orElseGet(() -> OwnedItem.grant(userId, item.id(), item.durationDays(), now));
        Purchase purchase = Purchase.of(WalletCheckout.newPurchaseNo(PURCHASE_NO_PREFIX, now), item, owned, charge,
                idempotencyKey, now);
        checkout.pay(userId, charge, WALLET_BUSINESS_TYPE, purchase.purchaseNo(), "购买装扮「" + item.name() + "」");
        wardrobe.saveOwned(owned);
        return PurchaseReceipt.of(purchases.save(purchase));
    }

    private static PurchaseReceipt replay(Purchase previous, PurchaseCommand command) {
        if (!previous.isSameRequest(command.itemId(), command.paymentMethod())) {
            throw new BusinessException(409, "decoration.idempotency_conflict", "这次请求的标识已用于另一笔购买，请刷新后重试");
        }
        return PurchaseReceipt.of(previous);
    }

    /**
     * @param confirmedPrice 买家下单前看到的价钱（积分付是积分数，余额付是元）
     * @param idempotencyKey 请求头 Idempotency-Key：重试、双击都带同一个
     */
    public record PurchaseCommand(long itemId, WalletAsset paymentMethod, BigDecimal confirmedPrice,
                                  String idempotencyKey) { }
}
