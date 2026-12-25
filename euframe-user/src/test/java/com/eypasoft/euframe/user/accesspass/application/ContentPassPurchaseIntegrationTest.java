package com.eypasoft.euframe.user.accesspass.application;

import com.eypasoft.euframe.user.accesspass.application.port.out.PassPurchaseHistoryPort;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import com.eypasoft.euframe.user.accesspass.adapter.out.persistence.AccessPassPersistence;
import com.eypasoft.euframe.user.accesspass.application.ContentPassShopService.PurchaseCommand;
import com.eypasoft.euframe.user.accesspass.application.port.out.PassPurchasePersistencePort;
import com.eypasoft.euframe.user.accesspass.domain.PassPlan;
import com.eypasoft.euframe.user.accesspass.domain.PassPurchase;
import com.eypasoft.euframe.user.accesspass.domain.PassRating;
import com.eypasoft.euframe.user.ledger.application.RecordingWalletPayment;
import com.eypasoft.euframe.user.ledger.application.WalletCheckout;
import com.eypasoft.euframe.user.ledger.domain.WalletAsset;
import com.eypasoft.euframe.user.ledger.domain.WalletPrice;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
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
 * 同一个幂等键的并发重试只成交一次、只扣一次钱，不同键的两笔各自续上（锁让后到的看见先到的那一笔）。
 */
class ContentPassPurchaseIntegrationTest {

    private static final Instant NOW = Instant.parse("2026-10-05T08:00:00Z");
    private static final long BUYER = 9311L;

    private AccessPassPersistence persistence;
    private final RecordingWalletPayment wallet = new RecordingWalletPayment();
    private final List<Long> planIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        persistence = AccessPassPersistence.open(PostgresIntegrationDatabase.dataSource(), Clock.fixed(NOW, ZoneOffset.UTC));
        persistence.jdbc().update("DELETE FROM identity.content_access_pass_plan");
        persistence.createAccount(BUYER, null);
    }

    @AfterEach
    void tearDown() {
        persistence.drop(List.of(BUYER), planIds);
        persistence.close();
    }

    @Test
    void aFailureAfterTheDebitLeavesNoPassBehind() {
        PassPlan month = listedPlan();
        PassPurchasePersistencePort failingRecords = new PassPurchasePersistencePort() {
            @Override
            public Optional<PassPurchase> findByIdempotencyKey(long userId, String idempotencyKey) {
                return persistence.purchases().findByIdempotencyKey(userId, idempotencyKey);
            }

            @Override
            public PassPurchase save(PassPurchase purchase) {
                throw new IllegalStateException("记账失败");
            }
        };

        assertThatThrownBy(() -> shop(failingRecords).purchase(BUYER, buy(month, "key-1"))).hasMessage("记账失败");
        // 发放随事务回滚（真实钱包的扣款也在这个事务里，一起回滚）
        assertThat(persistence.passes().findCurrent(BUYER)).isEmpty();
    }

    @Test
    void concurrentRetriesWithTheSameKeyChargeOnceWhileDistinctPurchasesBothCount() throws Exception {
        PassPlan month = listedPlan();
        ContentPassShopService shop = shop(persistence.purchases());

        List<PassPurchaseReceipt> retries = runConcurrently(4, () -> shop.purchase(BUYER, buy(month, "double-click")));
        assertThat(retries).allSatisfy(receipt -> assertThat(receipt).isEqualTo(retries.getFirst()));
        assertThat(wallet.debits()).hasSize(1);

        runConcurrently(2, () -> shop.purchase(BUYER, buy(month, "tab-" + Thread.currentThread().getId())));
        assertThat(wallet.debits()).hasSize(3);
        // 三笔各 30 天，一笔不少地续上
        assertThat(persistence.passes().findCurrent(BUYER)).hasValueSatisfying(pass ->
                assertThat(pass.expiresAt()).isEqualTo(NOW.plus(Duration.ofDays(90))));
    }

    private List<PassPurchaseReceipt> runConcurrently(int attempts, java.util.concurrent.Callable<PassPurchaseReceipt> task)
            throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(attempts);
        try {
            List<Future<PassPurchaseReceipt>> futures = new ArrayList<>();
            for (int i = 0; i < attempts; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return task.call();
                }));
            }
            start.countDown();
            List<PassPurchaseReceipt> receipts = new ArrayList<>();
            for (Future<PassPurchaseReceipt> future : futures) receipts.add(future.get(30, TimeUnit.SECONDS));
            return receipts;
        } finally {
            pool.shutdownNow();
        }
    }

    private ContentPassShopService shop(PassPurchasePersistencePort purchases) {
        return persistence.transactional(new ContentPassShopService(persistence.plans(), persistence.passes(), purchases,
                persistence.birthdays(), new WalletCheckout(wallet), new FixedBusinessClock(NOW), org.mockito.Mockito.mock(PassPurchaseHistoryPort.class)));
    }

    private PassPlan listedPlan() {
        PassPlan saved = persistence.plans().save(new PassPlan(PassPlan.UNSAVED_ID, "青少年月卡", null, PassRating.ADULT, 30,
                new WalletPrice(500L, null), true, 0));
        planIds.add(saved.id());
        return saved;
    }

    private static PurchaseCommand buy(PassPlan plan, String key) {
        return new PurchaseCommand(plan.id(), WalletAsset.POINTS, new BigDecimal("500"), false, true, key);
    }
}
