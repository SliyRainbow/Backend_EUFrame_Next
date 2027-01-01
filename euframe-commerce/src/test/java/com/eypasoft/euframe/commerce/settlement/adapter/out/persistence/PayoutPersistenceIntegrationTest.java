package com.eypasoft.euframe.commerce.settlement.adapter.out.persistence;

import com.eypasoft.euframe.commerce.domain.PayoutMethod;
import com.eypasoft.euframe.commerce.domain.WithdrawalStatus;
import com.eypasoft.euframe.commerce.settlement.application.FakeSecretCipher;
import com.eypasoft.euframe.commerce.settlement.application.port.out.PayoutPersistencePort.WithdrawalTotals;
import com.eypasoft.euframe.commerce.settlement.application.port.out.PayoutPersistencePort;
import com.eypasoft.euframe.commerce.settlement.domain.MerchantWithdrawal;
import com.eypasoft.euframe.commerce.settlement.domain.SealedPayoutAccount;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import javax.sql.DataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 收款账户与提现在真实 PostgreSQL 上的持久化语义。
 *
 * <p>特意跑真库：「一家店同时至多一笔待处理」靠部分唯一索引，各状态该有、不该有哪些字段靠 CHECK，
 * 可提现余额的口径靠汇总查询，换主密钥要把每一行密文都重新加密。</p>
 */
class PayoutPersistenceIntegrationTest {

    private static final long OWNER_ID = 9971L;
    private static final long OTHER_OWNER_ID = 9972L;
    private static final long ADMIN = 1L;
    private static final Instant NOW = Instant.parse("2026-10-20T08:00:00Z");

    private EntityManagerFactory entityManagerFactory;
    private TransactionTemplate transaction;
    private MerchantPayoutAccountRepository accountRepository;
    private MerchantWithdrawalRepository withdrawalRepository;
    private PlatformTransactionManager transactions;
    private PayoutPersistencePort payouts;
    private final FakeSecretCipher cipher = new FakeSecretCipher();
    private long merchantId;
    private long otherMerchantId;
    private int withdrawalSequence;

    @BeforeEach
    void setUp() {
        DataSource source = PostgresIntegrationDatabase.dataSource();
        LocalContainerEntityManagerFactoryBean factory = new LocalContainerEntityManagerFactoryBean();
        factory.setDataSource(source);
        factory.setPackagesToScan(MerchantWithdrawalEntity.class.getPackageName());
        factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        factory.afterPropertiesSet();
        entityManagerFactory = factory.getObject();

        transactions = new JpaTransactionManager(entityManagerFactory);
        transaction = new TransactionTemplate(transactions);
        var sharedEm = SharedEntityManagerCreator.createSharedEntityManager(entityManagerFactory);
        JpaRepositoryFactory repositories = new JpaRepositoryFactory(sharedEm);
        accountRepository = transactional(repositories.getRepository(MerchantPayoutAccountRepository.class));
        withdrawalRepository = transactional(repositories.getRepository(MerchantWithdrawalRepository.class));
        payouts = new JpaPayoutStorageAdapter(accountRepository, withdrawalRepository, Clock.fixed(NOW, ZoneOffset.UTC));

        for (long id : new long[]{OWNER_ID, OTHER_OWNER_ID}) {
            executeSql("INSERT INTO identity.user_account (id, password, role, status, created_at,"
                    + " updated_at, username, version, token_version)"
                    + " VALUES (" + id + ", 'x', 'USER', 1, now(), now(), 'payout_probe_" + id + "', 0, 1)");
        }
        merchantId = queryLong("INSERT INTO commerce.merchant (owner_user_id, display_name)"
                + " VALUES (" + OWNER_ID + ", '提现测试商户') RETURNING id");
        otherMerchantId = queryLong("INSERT INTO commerce.merchant (owner_user_id, display_name)"
                + " VALUES (" + OTHER_OWNER_ID + ", '提现测试商户二') RETURNING id");
    }

    @AfterEach
    void tearDown() {
        String shops = merchantId + ", " + otherMerchantId;
        executeSql("DELETE FROM commerce.merchant_withdrawal WHERE merchant_id IN (" + shops + ")");
        executeSql("DELETE FROM commerce.merchant_payout_account WHERE merchant_id IN (" + shops + ")");
        executeSql("DELETE FROM commerce.merchant WHERE id IN (" + shops + ")");
        executeSql("DELETE FROM identity.user_account WHERE id IN (" + OWNER_ID + ", " + OTHER_OWNER_ID + ")");
        entityManagerFactory.close();
    }

    @Test
    void anAccountRoundTripsAndIsReplacedAsAWhole() {
        SealedPayoutAccount alipay = sealed(merchantId, PayoutMethod.ALIPAY, "13800006789", null);
        payouts.saveAccount(merchantId, alipay);
        assertThat(payouts.findAccount(merchantId)).contains(alipay);

        SealedPayoutAccount card = sealed(merchantId, PayoutMethod.BANK_CARD, "6222020200001234", "招商银行");
        payouts.saveAccount(merchantId, card);

        assertThat(payouts.findAccount(merchantId)).contains(card);
        assertThat(queryLong("SELECT count(*) FROM commerce.merchant_payout_account WHERE merchant_id = "
                + merchantId)).isEqualTo(1L);
        assertThat(payouts.findAccount(otherMerchantId)).isEmpty();
    }

    @Test
    void aWithdrawalRoundTripsThroughClaimAndPayment() {
        MerchantWithdrawal saved = payouts.save(request(merchantId, "200.00"));
        assertThat(saved.id()).isPositive();

        Optional<MerchantWithdrawal> locked = transaction.execute(status ->
                payouts.findWithdrawalForUpdate(saved.id()));
        MerchantWithdrawal claimed = locked.orElseThrow();
        claimed.startPayout(ADMIN, NOW.plusSeconds(60));
        payouts.save(claimed);
        MerchantWithdrawal paying = loadWithdrawal(saved.id());
        assertThat(paying.status()).isEqualTo(WithdrawalStatus.PROCESSING);
        assertThat(paying.handledBy()).isEqualTo(ADMIN);
        assertThat(paying.processingAt()).isEqualTo(NOW.plusSeconds(60));

        paying.markPaid(ADMIN, "2026102022001", NOW.plusSeconds(300));
        payouts.save(paying);

        MerchantWithdrawal paid = loadWithdrawal(saved.id());
        assertThat(paid.status()).isEqualTo(WithdrawalStatus.PAID);
        assertThat(paid.amount()).isEqualByComparingTo("200.00");
        assertThat(paid.paymentReference()).isEqualTo("2026102022001");
        assertThat(paid.closedAt()).isEqualTo(NOW.plusSeconds(300));
        assertThat(paid.payout()).isEqualTo(saved.payout());
        assertThat(payouts.findWithdrawalsByStatus(WithdrawalStatus.PAID, new PageWindow(0, 20)).content())
                .extracting(MerchantWithdrawal::id).contains(saved.id());

        // 办结的新的在前，排队的先到的在前
        MerchantWithdrawal second = payouts.save(request(merchantId, "50.00"));
        second.startPayout(ADMIN, NOW);
        second.markPaid(ADMIN, "2026102022002", NOW);
        payouts.save(second);
        assertThat(payouts.findWithdrawalsByStatus(WithdrawalStatus.PAID, new PageWindow(0, 20)).content())
                .extracting(MerchantWithdrawal::id).containsExactly(second.id(), saved.id());
    }

    @Test
    void aShopHasAtMostOnePendingWithdrawalWhetherQueuedOrBeingPaid() {
        MerchantWithdrawal first = payouts.save(request(merchantId, "100.00"));
        assertThatThrownBy(() -> payouts.save(request(merchantId, "50.00")))
                .hasMessageContaining("uk_merchant_withdrawal_pending");
        // 别家店不受影响
        payouts.save(request(otherMerchantId, "50.00"));

        first.startPayout(ADMIN, NOW);
        MerchantWithdrawal paying = payouts.save(first);
        assertThatThrownBy(() -> payouts.save(request(merchantId, "50.00")))
                .hasMessageContaining("uk_merchant_withdrawal_pending");

        paying.markPaid(ADMIN, "2026102022001", NOW);
        payouts.save(paying);
        MerchantWithdrawal next = payouts.save(request(merchantId, "50.00"));

        // 店铺自己的提现，新的在前
        assertThat(payouts.findWithdrawalsByMerchant(merchantId, new PageWindow(0, 20)).content())
                .extracting(MerchantWithdrawal::id).containsExactly(next.id(), first.id());
    }

    @Test
    void totalsCountWhatIsPendingAndPaidButNotWhatWasRejectedOrCancelled() {
        MerchantWithdrawal paid = payouts.save(request(merchantId, "100.00"));
        paid.startPayout(ADMIN, NOW);
        paid.markPaid(ADMIN, "2026102022001", NOW);
        payouts.save(paid);
        MerchantWithdrawal cancelled = payouts.save(request(merchantId, "50.00"));
        cancelled.cancel(NOW);
        payouts.save(cancelled);
        MerchantWithdrawal rejected = payouts.save(request(merchantId, "70.00"));
        rejected.reject(ADMIN, "户名与实名不符", NOW);
        payouts.save(rejected);
        MerchantWithdrawal paying = payouts.save(request(merchantId, "30.00"));
        paying.startPayout(ADMIN, NOW);
        payouts.save(paying);
        payouts.save(request(otherMerchantId, "999.00"));

        WithdrawalTotals totals = payouts.withdrawalTotalsOf(merchantId);

        assertThat(totals.withdrawing()).isEqualByComparingTo("30.00");
        assertThat(totals.paid()).isEqualByComparingTo("100.00");
        WithdrawalTotals none = payouts.withdrawalTotalsOf(queryLong("SELECT max(id) + 1 FROM commerce.merchant"));
        assertThat(none.withdrawing()).isEqualByComparingTo("0");
        assertThat(none.paid()).isEqualByComparingTo("0");
    }

    @Test
    void theDatabaseRefusesWithdrawalsWhoseFieldsDoNotFitTheirState() {
        String columns = "INSERT INTO commerce.merchant_withdrawal (withdrawal_no, merchant_id, amount, status,"
                + " payout_method, payout_account_cipher, payout_account_mask, requested_by, requested_at, handled_by,"
                + " processing_at, closed_at, payment_reference, reject_reason) VALUES ";
        String head = "'%s', " + merchantId + ", 100.00, '%s', 'ALIPAY', 'sealed', '**** 6789', " + OWNER_ID + ", now(), ";

        // 打款中必定认领过
        assertThatThrownBy(() -> executeSql(columns + "(" + head.formatted("WDX1", "PROCESSING")
                + ADMIN + ", NULL, NULL, NULL, NULL)")).hasMessageContaining("ck_merchant_withdrawal_processing");
        // 已打款必有流水号
        assertThatThrownBy(() -> executeSql(columns + "(" + head.formatted("WDX2", "PAID")
                + ADMIN + ", now(), now(), NULL, NULL)")).hasMessageContaining("ck_merchant_withdrawal_reference");
        // 驳回必有原因
        assertThatThrownBy(() -> executeSql(columns + "(" + head.formatted("WDX3", "REJECTED")
                + ADMIN + ", NULL, now(), NULL, '  ')")).hasMessageContaining("ck_merchant_withdrawal_reject_reason");
        // 撤回的没有经办人：撤回只能在认领之前
        assertThatThrownBy(() -> executeSql(columns + "(" + head.formatted("WDX4", "CANCELLED")
                + ADMIN + ", NULL, now(), NULL, NULL)")).hasMessageContaining("ck_merchant_withdrawal_handler");
        // 还在排队的没有办结时间
        assertThatThrownBy(() -> executeSql(columns + "(" + head.formatted("WDX5", "REQUESTED")
                + "NULL, NULL, now(), NULL, NULL)")).hasMessageContaining("ck_merchant_withdrawal_closed");
        // 银行卡收款账户必有开户行
        assertThatThrownBy(() -> executeSql("INSERT INTO commerce.merchant_payout_account (merchant_id, method,"
                + " account_cipher, account_mask) VALUES (" + merchantId + ", 'BANK_CARD', 'sealed', '**** 1234')"))
                .hasMessageContaining("ck_merchant_payout_account_bank");
    }

    @Test
    void rotatingTheMasterKeyResealsEveryAccountAndWithdrawalSnapshot() {
        payouts.saveAccount(merchantId, sealed(merchantId, PayoutMethod.ALIPAY, "13800006789", null));
        MerchantWithdrawal withdrawal = payouts.save(request(merchantId, "100.00"));
        String before = payouts.findAccount(merchantId).orElseThrow().accountCipher();
        var jdbc = new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(PostgresIntegrationDatabase.dataSource());

        // 没在轮换：什么都不动
        new PayoutCipherRotation(jdbc, cipher, transactions).afterPropertiesSet();
        assertThat(payouts.findAccount(merchantId).orElseThrow().accountCipher()).isEqualTo(before);

        new PayoutCipherRotation(jdbc, cipher.rotateTo("k2"), transactions)
                .afterPropertiesSet();

        SealedPayoutAccount account = payouts.findAccount(merchantId).orElseThrow();
        SealedPayoutAccount snapshot = loadWithdrawal(withdrawal.id()).payout();
        assertThat(FakeSecretCipher.keyIdOf(account.accountCipher())).isEqualTo("k2");
        assertThat(FakeSecretCipher.keyIdOf(snapshot.accountCipher())).isEqualTo("k2");
        String purpose = SealedPayoutAccount.cipherPurpose(merchantId);
        assertThat(cipher.decrypt(purpose, account.accountCipher())).containsEntry("accountNo", "13800006789");
        assertThat(cipher.decrypt(purpose, snapshot.accountCipher())).containsEntry("accountNo", "13800006789");
    }

    private SealedPayoutAccount sealed(long shop, PayoutMethod method, String accountNo, String bankName) {
        String cipherText = cipher.encrypt(SealedPayoutAccount.cipherPurpose(shop),
                Map.of("holderName", "张三丰", "accountNo", accountNo));
        return new SealedPayoutAccount(method, cipherText, "**** " + accountNo.substring(accountNo.length() - 4),
                bankName);
    }

    @Test
    void rotatesLargeHistoryWithoutRewritingCurrentRowsOnRestart() {
        seedRotationHistory(10_000);
        var jdbc = new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(PostgresIntegrationDatabase.dataSource());
        var rotation = new PayoutCipherRotation(jdbc, cipher.rotateTo("k2"), transactions);
        rotation.afterPropertiesSet();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM commerce.merchant_withdrawal WHERE merchant_id = :id AND payout_account_cipher LIKE 'k2:%'",
                Map.of("id", merchantId), Long.class)).isEqualTo(10_000);
        long versions = queryLong("SELECT sum(version) FROM commerce.merchant_withdrawal WHERE merchant_id = " + merchantId);
        rotation.afterPropertiesSet();
        assertThat(queryLong("SELECT sum(version) FROM commerce.merchant_withdrawal WHERE merchant_id = " + merchantId)).isEqualTo(versions);
    }

    @Test
    void failureInALaterBatchRollsBackAccountsAndEveryEarlierWithdrawalBatch() {
        seedRotationHistory(800);
        payouts.saveAccount(merchantId, sealed(merchantId, PayoutMethod.ALIPAY, "13800006789", null));
        String before = payouts.findAccount(merchantId).orElseThrow().accountCipher();
        var rotating = org.mockito.Mockito.spy(cipher.rotateTo("k2"));
        var seen = new java.util.concurrent.atomic.AtomicInteger();
        org.mockito.Mockito.doAnswer(call -> {
            if (seen.incrementAndGet() == 600) throw new IllegalStateException("corrupt rotation fixture");
            return call.callRealMethod();
        }).when(rotating).reencryptIfRequired(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString());
        var jdbc = new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(PostgresIntegrationDatabase.dataSource());
        assertThatThrownBy(() -> new PayoutCipherRotation(jdbc, rotating, transactions).afterPropertiesSet())
                .hasMessage("corrupt rotation fixture");
        assertThat(payouts.findAccount(merchantId).orElseThrow().accountCipher()).isEqualTo(before);
        assertThat(queryLong("SELECT sum(version) FROM commerce.merchant_withdrawal WHERE merchant_id = " + merchantId)).isZero();
        new PayoutCipherRotation(jdbc, cipher, transactions).afterPropertiesSet();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM commerce.merchant_withdrawal WHERE merchant_id = :id AND payout_account_cipher LIKE 'k2:%'",
                Map.of("id", merchantId), Long.class)).isEqualTo(800);
    }

    private void seedRotationHistory(int count) {
        var jdbc = new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(PostgresIntegrationDatabase.dataSource());
        jdbc.update("""
                INSERT INTO commerce.merchant_withdrawal
                    (withdrawal_no, merchant_id, amount, status, payout_method, payout_account_cipher,
                     payout_account_mask, requested_by, requested_at, closed_at)
                SELECT 'ROT_' || :merchant || '_' || n, :merchant, 100, 'CANCELLED', 'ALIPAY', :sealed,
                       '**** 6789', :owner, now(), now()
                FROM generate_series(1, :count) n
                """, Map.of("merchant", merchantId, "owner", OWNER_ID, "count", count,
                "sealed", sealed(merchantId, PayoutMethod.ALIPAY, "13800006789", null).accountCipher()));
    }

    private MerchantWithdrawal loadWithdrawal(long withdrawalId) {
        return transaction.execute(status -> payouts.findWithdrawalForUpdate(withdrawalId)).orElseThrow();
    }

    private MerchantWithdrawal request(long shop, String amount) {
        return MerchantWithdrawal.request("WDIT" + NOW.getEpochSecond() + (++withdrawalSequence), shop,
                new BigDecimal(amount), sealed(shop, PayoutMethod.ALIPAY, "13800006789", null),
                shop == merchantId ? OWNER_ID : OTHER_OWNER_ID, NOW);
    }

    @SuppressWarnings("unchecked")
    private <T> T transactional(T repository) {
        ProxyFactory proxy = new ProxyFactory(repository);
        proxy.addAdvice(new TransactionInterceptor(transactions, new AnnotationTransactionAttributeSource()));
        return (T) proxy.getProxy();
    }

    private static long queryLong(String sql) {
        try (Connection connection = PostgresIntegrationDatabase.dataSource().getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute(sql);
            try (ResultSet rs = statement.getResultSet()) {
                rs.next();
                return rs.getLong(1);
            }
        } catch (SQLException exception) {
            throw new IllegalStateException(exception.getMessage(), exception);
        }
    }

    private static void executeSql(String sql) {
        try (Connection connection = PostgresIntegrationDatabase.dataSource().getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute(sql);
        } catch (SQLException exception) {
            throw new IllegalStateException(exception.getMessage(), exception);
        }
    }
}
