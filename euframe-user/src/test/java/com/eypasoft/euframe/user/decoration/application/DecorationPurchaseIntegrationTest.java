package com.eypasoft.euframe.user.decoration.application;

import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import com.eypasoft.euframe.user.api.DecorationKind;
import com.eypasoft.euframe.user.decoration.adapter.out.persistence.DecorationPersistence;
import com.eypasoft.euframe.user.decoration.application.DecorationShopService.PurchaseCommand;
import com.eypasoft.euframe.user.decoration.application.port.out.PurchasePersistencePort;
import com.eypasoft.euframe.user.decoration.domain.CatalogItem;
import com.eypasoft.euframe.user.decoration.domain.DecorationLook;
import com.eypasoft.euframe.user.decoration.domain.Purchase;
import com.eypasoft.euframe.user.ledger.application.RecordingWalletPayment;
import com.eypasoft.euframe.user.ledger.application.WalletCheckout;
import com.eypasoft.euframe.user.ledger.domain.WalletAsset;
import com.eypasoft.euframe.user.ledger.domain.WalletPrice;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 购买在真实 PostgreSQL 上的两条底线：扣款、发放、记账在一个事务里，任何一步失败都不留下半笔；
 * 同一个幂等键的并发重试只成交一次、只扣一次钱（衣柜锁让后到的看见先到的那一笔）。
 */
class DecorationPurchaseIntegrationTest {

    private static final Instant NOW = Instant.parse("2026-10-04T08:00:00Z");
    private static final long BUYER = 9211L;

    private DecorationPersistence persistence;
    private final RecordingWalletPayment wallet = new RecordingWalletPayment();
    private final List<Long> itemIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        persistence = DecorationPersistence.open(PostgresIntegrationDatabase.dataSource(), Clock.fixed(NOW, ZoneOffset.UTC));
        persistence.createAccount(BUYER, 1);
    }

    @AfterEach
    void tearDown() {
        persistence.drop(List.of(BUYER), itemIds);
        persistence.close();
    }

    @Test
    void aPurchaseWritesTheOwnershipAndTheRecordTogether() {
        CatalogItem sakura = listedFrame();
        PurchaseReceipt receipt = shop(persistence.purchases()).purchase(BUYER, buy(sakura, "key-1"));

        assertThat(persistence.wardrobe().findOwned(BUYER, sakura.id())).isPresent();
        assertThat(persistence.purchases().findByIdempotencyKey(BUYER, "key-1"))
                .hasValueSatisfying(purchase -> assertThat(purchase.purchaseNo()).isEqualTo(receipt.purchaseNo()));
        assertThat(wallet.debits()).singleElement()
                .satisfies(debit -> assertThat(debit.businessKey()).isEqualTo(receipt.purchaseNo()));
    }

    @Test
    void aFailureAfterTheDebitLeavesNothingBehind() {
        CatalogItem sakura = listedFrame();
        PurchasePersistencePort failingRecords = new PurchasePersistencePort() {
            @Override
            public Optional<Purchase> findByIdempotencyKey(long userId, String idempotencyKey) {
                return persistence.purchases().findByIdempotencyKey(userId, idempotencyKey);
            }

            @Override
            public Purchase save(Purchase purchase) {
                throw new IllegalStateException("记账失败");
            }
        };

        assertThatThrownBy(() -> shop(failingRecords).purchase(BUYER, buy(sakura, "key-1")))
                .hasMessage("记账失败");
        // 发放随事务回滚（真实钱包的扣款也在这个事务里，一起回滚）
        assertThat(persistence.wardrobe().findOwned(BUYER, sakura.id())).isEmpty();
    }

    @Test
    void concurrentRetriesWithTheSameKeyChargeOnce() throws Exception {
        CatalogItem sakura = listedFrame();
        DecorationShopService shop = shop(persistence.purchases());
        int attempts = 4;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(attempts);
        try {
            List<Future<PurchaseReceipt>> results = new ArrayList<>();
            for (int i = 0; i < attempts; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    return shop.purchase(BUYER, buy(sakura, "double-click"));
                }));
            }
            start.countDown();
            List<PurchaseReceipt> receipts = new ArrayList<>();
            for (Future<PurchaseReceipt> result : results) receipts.add(result.get(30, TimeUnit.SECONDS));

            assertThat(receipts).allSatisfy(receipt -> assertThat(receipt).isEqualTo(receipts.getFirst()));
            assertThat(wallet.debits()).hasSize(1);
            assertThat(persistence.jdbc().queryForObject("SELECT count(*) FROM decoration.purchase WHERE user_id = ?",
                    Long.class, BUYER)).isEqualTo(1L);
        } finally {
            pool.shutdownNow();
        }
    }

    private DecorationShopService shop(PurchasePersistencePort purchases) {
        return persistence.transactional(new DecorationShopService(persistence.catalog(), persistence.wardrobe(),
                purchases, new WalletCheckout(wallet), Clock.fixed(NOW, ZoneOffset.UTC)));
    }

    private CatalogItem listedFrame() {
        CatalogItem saved = persistence.catalog().save(new CatalogItem(CatalogItem.UNSAVED_ID, DecorationKind.AVATAR_FRAME,
                "樱花", null, new DecorationLook.AvatarFrame("/api/v1/media/9001/content"),
                new WalletPrice(500L, null), 30, true, 0));
        itemIds.add(saved.id());
        return saved;
    }

    private static PurchaseCommand buy(CatalogItem item, String key) {
        return new PurchaseCommand(item.id(), WalletAsset.POINTS, new BigDecimal("500"), key);
    }
}
