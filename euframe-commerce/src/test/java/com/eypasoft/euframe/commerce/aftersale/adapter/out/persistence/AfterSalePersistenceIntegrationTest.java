package com.eypasoft.euframe.commerce.aftersale.adapter.out.persistence;

import com.eypasoft.euframe.commerce.aftersale.application.port.out.AfterSalePersistencePort.AfterSaleEventRecord;
import com.eypasoft.euframe.commerce.aftersale.application.port.out.AfterSalePersistencePort;
import com.eypasoft.euframe.commerce.aftersale.application.port.out.RefundPersistencePort;
import com.eypasoft.euframe.commerce.aftersale.application.port.out.ReturnAddressPersistencePort;
import com.eypasoft.euframe.commerce.aftersale.domain.AfterSale;
import com.eypasoft.euframe.commerce.aftersale.domain.Refund;
import com.eypasoft.euframe.commerce.aftersale.domain.ReturnDestination;
import com.eypasoft.euframe.commerce.domain.AfterSaleStatus;
import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.commerce.domain.RefundProgress;
import com.eypasoft.euframe.commerce.domain.RefundStatus;
import com.eypasoft.euframe.commerce.order.adapter.out.persistence.ShopOrderEntity;
import com.eypasoft.euframe.commerce.order.domain.Consignee;
import com.eypasoft.euframe.commerce.order.domain.OrderActor;
import com.eypasoft.euframe.commerce.payment.adapter.out.persistence.PaymentAttemptEntity;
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
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import javax.sql.DataSource;

import static com.eypasoft.euframe.commerce.domain.AfterSaleType.REFUND_ONLY;
import static com.eypasoft.euframe.commerce.domain.AfterSaleType.RETURN_AND_REFUND;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 售后单与退款记录在真实 PostgreSQL 上的持久化语义。
 *
 * <p>特意跑真库：「一张单同时至多一个进行中的售后」「同一笔钱至多一笔没失败的退款」靠的是部分唯一索引，
 * 各种「同生共死」靠的是 CHECK 约束（还要防 NULL 让 CHECK 放行），买家与店铺的售后列表要连订单表查——
 * 这些在替身上都证不了。</p>
 */
class AfterSalePersistenceIntegrationTest {

    private static final long BUYER_ID = 9971L;
    private static final long OTHER_BUYER_ID = 9972L;
    private static final long OWNER_ID = 9973L;
    private static final Instant NOW = Instant.parse("2026-10-01T08:00:00Z");
    private static final ReturnDestination RETURN_TO =
            new ReturnDestination("售后部", "0571-88880000", "浙江省杭州市余杭区文一西路 1 号 3 号仓");

    private EntityManagerFactory entityManagerFactory;
    private TransactionTemplate transaction;
    private AfterSalePersistencePort afterSales;
    private RefundPersistencePort refunds;
    private ReturnAddressPersistencePort returnAddresses;
    private long merchantId;
    private long orderId;
    private long otherOrderId;

    @BeforeEach
    void setUp() {
        DataSource source = PostgresIntegrationDatabase.dataSource();
        LocalContainerEntityManagerFactoryBean factory = new LocalContainerEntityManagerFactoryBean();
        factory.setDataSource(source);
        // 售后列表按实体名连订单表，自动退款按实体名查支付尝试：两边的实体都要扫进来
        factory.setPackagesToScan(AfterSaleEntity.class.getPackageName(), ShopOrderEntity.class.getPackageName(),
                PaymentAttemptEntity.class.getPackageName());
        factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        factory.afterPropertiesSet();
        entityManagerFactory = factory.getObject();

        PlatformTransactionManager transactions = new JpaTransactionManager(entityManagerFactory);
        transaction = new TransactionTemplate(transactions);
        var sharedEm = SharedEntityManagerCreator.createSharedEntityManager(entityManagerFactory);
        JpaRepositoryFactory repositories = new JpaRepositoryFactory(sharedEm);
        afterSales = new JpaAfterSaleStorageAdapter(
                transactional(repositories.getRepository(AfterSaleRepository.class), transactions),
                transactional(repositories.getRepository(AfterSaleEventRepository.class), transactions),
                transactional(repositories.getRepository(AfterSaleEventEvidenceRepository.class), transactions),
                Clock.fixed(NOW, ZoneOffset.UTC));
        refunds = new JpaRefundStorageAdapter(
                transactional(repositories.getRepository(RefundRepository.class), transactions));
        returnAddresses = new JpaReturnAddressStorageAdapter(
                transactional(repositories.getRepository(MerchantReturnAddressRepository.class), transactions),
                Clock.fixed(NOW, ZoneOffset.UTC));

        for (long id : new long[]{BUYER_ID, OTHER_BUYER_ID, OWNER_ID}) {
            executeSql("INSERT INTO identity.user_account (id, password, role, status, created_at,"
                    + " updated_at, username, version, token_version)"
                    + " VALUES (" + id + ", 'x', 'USER', 1, now(), now(), 'after_sale_probe_" + id + "', 0, 1)");
        }
        merchantId = queryLong("INSERT INTO commerce.merchant (owner_user_id, display_name)"
                + " VALUES (" + OWNER_ID + ", '售后测试商户') RETURNING id");
        orderId = insertPaidOrder("202610010001", BUYER_ID);
        otherOrderId = insertPaidOrder("202610010002", OTHER_BUYER_ID);
    }

    @AfterEach
    void tearDown() {
        // 顺序即依赖方向：退款引用售后与收款，售后引用订单，收款引用订单，订单引用买家与商户。
        String orders = "SELECT id FROM commerce.shop_order WHERE merchant_id = " + merchantId;
        executeSql("DELETE FROM commerce.refund WHERE order_id IN (" + orders + ")");
        executeSql("DELETE FROM commerce.after_sale WHERE order_id IN (" + orders + ")");
        executeSql("DELETE FROM commerce.payment_attempt WHERE order_id IN (" + orders + ")");
        executeSql("DELETE FROM commerce.shop_order WHERE merchant_id = " + merchantId);
        executeSql("DELETE FROM commerce.merchant_return_address WHERE merchant_id = " + merchantId);
        executeSql("DELETE FROM commerce.merchant WHERE id = " + merchantId);
        executeSql("DELETE FROM identity.user_account WHERE id IN (" + BUYER_ID + ", " + OTHER_BUYER_ID + ", "
                + OWNER_ID + ")");
        entityManagerFactory.close();
    }

    // ------------------------------------------------------------------
    // 售后单
    // ------------------------------------------------------------------

    @Test
    void anAfterSaleRoundTripsWithItsDeadline() {
        AfterSale saved = afterSales.save(AfterSale.request(orderId, OrderStatus.SHIPPED, null, RETURN_AND_REFUND,
                "尺寸不合适", NOW));
        saved.approve(NOW, RETURN_TO);
        saved.shipReturn("中通快递", "ZT3003", NOW);
        afterSales.save(saved);

        AfterSale reloaded = afterSales.findById(saved.id()).orElseThrow();
        assertThat(reloaded.status()).isEqualTo(AfterSaleStatus.RETURN_SHIPPED);
        assertThat(reloaded.returnDestination()).isEqualTo(RETURN_TO);
        assertThat(reloaded.reason()).isEqualTo("尺寸不合适");
        assertThat(reloaded.returnCarrier()).isEqualTo("中通快递");
        assertThat(reloaded.returnShippedAt()).isEqualTo(NOW);
        assertThat(reloaded.dueAt()).isEqualTo(NOW.plus(AfterSale.RETURN_RECEIPT_WINDOW));
        // 各步期限都从申请的时刻算起：它由领域写下，不用数据库的默认值
        assertThat(reloaded.createdAt()).isEqualTo(NOW);
        // 加锁读只在事务里成立（改售后单的事务先锁订单、再锁它）
        Optional<AfterSale> locked = transaction.execute(status -> afterSales.findByIdForUpdate(saved.id()));
        assertThat(locked).isPresent();
    }

    @Test
    void anOrderHasAtMostOneOpenAfterSale() {
        AfterSale first = afterSales.save(AfterSale.request(orderId, OrderStatus.PAID, null, REFUND_ONLY, "拍错了", NOW));
        assertThat(afterSales.findOpenByOrder(orderId)).map(AfterSale::id).contains(first.id());

        // 并发的两次申请撞在部分唯一索引上
        assertThatThrownBy(() -> afterSales.save(
                AfterSale.request(orderId, OrderStatus.PAID, null, REFUND_ONLY, "再来一次", NOW)))
                .hasMessageContaining("uk_after_sale_order_open");

        first.withdraw(NOW);
        afterSales.save(first);
        assertThat(afterSales.findOpenByOrder(orderId)).isEmpty();
        AfterSale second = afterSales.save(
                AfterSale.request(orderId, OrderStatus.PAID, null, REFUND_ONLY, "想清楚了还是要退", NOW));
        assertThat(afterSales.findByOrder(orderId)).extracting(AfterSale::id).containsExactly(second.id(), first.id());
    }

    @Test
    void buyerShopAndPlatformListsFollowTheOrder() {
        AfterSale mine = afterSales.save(AfterSale.request(orderId, OrderStatus.PAID, null, REFUND_ONLY, "拍错了", NOW));
        AfterSale theirs = afterSales.save(
                AfterSale.request(otherOrderId, OrderStatus.PAID, null, REFUND_ONLY, "不要了", NOW));
        theirs.reject("已经打包", NOW);
        theirs.escalate(NOW);
        afterSales.save(theirs);
        PageWindow window = new PageWindow(0, 20);

        assertThat(afterSales.findByBuyer(BUYER_ID, window).content()).extracting(AfterSale::id)
                .containsExactly(mine.id());
        assertThat(afterSales.findByMerchant(merchantId, null, window).content()).extracting(AfterSale::id)
                .containsExactly(theirs.id(), mine.id());
        assertThat(afterSales.findByMerchant(merchantId, AfterSaleStatus.REQUESTED, window).content())
                .extracting(AfterSale::id).containsExactly(mine.id());
        assertThat(afterSales.findByStatus(AfterSaleStatus.ESCALATED, window).content()).extracting(AfterSale::id)
                .contains(theirs.id()).doesNotContain(mine.id());
        assertThat(afterSales.findByMerchant(merchantId + 1_000_000, null, window).content()).isEmpty();
    }

    @Test
    void overdueStepsComeEarliestDeadlineFirst() {
        Instant past = NOW.minus(Duration.ofDays(30));
        AfterSale waitingLong = afterSales.save(
                AfterSale.request(orderId, OrderStatus.PAID, null, REFUND_ONLY, "早就申请了", past));
        AfterSale waitingLess = afterSales.save(AfterSale.request(otherOrderId, OrderStatus.PAID, null, REFUND_ONLY,
                "也申请了", past.plus(Duration.ofDays(1))));
        // 平台介入中的没有期限，不会被推进
        waitingLess.reject("不退", past.plus(Duration.ofDays(1)));
        waitingLess.escalate(past.plus(Duration.ofDays(1)));
        afterSales.save(waitingLess);

        assertThat(afterSales.findOverdue(NOW, 10)).extracting(AfterSale::id).containsExactly(waitingLong.id());
        assertThat(afterSales.findOverdue(past, 10)).isEmpty();
    }

    @Test
    void eventsKeepTheStoryInOrder() {
        AfterSale sale = afterSales.save(AfterSale.request(orderId, OrderStatus.PAID, null, REFUND_ONLY, "拍错了", NOW));
        afterSales.appendEvent(sale.id(), null, AfterSaleStatus.REQUESTED, OrderActor.BUYER, BUYER_ID, null);
        afterSales.appendEvent(sale.id(), AfterSaleStatus.REQUESTED, AfterSaleStatus.REJECTED, OrderActor.MERCHANT,
                OWNER_ID, "已经打包");

        assertThat(afterSales.findEvents(sale.id())).extracting(AfterSaleEventRecord::to)
                .containsExactly(AfterSaleStatus.REQUESTED, AfterSaleStatus.REJECTED);
        assertThat(afterSales.findEvents(sale.id()).getFirst().from()).isNull();
        assertThat(afterSales.findEvents(sale.id()).getLast().note()).isEqualTo("已经打包");
        assertThat(afterSales.findEvents(sale.id())).extracting(AfterSaleEventRecord::refundProgress)
                .containsOnlyNulls();
    }

    @Test
    void aRefundSetbackSaysWhatHappenedWithoutChangingTheState() {
        AfterSale sale = afterSales.save(AfterSale.request(orderId, OrderStatus.PAID, null, REFUND_ONLY, "拍错了", NOW));
        afterSales.appendRefundProgress(sale.id(), RefundProgress.FAILED, OrderActor.SYSTEM, null, "通道拒绝");

        AfterSaleEventRecord setback = afterSales.findEvents(sale.id()).getFirst();
        assertThat(setback.from()).isEqualTo(AfterSaleStatus.REFUNDING);
        assertThat(setback.to()).isEqualTo(AfterSaleStatus.REFUNDING);
        assertThat(setback.refundProgress()).isEqualTo(RefundProgress.FAILED);

        String columns = "INSERT INTO commerce.after_sale_event (after_sale_id, from_status, to_status, actor_type,"
                + " refund_progress) VALUES (" + sale.id() + ", ";
        // 「退款中 → 退款中」必须说明是哪种进展；换了状态的记录、申请本身都不带
        assertThatThrownBy(() -> executeSql(columns + "'REFUNDING', 'REFUNDING', 'SYSTEM', NULL)"))
                .hasMessageContaining("ck_after_sale_event_refund_progress");
        assertThatThrownBy(() -> executeSql(columns + "'REQUESTED', 'REFUNDING', 'MERCHANT', 'RETRIED')"))
                .hasMessageContaining("ck_after_sale_event_refund_progress");
        assertThatThrownBy(() -> executeSql(columns + "NULL, 'REFUNDING', 'BUYER', 'FAILED')"))
                .hasMessageContaining("ck_after_sale_event_refund_progress");
        assertThatThrownBy(() -> executeSql(columns + "'REFUNDING', 'REFUNDING', 'ADMIN', 'DONE')"))
                .hasMessageContaining("ck_after_sale_event_refund_progress");
    }

    @Test
    void theDatabaseRefusesAfterSalesThatDoNotAddUp() {
        String columns = "INSERT INTO commerce.after_sale (order_id, type, status, reason, resolution_note, due_at,"
                + " return_carrier, return_tracking_no, return_shipped_at, closed_at) VALUES (" + orderId + ", ";
        // 拒绝必须说明原因：NULL 也不能让 CHECK 放行
        assertThatThrownBy(() -> executeSql(columns
                + "'REFUND_ONLY', 'REJECTED', '退款', NULL, now(), NULL, NULL, NULL, NULL)"))
                .hasMessageContaining("ck_after_sale_rejected");
        // 仅退款没有寄回这一步：等寄回就得有退货地址，而退货地址只有退货退款才有
        assertThatThrownBy(() -> executeSql(columns
                + "'REFUND_ONLY', 'AWAITING_RETURN', '退款', NULL, now(), NULL, NULL, NULL, NULL)"))
                .hasMessageContaining("ck_after_sale_awaiting_receiver");
        // 没有承运商、却有运单号与寄出时间
        assertThatThrownBy(() -> executeSql("INSERT INTO commerce.after_sale (order_id, type, status, reason, due_at,"
                + " return_receiver_name, return_receiver_phone, return_receiver_address, return_carrier,"
                + " return_tracking_no, return_shipped_at) VALUES (" + orderId + ", 'RETURN_AND_REFUND',"
                + " 'RETURN_SHIPPED', '退货', now(), '售后部', '0571', '杭州', NULL, 'ZT1', now())"))
                .hasMessageContaining("ck_after_sale_return_shipped");
        // 办结与办结时间同生共死
        assertThatThrownBy(() -> executeSql(columns
                + "'REFUND_ONLY', 'CLOSED', '退款', NULL, NULL, NULL, NULL, NULL, NULL)"))
                .hasMessageContaining("ck_after_sale_closed");
        // 等人处理的那几步必有期限
        assertThatThrownBy(() -> executeSql(columns
                + "'REFUND_ONLY', 'REQUESTED', '退款', NULL, NULL, NULL, NULL, NULL, NULL)"))
                .hasMessageContaining("ck_after_sale_due");
        // 等买家寄回却没告诉他寄到哪
        assertThatThrownBy(() -> executeSql(columns
                + "'RETURN_AND_REFUND', 'AWAITING_RETURN', '退货', NULL, now(), NULL, NULL, NULL, NULL)"))
                .hasMessageContaining("ck_after_sale_awaiting_receiver");
        // 退货地址三项缺一不可，且仅退款没有退货地址
        assertThatThrownBy(() -> executeSql("INSERT INTO commerce.after_sale (order_id, type, status, reason, due_at,"
                + " return_receiver_name, return_receiver_phone, return_receiver_address) VALUES (" + orderId
                + ", 'RETURN_AND_REFUND', 'AWAITING_RETURN', '退货', now(), '售后部', NULL, '杭州')"))
                .hasMessageContaining("ck_after_sale_return_receiver");
        assertThatThrownBy(() -> executeSql("INSERT INTO commerce.after_sale (order_id, type, status, reason, due_at,"
                + " return_receiver_name, return_receiver_phone, return_receiver_address) VALUES (" + orderId
                + ", 'REFUND_ONLY', 'REQUESTED', '退款', now(), '售后部', '0571', '杭州')"))
                .hasMessageContaining("ck_after_sale_return_receiver");
    }

    @Test
    void aShopKeepsOneReturnAddress() {
        assertThat(returnAddresses.findByMerchant(merchantId)).isEmpty();
        Consignee first = new Consignee("售后部", "0571-88880000", "浙江省", "杭州市", "余杭区", "文一西路 1 号", null);
        Consignee moved = new Consignee("新仓", "13900000000", "江苏省", "苏州市", null, "工业园区 2 号", "215000");

        returnAddresses.save(merchantId, first);
        returnAddresses.save(merchantId, moved);

        assertThat(returnAddresses.findByMerchant(merchantId)).contains(moved);
        assertThat(queryLong("SELECT count(*) FROM commerce.merchant_return_address WHERE merchant_id = "
                + merchantId)).isEqualTo(1L);
    }

    // ------------------------------------------------------------------
    // 退款
    // ------------------------------------------------------------------

    @Test
    void aRefundRoundTripsWithTheChannelAnswer() {
        long receipt = insertAttempt(orderId, "PAID", "T-1");
        AfterSale sale = afterSales.save(AfterSale.request(orderId, OrderStatus.PAID, null, REFUND_ONLY, "拍错了", NOW));
        Refund refund = refunds.save(Refund.ofCash("RF-IT-1", orderId, sale.id(), receipt, new BigDecimal("79.80"), NOW));

        refund.succeed(Map.of("code", 0, "msg", "退款成功"), NOW.plusSeconds(3));
        refunds.save(refund);

        Refund reloaded = refunds.findById(refund.id()).orElseThrow();
        assertThat(reloaded.status()).isEqualTo(RefundStatus.SUCCEEDED);
        assertThat(reloaded.channelResponse()).containsEntry("msg", "退款成功");
        assertThat(reloaded.createdAt()).isEqualTo(NOW);
        assertThat(reloaded.finishedAt()).isEqualTo(NOW.plusSeconds(3));
        assertThat(reloaded.amount()).isEqualByComparingTo("79.80");
        assertThat(refunds.findByAfterSale(sale.id())).extracting(Refund::id).containsExactly(refund.id());
        assertThat(refunds.findByOrder(orderId)).extracting(Refund::id).containsExactly(refund.id());
    }

    @Test
    void oneSumOfMoneyHasAtMostOneRefundThatHasNotFailed() {
        long receipt = insertAttempt(orderId, "PAID", "T-1");
        Refund first = refunds.save(Refund.ofCash("RF-IT-2", orderId, null, receipt, new BigDecimal("79.80"), NOW));

        // 并发的第二次退款撞在这里，而不是把钱退两遍
        assertThatThrownBy(() -> refunds.save(
                Refund.ofCash("RF-IT-3", orderId, null, receipt, new BigDecimal("79.80"), NOW)))
                .hasMessageContaining("uk_refund_attempt_live");
        assertThat(refunds.findLiveByPaymentAttempt(receipt)).map(Refund::id).contains(first.id());

        first.fail("商户余额不足", null, NOW);
        refunds.save(first);
        assertThat(refunds.findLiveByPaymentAttempt(receipt)).isEmpty();
        refunds.save(Refund.ofCash("RF-IT-4", orderId, null, receipt, new BigDecimal("79.80"), NOW));
    }

    @Test
    void aWalletPaidOrderHasAtMostOneRefundThatHasNotFailed() {
        AfterSale sale = afterSales.save(AfterSale.request(orderId, OrderStatus.PAID, null, REFUND_ONLY, "拍错了", NOW));
        refunds.save(Refund.ofPoints("RF-IT-5", orderId, sale.id(), 800L, NOW));

        assertThatThrownBy(() -> refunds.save(Refund.ofBalance("RF-IT-6", orderId, sale.id(),
                new BigDecimal("79.80"), NOW)))
                .hasMessageContaining("uk_refund_order_wallet_live");
    }

    @Test
    void onlyUnappliedMoneyThatWasNeverRefundedIsReturnedAutomatically() {
        long untouched = insertAttempt(orderId, "UNAPPLIED", "T-A");
        long triedOnce = insertAttempt(orderId, "UNAPPLIED", "T-B");
        insertAttempt(otherOrderId, "PAID", "T-C");
        long returned = insertAttempt(otherOrderId, "RETURNED", "T-D");
        Refund failed = refunds.save(Refund.ofCash("RF-IT-7", orderId, null, triedOnce, new BigDecimal("79.80"), NOW));
        failed.fail("商户未开启退款API", null, NOW);
        refunds.save(failed);

        assertThat(refunds.findUnappliedPaymentsNeverRefunded(10)).contains(untouched)
                .doesNotContain(triedOnce, returned);
    }

    @Test
    void refundsStuckInProcessingAreFound() {
        long receipt = insertAttempt(orderId, "UNAPPLIED", "T-1");
        Refund stuck = refunds.save(Refund.ofCash("RF-IT-8", orderId, null, receipt, new BigDecimal("79.80"),
                NOW.minus(Duration.ofHours(1))));

        assertThat(refunds.findProcessingBefore(NOW.minus(Duration.ofMinutes(10)), 10)).extracting(Refund::id)
                .contains(stuck.id());
        assertThat(refunds.findProcessingBefore(NOW.minus(Duration.ofHours(2)), 10)).extracting(Refund::id)
                .doesNotContain(stuck.id());
        stuck.markUnknown("通道超时", null);
        refunds.save(stuck);
        assertThat(refunds.findByStatus(RefundStatus.UNKNOWN, new PageWindow(0, 20)).content())
                .extracting(Refund::id).contains(stuck.id());
    }

    @Test
    void theDatabaseRefusesRefundsThatDoNotAddUp() {
        long receipt = insertAttempt(orderId, "PAID", "T-1");
        long sale = afterSales.save(
                AfterSale.request(orderId, OrderStatus.PAID, null, REFUND_ONLY, "拍错了", NOW)).id();
        String columns = "INSERT INTO commerce.refund (refund_no, order_id, after_sale_id, payment_attempt_id, method,"
                + " amount, points, status, failure_reason, finished_at) VALUES ";
        // 积分退积分：不能同时带钱
        assertThatThrownBy(() -> executeSql(columns + "('RF-X1', " + orderId + ", " + sale
                + ", NULL, 'POINTS', 1.00, 800, 'PROCESSING', NULL, NULL)"))
                .hasMessageContaining("ck_refund_value");
        // 现金退款必须指明退的是哪一笔收款
        assertThatThrownBy(() -> executeSql(columns + "('RF-X2', " + orderId + ", " + sale
                + ", NULL, 'CASH', 79.80, NULL, 'PROCESSING', NULL, NULL)"))
                .hasMessageContaining("ck_refund_cash_attempt");
        // 不是售后的退款只有一种：退回没能入账的现金
        assertThatThrownBy(() -> executeSql(columns + "('RF-X3', " + orderId
                + ", NULL, NULL, 'BALANCE', 79.80, NULL, 'PROCESSING', NULL, NULL)"))
                .hasMessageContaining("ck_refund_source");
        // 失败必须说明原因
        assertThatThrownBy(() -> executeSql(columns + "('RF-X4', " + orderId + ", " + sale + ", " + receipt
                + ", 'CASH', 79.80, NULL, 'FAILED', NULL, now())"))
                .hasMessageContaining("ck_refund_failure");
        // 有结论（成功、失败）与结论时间同生共死
        assertThatThrownBy(() -> executeSql(columns + "('RF-X5', " + orderId + ", " + sale + ", " + receipt
                + ", 'CASH', 79.80, NULL, 'SUCCEEDED', NULL, NULL)"))
                .hasMessageContaining("ck_refund_finished");
    }

    @Test
    void aRefundedOrderStillCountsAsPaidOnce() {
        executeSql("UPDATE commerce.shop_order SET status = 'REFUNDED' WHERE id = " + orderId);

        // 退了款的单仍是付过款的单：付款时间与方式都留着
        assertThatThrownBy(() -> executeSql(
                "UPDATE commerce.shop_order SET paid_at = NULL, payment_method = NULL WHERE id = " + orderId))
                .hasMessageContaining("ck_shop_order_paid");
    }

    @Test
    void persistsOrderedEventEvidencesAndBlocksDeletionOfReferencedMediaAssets() {
        long assetA = insertPrivateImageAsset(BUYER_ID, "a.jpg");
        long assetB = insertPrivateImageAsset(BUYER_ID, "b.png");
        long assetC = insertPrivateImageAsset(OWNER_ID, "c.webp");
        try {
            AfterSale sale = afterSales.save(AfterSale.request(orderId, OrderStatus.SHIPPED, null,
                    RETURN_AND_REFUND, "外盒破损", NOW));
            afterSales.appendEvent(sale.id(), null, AfterSaleStatus.REQUESTED, OrderActor.BUYER, BUYER_ID, null,
                    java.util.List.of(assetB, assetA));
            afterSales.appendEvent(sale.id(), AfterSaleStatus.REQUESTED, AfterSaleStatus.REJECTED,
                    OrderActor.MERCHANT, OWNER_ID, "发货完好", java.util.List.of(assetC));

            var events = afterSales.findEvents(sale.id());
            assertThat(events).hasSize(2);
            assertThat(events.get(0).evidenceAssetIds()).containsExactly(assetB, assetA);
            assertThat(events.get(1).evidenceAssetIds()).containsExactly(assetC);

            // sort_order >= 6 触发数据库 CHECK 约束
            long firstEventId = queryLong("SELECT id FROM commerce.after_sale_event WHERE after_sale_id = "
                    + sale.id() + " ORDER BY id ASC LIMIT 1");
            assertThatThrownBy(() -> executeSql(
                    "INSERT INTO commerce.after_sale_event_evidence (event_id, media_asset_id, sort_order)"
                            + " VALUES (" + firstEventId + ", " + assetC + ", 6)"))
                    .hasMessageContaining("ck_after_sale_event_evidence_sort_order");

            // 已被售后凭证引用的媒体资产不允许软删除
            assertThatThrownBy(() -> executeSql(
                    "UPDATE content.media_asset SET status = 'DELETED' WHERE id = " + assetA))
                    .hasMessageContaining("Referenced files cannot be deleted");
        } finally {
            executeSql("DELETE FROM commerce.after_sale WHERE order_id = " + orderId);
            executeSql("DELETE FROM content.media_asset WHERE id IN (" + assetA + ", " + assetB + ", " + assetC + ")");
        }
    }

    // ------------------------------------------------------------------

    private long insertPrivateImageAsset(long ownerId, String filename) {
        return queryLong("INSERT INTO content.media_asset (owner_id, storage_location_code, bucket_name, storage_key,"
                + " original_filename, media_kind, mime_type, byte_size, sha256, status, metadata, publicly_readable)"
                + " VALUES (" + ownerId + ", 'local-default', '', 'test/after-sale/" + ownerId + "/" + filename + "',"
                + " '" + filename + "', 'IMAGE', 'image/jpeg', 12345, repeat('a', 64), 'READY', '{}'::jsonb, false)"
                + " RETURNING id");
    }

    private long insertPaidOrder(String orderNo, long buyerId) {
        return queryLong("INSERT INTO commerce.shop_order (order_no, buyer_user_id, merchant_id, total_amount, status,"
                + " paid_at, payment_method) VALUES ('" + orderNo + "', " + buyerId + ", " + merchantId
                + ", 79.80, 'PAID', now(), 'CASH') RETURNING id");
    }

    private long insertAttempt(long order, String status, String tradeNo) {
        boolean received = !status.equals("CREATED") && !status.equals("CLOSED");
        return queryLong("INSERT INTO commerce.payment_attempt (pay_no, order_id, amount, status, paid_at,"
                + " channel_trade_no) VALUES ('" + order + "-" + tradeNo + "', " + order + ", 79.80, '" + status
                + "', " + (received ? "now()" : "NULL") + ", " + (received ? "'" + tradeNo + "'" : "NULL")
                + ") RETURNING id");
    }

    @SuppressWarnings("unchecked")
    private static <T> T transactional(T repository, PlatformTransactionManager transactions) {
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
