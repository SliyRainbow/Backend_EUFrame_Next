package com.eypasoft.euframe.user.decoration.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.user.api.DecorationKind;
import com.eypasoft.euframe.user.decoration.application.DecorationShopService.PurchaseCommand;
import com.eypasoft.euframe.user.decoration.domain.CatalogItem;
import com.eypasoft.euframe.user.decoration.domain.DecorationLook;
import com.eypasoft.euframe.user.decoration.domain.OwnedItem;
import com.eypasoft.euframe.user.ledger.application.RecordingWalletPayment;
import com.eypasoft.euframe.user.ledger.application.WalletCheckout;
import com.eypasoft.euframe.user.ledger.domain.WalletAsset;
import com.eypasoft.euframe.user.ledger.domain.WalletPrice;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 系统商城的购买：扣多少只认库里的标价，确认价对不上一分不扣；同一个幂等键只成交一次；
 * 第一次买从现在起算、再买是续费、永久的不再卖；钱不够什么都不留下。
 */
class DecorationShopServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-04T08:00:00Z");
    private static final long BUYER = 7L;

    private final InMemoryDecorations store = new InMemoryDecorations();
    private final RecordingWalletPayment wallet = new RecordingWalletPayment();
    private final DecorationShopService shop =
            new DecorationShopService(store, store, store, new WalletCheckout(wallet), Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void theShopListsOnlyListedItemsOfTheChosenKindInOrder() {
        CatalogItem second = frame("樱花", 500L, null, 30, true, 2);
        CatalogItem first = frame("星河", 300L, null, 30, true, 1);
        frame("下架的", 300L, null, 30, false, 0);
        title("元老", 300L, null, true);

        assertThat(shop.listForSale(DecorationKind.AVATAR_FRAME, new PageWindow(0, 10)).content())
                .extracting(DecorationItemView::id).containsExactly(first.id(), second.id());
        assertThat(shop.listForSale(null, new PageWindow(0, 10)).totalElements()).isEqualTo(3);
    }

    @Test
    void aFirstPurchaseChargesTheListedPriceAndGrantsTheItem() {
        CatalogItem sakura = frame("樱花", 500L, null, 30, true, 0);

        PurchaseReceipt receipt = shop.purchase(BUYER, pay(sakura, WalletAsset.POINTS, "500", "key-1"));

        assertThat(receipt.paymentMethod()).isEqualTo(WalletAsset.POINTS);
        assertThat(receipt.paidPoints()).isEqualTo(500L);
        assertThat(receipt.paidAmount()).isNull();
        assertThat(receipt.expiresAt()).isEqualTo(NOW.plus(Duration.ofDays(30)));
        assertThat(receipt.purchaseNo()).startsWith("D20261004080000").hasSize(23);
        assertThat(wallet.debits()).singleElement().satisfies(debit -> {
            assertThat(debit.userId()).isEqualTo(BUYER);
            assertThat(debit.asset()).isEqualTo("POINTS");
            assertThat(debit.amount()).isEqualByComparingTo("500");
            assertThat(debit.businessType()).isEqualTo("DECORATION_PURCHASE");
            // 单号就是钱包流水的幂等键
            assertThat(debit.businessKey()).isEqualTo(receipt.purchaseNo());
            assertThat(debit.description()).isEqualTo("购买装扮「樱花」");
        });
        assertThat(store.findOwned(BUYER, sakura.id())).hasValueSatisfying(owned ->
                assertThat(owned.expiresAt()).isEqualTo(NOW.plus(Duration.ofDays(30))));
        assertThat(store.purchases()).singleElement().satisfies(purchase -> {
            assertThat(purchase.durationDays()).isEqualTo(30);
            assertThat(purchase.idempotencyKey()).isEqualTo("key-1");
        });
        // 先锁衣柜再查幂等键
        assertThat(store.locks()).containsExactly(BUYER);
    }

    @Test
    void payingWithBalanceIsRejectedEvenWhenLegacyPriceAmountExistsAndShopViewNullsPriceAmount() {
        CatalogItem elder = title("元老", 300L, new BigDecimal("6.00"), true);

        assertThat(shop.listForSale(DecorationKind.USER_TITLE, new PageWindow(0, 10)).content())
                .singleElement()
                .satisfies(view -> {
                    assertThat(view.pricePoints()).isEqualTo(300L);
                    assertThat(view.priceAmount()).isNull();
                });

        assertRefused(() -> shop.purchase(BUYER, pay(elder, WalletAsset.BALANCE, "6.00", "key-1")),
                400, "wallet.payment_method_unavailable");
        assertRefused(() -> shop.purchase(BUYER, pay(elder, null, "300", "key-2")),
                400, "wallet.payment_method_unavailable");
        assertThat(wallet.debits()).isEmpty();
        assertThat(store.purchases()).isEmpty();
    }

    @Test
    void buyingAgainRenewsFromTheCurrentExpiry() {
        CatalogItem sakura = frame("樱花", 500L, null, 30, true, 0);
        shop.purchase(BUYER, pay(sakura, WalletAsset.POINTS, "500", "key-1"));

        PurchaseReceipt renewal = shop.purchase(BUYER, pay(sakura, WalletAsset.POINTS, "500", "key-2"));

        assertThat(renewal.expiresAt()).isEqualTo(NOW.plus(Duration.ofDays(60)));
        assertThat(wallet.debits()).hasSize(2);
        assertThat(store.purchases()).hasSize(2);
    }

    @Test
    void aPermanentItemAlreadyOwnedIsNotSoldAgain() {
        CatalogItem elder = title("元老", 300L, null, true);
        shop.purchase(BUYER, pay(elder, WalletAsset.POINTS, "300", "key-1"));

        assertRefused(() -> shop.purchase(BUYER, pay(elder, WalletAsset.POINTS, "300", "key-2")),
                409, "decoration.already_owned");
        assertThat(wallet.debits()).hasSize(1);
    }

    @Test
    void theSameIdempotencyKeyGetsTheFirstPurchaseBackWithoutChargingAgain() {
        CatalogItem sakura = frame("樱花", 500L, null, 30, true, 0);
        PurchaseReceipt first = shop.purchase(BUYER, pay(sakura, WalletAsset.POINTS, "500", "key-1"));

        PurchaseReceipt retried = shop.purchase(BUYER, pay(sakura, WalletAsset.POINTS, "500", "key-1"));

        assertThat(retried).isEqualTo(first);
        assertThat(wallet.debits()).hasSize(1);
        assertThat(store.purchases()).hasSize(1);
        // 重试没有把有效期再续一遍
        assertThat(store.findOwned(BUYER, sakura.id()).map(OwnedItem::expiresAt))
                .contains(NOW.plus(Duration.ofDays(30)));
    }

    @Test
    void aKeyAlreadyUsedForAnotherPurchaseIsRefused() {
        CatalogItem sakura = frame("樱花", 500L, new BigDecimal("6.00"), 30, true, 0);
        CatalogItem stars = frame("星河", 300L, null, 30, true, 1);
        shop.purchase(BUYER, pay(sakura, WalletAsset.POINTS, "500", "key-1"));

        assertRefused(() -> shop.purchase(BUYER, pay(stars, WalletAsset.POINTS, "300", "key-1")),
                409, "decoration.idempotency_conflict");
        assertRefused(() -> shop.purchase(BUYER, pay(sakura, WalletAsset.BALANCE, "6.00", "key-1")),
                409, "decoration.idempotency_conflict");
        assertThat(wallet.debits()).hasSize(1);
    }

    @Test
    void aPriceThatMovedSinceTheBuyerSawItIsRefusedWithoutCharging() {
        CatalogItem sakura = frame("樱花", 500L, null, 30, true, 0);

        assertRefused(() -> shop.purchase(BUYER, pay(sakura, WalletAsset.POINTS, "400", "key-1")),
                409, "decoration.price_changed");
        assertRefused(() -> shop.purchase(BUYER, pay(sakura, WalletAsset.POINTS, null, "key-2")),
                409, "decoration.price_changed");
        assertThat(wallet.debits()).isEmpty();
        assertThat(store.purchases()).isEmpty();
    }

    @Test
    void onlyListedItemsCanBeBoughtAndOnlyTheWayTheyAreSold() {
        CatalogItem unlisted = frame("下架的", 500L, null, 30, false, 0);
        CatalogItem pointsOnly = frame("樱花", 500L, null, 30, true, 0);

        assertRefused(() -> shop.purchase(BUYER, pay(unlisted, WalletAsset.POINTS, "500", "key-1")),
                404, "decoration.item_not_found");
        assertRefused(() -> shop.purchase(BUYER, new PurchaseCommand(999L, WalletAsset.POINTS,
                new BigDecimal("500"), "key-2")), 404, "decoration.item_not_found");
        assertRefused(() -> shop.purchase(BUYER, pay(pointsOnly, WalletAsset.BALANCE, "5", "key-3")),
                400, "wallet.payment_method_unavailable");
        assertThat(wallet.debits()).isEmpty();
    }

    @Test
    void notEnoughMoneyLeavesNothingBehind() {
        CatalogItem sakura = frame("樱花", 500L, null, 30, true, 0);
        wallet.runOutOfMoney();

        assertRefused(() -> shop.purchase(BUYER, pay(sakura, WalletAsset.POINTS, "500", "key-1")),
                400, "wallet.balance_insufficient");
        assertThat(store.findOwned(BUYER, sakura.id())).isEmpty();
        assertThat(store.purchases()).isEmpty();
    }

    @Test
    void everyPurchaseCarriesAnIdempotencyKey() {
        CatalogItem sakura = frame("樱花", 500L, null, 30, true, 0);
        for (String key : new String[]{null, " ", "k".repeat(WalletCheckout.IDEMPOTENCY_KEY_MAX_LENGTH + 1)}) {
            assertRefused(() -> shop.purchase(BUYER, pay(sakura, WalletAsset.POINTS, "500", key)),
                    400, "wallet.purchase_key_invalid");
        }
        assertThat(store.locks()).isEmpty();
    }

    private CatalogItem frame(String name, Long points, BigDecimal amount, Integer days, boolean listed, int sortOrder) {
        return store.save(new CatalogItem(CatalogItem.UNSAVED_ID, DecorationKind.AVATAR_FRAME, name, null,
                new DecorationLook.AvatarFrame("/api/v1/media/" + (900 + sortOrder) + "/content"),
                new WalletPrice(points, amount), days, listed, sortOrder));
    }

    /** 永久的头衔。 */
    private CatalogItem title(String name, Long points, BigDecimal amount, boolean listed) {
        return store.save(new CatalogItem(CatalogItem.UNSAVED_ID, DecorationKind.USER_TITLE, name, null,
                new DecorationLook.Title(name, "#c27c00"), new WalletPrice(points, amount), null, listed, 0));
    }

    private static PurchaseCommand pay(CatalogItem item, WalletAsset method, String confirmed, String key) {
        return new PurchaseCommand(item.id(), method, confirmed == null ? null : new BigDecimal(confirmed), key);
    }

    private static void assertRefused(Runnable action, int status, String messageKey) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(BusinessException.class, e -> {
            assertThat(e.getStatus()).isEqualTo(status);
            assertThat(e.getMessageKey()).isEqualTo(messageKey);
        });
    }
}
