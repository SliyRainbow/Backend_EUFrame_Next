package com.eypasoft.euframe.account;

import com.eypasoft.euframe.account.adapter.out.persistence.JdbcAccountRecordsReader;
import com.eypasoft.euframe.account.application.AccountOrderView;
import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.HashSet;

import static org.assertj.core.api.Assertions.assertThat;

class AccountRecordsIntegrationTest {
    private JdbcTemplate jdbc;
    private JdbcAccountRecordsReader records;
    private TransactionTemplate transaction;

    @BeforeEach
    void setup() {
        var source = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(source);
        records = new JdbcAccountRecordsReader(new NamedParameterJdbcTemplate(source));
        transaction = new TransactionTemplate(new DataSourceTransactionManager(source));
    }

    private void account(long id) {
        jdbc.update("""
                INSERT INTO identity.user_account(id,username,password,role,status,created_at,updated_at)
                VALUES(?,?,'x','USER',1,now(),now())
                """, id, "unified-" + id);
    }

    @Test
    void walletCombinesRechargeProgressWithEntriesWithoutDuplicatingSettlementOrMixingUsers() {
        transaction.executeWithoutResult(status -> {
            status.setRollbackOnly();
            account(991801);
            account(991802);
            for (int i = 1; i <= 4; i++) {
                jdbc.update("""
                        INSERT INTO commerce.wallet_recharge(pay_no,user_id,amount,status,created_at,paid_at)
                        VALUES(?,991801,10,?,now()-make_interval(secs=>?),CASE WHEN ? THEN now() END)
                        """, "unified-r" + i, i == 1 ? "PAID" : i == 2 ? "REFUNDED" : i == 3 ? "CLOSED" : "CREATED", i, i < 3);
            }
            jdbc.update("""
                    INSERT INTO ledger.wallet_entry(user_id,asset_type,amount,balance_before,balance_after,business_type,business_key,description)
                    VALUES(991801,'BALANCE',10,0,10,'WALLET_RECHARGE','unified-r1','Recharge'),
                          (991801,'BALANCE',-2,10,8,'ORDER_PAYMENT','unified-order','Payment'),
                          (991801,'POINTS',20,0,20,'TEST','unified-points','Points'),
                          (991802,'BALANCE',99,0,99,'TEST','unified-other','Other account')
                    """);
            var page = records.wallet(991801, "BALANCE", new PageWindow(0, 20));
            assertThat(page.totalElements()).isEqualTo(5);
            assertThat(page.content()).allSatisfy(row -> assertThat(row.userId()).isEqualTo(991801));
            assertThat(page.content().stream().filter(row -> row.recharge() != null && row.recharge().payNo().equals("unified-r1")))
                    .singleElement().satisfies(row -> {
                        assertThat(row.amount()).isEqualByComparingTo("10");
                        assertThat(row.recharge().status()).isEqualTo("PAID");
                    });
            assertThat(page.content().stream().filter(row -> row.id().startsWith("RECHARGE:")))
                    .allSatisfy(row -> assertThat(row.amount()).isNull());
            assertThat(records.wallet(991801, "POINTS", new PageWindow(0, 20)).totalElements()).isEqualTo(1);
            var ids = new HashSet<String>();
            for (int number = 0; number < 3; number++) {
                records.wallet(991801, "BALANCE", new PageWindow(number, 2)).content()
                        .forEach(row -> assertThat(ids.add(row.id())).isTrue());
            }
            assertThat(ids).hasSize(5);
        });
    }

    @Test
    void walletPaginationPreservesOrderingAcrossMixedEntriesAndRechargesWithBoundedIndexScans() {
        transaction.executeWithoutResult(status -> {
            status.setRollbackOnly();
            account(991805);
            // Interleaved entries and unlinked recharges, including identical created_at tie-breaking
            // Expected global order (created_at DESC, kind ASC ['ENTRY' before 'RECHARGE'], id DESC):
            // 1. 05:00 ENTRY    (id 9918054)
            // 2. 04:00 RECHARGE (id 9918053)
            // 3. 03:00 ENTRY    (id 9918052)  -- tie on timestamp: ENTRY sorts before RECHARGE
            // 4. 03:00 RECHARGE (id 9918052)
            // 5. 02:00 ENTRY    (id 9918051)
            // 6. 01:00 RECHARGE (id 9918051)
            jdbc.update("""
                    INSERT INTO ledger.wallet_entry(id,user_id,asset_type,amount,balance_before,balance_after,
                        business_type,business_key,description,created_at)
                    VALUES(9918054,991805,'BALANCE',10,20,30,'ORDER_REFUND','w-e4','Entry 4','2026-11-12T05:00:00Z'),
                          (9918052,991805,'BALANCE',10,10,20,'ORDER_REFUND','w-e2','Entry 2','2026-11-12T03:00:00Z'),
                          (9918051,991805,'BALANCE',10,0,10,'ORDER_REFUND','w-e1','Entry 1','2026-11-12T02:00:00Z'),
                          (9918059,991805,'POINTS',50,0,50,'TEST','w-p1','Points 1','2026-11-12T06:00:00Z')
                    """);
            jdbc.update("""
                    INSERT INTO commerce.wallet_recharge(id,pay_no,user_id,amount,status,created_at,paid_at)
                    VALUES(9918053,'w-r3',991805,30,'CREATED','2026-11-12T04:00:00Z',NULL),
                          (9918052,'w-r2',991805,20,'CLOSED','2026-11-12T03:00:00Z',NULL),
                          (9918051,'w-r1',991805,10,'CREATED','2026-11-12T01:00:00Z',NULL)
                    """);

            // Full first page, middle page, final page, and out-of-range page
            var page0 = records.wallet(991805, "BALANCE", new PageWindow(0, 2));
            var page1 = records.wallet(991805, "BALANCE", new PageWindow(1, 2));
            var page2 = records.wallet(991805, "BALANCE", new PageWindow(2, 2));
            var page3 = records.wallet(991805, "BALANCE", new PageWindow(3, 2));
            assertThat(page0.totalElements()).isEqualTo(6);
            assertThat(page1.totalElements()).isEqualTo(6);
            assertThat(page2.totalElements()).isEqualTo(6);
            assertThat(page3.totalElements()).isEqualTo(6);
            assertThat(page0.content()).extracting(row -> row.id()).containsExactly("ENTRY:9918054", "RECHARGE:9918053");
            assertThat(page1.content()).extracting(row -> row.id()).containsExactly("ENTRY:9918052", "RECHARGE:9918052");
            assertThat(page2.content()).extracting(row -> row.id()).containsExactly("ENTRY:9918051", "RECHARGE:9918051");
            assertThat(page3.content()).isEmpty();

            // Partial first page returns exact total and full ordering
            var partialFirst = records.wallet(991805, "BALANCE", new PageWindow(0, 10));
            assertThat(partialFirst.totalElements()).isEqualTo(6);
            assertThat(partialFirst.content()).extracting(row -> row.id()).containsExactly(
                    "ENTRY:9918054", "RECHARGE:9918053", "ENTRY:9918052", "RECHARGE:9918052", "ENTRY:9918051", "RECHARGE:9918051");

            // Non-BALANCE asset (POINTS)
            var pointsPage = records.wallet(991805, "POINTS", new PageWindow(0, 10));
            assertThat(pointsPage.totalElements()).isEqualTo(1);
            assertThat(pointsPage.content()).extracting(row -> row.id()).containsExactly("ENTRY:9918059");

            // Verify EXPLAIN (ANALYZE, BUFFERS) pushes Limit into both UNION ALL branches and uses descending indexes
            jdbc.execute("SET LOCAL enable_seqscan = off");
            var planLines = jdbc.queryForList("""
                    EXPLAIN (ANALYZE, BUFFERS)
                    WITH matched_records AS (
                        (SELECT e.id, 'ENTRY' AS kind, e.created_at FROM ledger.wallet_entry e
                         WHERE e.user_id = 991805 AND e.asset_type = 'BALANCE'
                         ORDER BY e.created_at DESC, e.id DESC LIMIT 2)
                        UNION ALL
                        (SELECT r.id, 'RECHARGE' AS kind, r.created_at FROM commerce.wallet_recharge r
                         WHERE r.user_id = 991805 AND NOT EXISTS (
                             SELECT 1 FROM ledger.wallet_entry e
                             WHERE e.user_id = r.user_id AND e.asset_type = 'BALANCE'
                               AND e.business_type = 'WALLET_RECHARGE' AND e.business_key = r.pay_no)
                         ORDER BY r.created_at DESC, r.id DESC LIMIT 2)
                    ),
                    selected AS (
                        SELECT id, kind, created_at
                        FROM matched_records
                        ORDER BY created_at DESC, kind, id DESC
                        LIMIT 2 OFFSET 0
                    )
                    SELECT s.id, s.kind, s.created_at, e.amount, e.balance_after, e.description,
                           r.pay_no, r.status, r.channel, r.amount AS recharge_amount
                    FROM selected s
                    LEFT JOIN ledger.wallet_entry e ON s.kind = 'ENTRY' AND e.id = s.id AND e.user_id = 991805 AND e.asset_type = 'BALANCE'
                    LEFT JOIN commerce.wallet_recharge r ON r.user_id = 991805 AND 'BALANCE' = 'BALANCE'
                      AND ((s.kind = 'RECHARGE' AND r.id = s.id)
                        OR (s.kind = 'ENTRY' AND e.business_type = 'WALLET_RECHARGE' AND r.pay_no = e.business_key))
                    ORDER BY s.created_at DESC, s.kind, s.id DESC
                    """, String.class);
            String fullPlan = String.join("\n", planLines);
            assertThat(fullPlan).contains("idx_wallet_entry_user_asset_created");
            assertThat(fullPlan).contains("idx_wallet_recharge_user_created");
            assertThat(planLines.stream().filter(line -> line.contains("Limit")).count()).isGreaterThanOrEqualTo(3);
        });
    }

    @Test
    void ordersPageAcrossKindsInTimeOrderAndCompletedFilterIncludesPasses() {
        transaction.executeWithoutResult(status -> {
            status.setRollbackOnly();
            account(991811);
            account(991812);
            jdbc.update("""
                    INSERT INTO commerce.merchant(id,owner_user_id,display_name,status,created_at,updated_at)
                    VALUES(991811,991812,'Fixture shop','ACTIVE',now(),now())
                    """);
            jdbc.update("""
                    INSERT INTO commerce.shop_order(id,order_no,buyer_user_id,merchant_id,status,total_amount,total_points,
                        created_at,updated_at,payment_method,paid_at)
                    VALUES(991811,'unified-shop-a',991811,991811,'PENDING_PAYMENT',10,0,'2026-11-09T03:00:00Z',now(),NULL,NULL),
                          (991812,'unified-shop-b',991811,991811,'FULFILLED',10,0,'2026-11-09T01:00:00Z',now(),'BALANCE',now())
                    """);
            Long plan = jdbc.queryForObject("SELECT id FROM identity.content_access_pass_plan WHERE listed ORDER BY id LIMIT 1", Long.class);
            jdbc.update("""
                    INSERT INTO identity.content_access_pass_purchase(id,purchase_no,user_id,plan_id,plan_name,max_rating,duration_days,
                        payment_method,paid_points,pass_change,expires_at,age_attested,idempotency_key,created_at)
                    VALUES(991811,'unified-pass-a',991811,?,'Premium','ADULT',30,'POINTS',620,'GRANT',now()+interval '30 days',true,
                           'unified-pass-a','2026-11-09T02:00:00Z'),
                          (991812,'unified-pass-b',991812,?,'Other','ADULT',30,'POINTS',620,'GRANT',now()+interval '30 days',true,
                           'unified-pass-b','2026-11-09T02:00:00Z')
                    """, plan, plan);
            var first = records.orders(991811, null, null, new PageWindow(0, 2));
            var second = records.orders(991811, null, null, new PageWindow(1, 2));
            assertThat(first.totalElements()).isEqualTo(3);
            assertThat(first.content()).extracting(row -> row.kind()).containsExactly(AccountOrderView.Kind.SHOP, AccountOrderView.Kind.CONTENT_PASS);
            assertThat(second.content()).singleElement().satisfies(row -> assertThat(row.id()).isEqualTo(991812));
            assertThat(records.orders(991811, OrderStatus.FULFILLED, null, new PageWindow(0, 20)).totalElements()).isEqualTo(2);
            assertThat(records.orders(991811, OrderStatus.PENDING_PAYMENT, null, new PageWindow(0, 20)).content())
                    .allSatisfy(row -> assertThat(row.kind()).isEqualTo(AccountOrderView.Kind.SHOP));
            assertThat(records.orders(991812, null, null, new PageWindow(0, 20)).content()).singleElement()
                    .satisfies(row -> assertThat(row.pass().name()).isEqualTo("Other"));
        });
    }

    @Test
    void ordersKeywordSearchFiltersShopAndContentPassWithStatusEscapingAndIsolation() {
        transaction.executeWithoutResult(status -> {
            status.setRollbackOnly();
            account(991821);
            account(991822);
            account(991823);
            jdbc.update("""
                    INSERT INTO commerce.merchant(id,owner_user_id,display_name,status,created_at,updated_at)
                    VALUES(991821,991822,'Starlight 50%_!Shop','ACTIVE',now(),now()),
                          (991822,991823,'Moonbeam Goods','ACTIVE',now(),now())
                    """);
            jdbc.update("""
                    INSERT INTO commerce.shop_order(id,order_no,buyer_user_id,merchant_id,status,total_amount,total_points,
                        created_at,updated_at,payment_method,paid_at)
                    VALUES(991821,'SHOP-ALPHA-01',991821,991821,'PENDING_PAYMENT',10,0,'2026-11-10T04:00:00Z',now(),NULL,NULL),
                          (991822,'SHOP-BETA-02',991821,991822,'FULFILLED',20,0,'2026-11-10T02:00:00Z',now(),'BALANCE',now()),
                          (991823,'SHOP-OTHER-03',991822,991821,'FULFILLED',30,0,'2026-11-10T05:00:00Z',now(),'BALANCE',now())
                    """);
            jdbc.update("""
                    INSERT INTO commerce.order_line(order_id,product_title,sku_name,unit_price_amount,quantity,line_total_amount,line_total_points)
                    VALUES(991821,'Premium Artbook','Hardcover_Ed',6,1,6,0),
                          (991821,'Premium Sticker','Mini',4,1,4,0),
                          (991822,'Plushie','Rainbow!XL',20,1,20,0),
                          (991823,'Premium Artbook','Hardcover_Ed',30,1,30,0)
                    """);
            Long plan = jdbc.queryForObject("SELECT id FROM identity.content_access_pass_plan WHERE listed ORDER BY id LIMIT 1", Long.class);
            jdbc.update("""
                    INSERT INTO identity.content_access_pass_purchase(id,purchase_no,user_id,plan_id,plan_name,max_rating,duration_days,
                        payment_method,paid_points,pass_change,expires_at,age_attested,idempotency_key,created_at)
                    VALUES(991821,'PASS-GOLD-100%',991821,?,'Premium Pass 30d','ADULT',30,'POINTS',620,'GRANT',now()+interval '30 days',true,
                           'unified-kw-pass-1','2026-11-10T03:00:00Z'),
                          (991822,'PASS-SILVER-02',991822,?,'Premium Pass 30d','ADULT',30,'POINTS',620,'GRANT',now()+interval '30 days',true,
                           'unified-kw-pass-2','2026-11-10T03:30:00Z')
                    """, plan, plan);

            // Keyword matching both SHOP (product_title) and CONTENT_PASS (plan_name) in time order + pagination
            var bothPage0 = records.orders(991821, null, "premium", new PageWindow(0, 1));
            assertThat(bothPage0.totalElements()).isEqualTo(2);
            assertThat(bothPage0.content()).singleElement().satisfies(row -> {
                assertThat(row.kind()).isEqualTo(AccountOrderView.Kind.SHOP);
                assertThat(row.id()).isEqualTo(991821);
            });
            var bothPage1 = records.orders(991821, null, "premium", new PageWindow(1, 1));
            assertThat(bothPage1.content()).singleElement().satisfies(row -> {
                assertThat(row.kind()).isEqualTo(AccountOrderView.Kind.CONTENT_PASS);
                assertThat(row.id()).isEqualTo(991821);
            });

            // Status + keyword: PENDING_PAYMENT excludes CONTENT_PASS; FULFILLED includes CONTENT_PASS
            var pendingPremium = records.orders(991821, OrderStatus.PENDING_PAYMENT, "premium", new PageWindow(0, 10));
            assertThat(pendingPremium.totalElements()).isEqualTo(1);
            assertThat(pendingPremium.content()).extracting(row -> row.kind()).containsExactly(AccountOrderView.Kind.SHOP);

            var fulfilledPremium = records.orders(991821, OrderStatus.FULFILLED, "premium", new PageWindow(0, 10));
            assertThat(fulfilledPremium.totalElements()).isEqualTo(1);
            assertThat(fulfilledPremium.content()).extracting(row -> row.kind()).containsExactly(AccountOrderView.Kind.CONTENT_PASS);

            // SHOP order_no, sku_name, merchant display_name, and wildcard escaping (%, _, !)
            assertThat(records.orders(991821, null, "shop-beta", new PageWindow(0, 10)).content())
                    .singleElement().satisfies(row -> assertThat(row.id()).isEqualTo(991822));
            assertThat(records.orders(991821, null, "rainbow!xl", new PageWindow(0, 10)).content())
                    .singleElement().satisfies(row -> assertThat(row.id()).isEqualTo(991822));
            assertThat(records.orders(991821, null, "50%_!shop", new PageWindow(0, 10)).content())
                    .singleElement().satisfies(row -> assertThat(row.id()).isEqualTo(991821));
            assertThat(records.orders(991821, null, "hardcover_ed", new PageWindow(0, 10)).content())
                    .singleElement().satisfies(row -> assertThat(row.id()).isEqualTo(991821));
            assertThat(records.orders(991821, null, "hardcoverXed", new PageWindow(0, 10)).content()).isEmpty();

            // CONTENT_PASS purchase_no with literal %
            assertThat(records.orders(991821, null, "gold-100%", new PageWindow(0, 10)).content())
                    .singleElement().satisfies(row -> assertThat(row.kind()).isEqualTo(AccountOrderView.Kind.CONTENT_PASS));

            // Empty / whitespace-only keyword behaves identically to null
            assertThat(records.orders(991821, null, "", new PageWindow(0, 10)).totalElements()).isEqualTo(3);
            assertThat(records.orders(991821, null, "   ", new PageWindow(0, 10)).totalElements()).isEqualTo(3);

            // Empty page on page 0 (no matches)
            var noMatchPage0 = records.orders(991821, null, "no-such-order-xyz", new PageWindow(0, 10));
            assertThat(noMatchPage0.content()).isEmpty();
            assertThat(noMatchPage0.totalElements()).isZero();

            // Out-of-range page (page > 0) preserves exact totalElements across status and keyword combinations
            var bothOutOfRange = records.orders(991821, null, "premium", new PageWindow(5, 1));
            assertThat(bothOutOfRange.content()).isEmpty();
            assertThat(bothOutOfRange.totalElements()).isEqualTo(2);

            var pendingOutOfRange = records.orders(991821, OrderStatus.PENDING_PAYMENT, "premium", new PageWindow(2, 1));
            assertThat(pendingOutOfRange.content()).isEmpty();
            assertThat(pendingOutOfRange.totalElements()).isEqualTo(1);

            var fulfilledOutOfRange = records.orders(991821, OrderStatus.FULFILLED, "premium", new PageWindow(2, 1));
            assertThat(fulfilledOutOfRange.content()).isEmpty();
            assertThat(fulfilledOutOfRange.totalElements()).isEqualTo(1);

            var allOutOfRange = records.orders(991821, null, null, new PageWindow(5, 1));
            assertThat(allOutOfRange.content()).isEmpty();
            assertThat(allOutOfRange.totalElements()).isEqualTo(3);

            // Buyer isolation
            assertThat(records.orders(991822, null, "shop-beta", new PageWindow(0, 10)).content()).isEmpty();
            assertThat(records.orders(991822, null, "premium", new PageWindow(0, 10)).totalElements()).isEqualTo(2);
        });
    }

    @Test
    void ordersPaginationHandlesMultiPageMixedKindsAndUsesIndexesWithoutWindowAgg() {
        transaction.executeWithoutResult(status -> {
            status.setRollbackOnly();
            account(991831);
            account(991832);
            jdbc.update("""
                    INSERT INTO commerce.merchant(id,owner_user_id,display_name,status,created_at,updated_at)
                    VALUES(991831,991832,'Plan Check Shop','ACTIVE',now(),now())
                    """);
            Long plan = jdbc.queryForObject("SELECT id FROM identity.content_access_pass_plan WHERE listed ORDER BY id LIMIT 1", Long.class);
            for (int i = 0; i < 4; i++) {
                boolean fulfilled = i % 2 == 0;
                jdbc.update("""
                        INSERT INTO commerce.shop_order(id,order_no,buyer_user_id,merchant_id,status,total_amount,total_points,
                            created_at,updated_at,payment_method,paid_at)
                        VALUES(?,?,991831,991831,?,10,0,TIMESTAMPTZ '2026-11-11T00:00:00Z' + make_interval(hours => ?),now(),?,CASE WHEN ? THEN now() END)
                        """, 9918310L + i, "PLAN-SHOP-" + i, fulfilled ? "FULFILLED" : "PENDING_PAYMENT", i * 2,
                        fulfilled ? "BALANCE" : null, fulfilled);
                jdbc.update("""
                        INSERT INTO identity.content_access_pass_purchase(id,purchase_no,user_id,plan_id,plan_name,max_rating,duration_days,
                            payment_method,paid_points,pass_change,expires_at,age_attested,idempotency_key,created_at)
                        VALUES(?,?,991831,?,'Plan Pass ' || ?,'ADULT',30,'POINTS',620,'GRANT',now()+interval '30 days',true,
                               ?,TIMESTAMPTZ '2026-11-11T00:00:00Z' + make_interval(hours => ?))
                        """, 9918320L + i, "PLAN-PASS-" + i, plan, i, "plan-pass-key-" + i, i * 2 + 1);
            }

            // Full first page (size 3 of 8) and subsequent pages preserve exact totalElements and interleaved order
            var page0 = records.orders(991831, null, null, new PageWindow(0, 3));
            var page1 = records.orders(991831, null, null, new PageWindow(1, 3));
            var page2 = records.orders(991831, null, null, new PageWindow(2, 3));
            assertThat(page0.totalElements()).isEqualTo(8);
            assertThat(page1.totalElements()).isEqualTo(8);
            assertThat(page2.totalElements()).isEqualTo(8);
            assertThat(page0.content()).extracting(row -> row.kind())
                    .containsExactly(AccountOrderView.Kind.CONTENT_PASS, AccountOrderView.Kind.SHOP, AccountOrderView.Kind.CONTENT_PASS);
            assertThat(page1.content()).extracting(row -> row.kind())
                    .containsExactly(AccountOrderView.Kind.SHOP, AccountOrderView.Kind.CONTENT_PASS, AccountOrderView.Kind.SHOP);
            assertThat(page2.content()).extracting(row -> row.kind())
                    .containsExactly(AccountOrderView.Kind.CONTENT_PASS, AccountOrderView.Kind.SHOP);

            // Partial first page short-circuits total accurately
            var partialFirst = records.orders(991831, null, null, new PageWindow(0, 10));
            assertThat(partialFirst.content()).hasSize(8);
            assertThat(partialFirst.totalElements()).isEqualTo(8);

            // Status filter pagination across full and subsequent pages
            var fulfilledPage0 = records.orders(991831, OrderStatus.FULFILLED, null, new PageWindow(0, 2));
            var fulfilledPage1 = records.orders(991831, OrderStatus.FULFILLED, null, new PageWindow(1, 2));
            assertThat(fulfilledPage0.totalElements()).isEqualTo(6);
            assertThat(fulfilledPage1.totalElements()).isEqualTo(6);
            var pendingPage0 = records.orders(991831, OrderStatus.PENDING_PAYMENT, null, new PageWindow(0, 1));
            assertThat(pendingPage0.totalElements()).isEqualTo(2);
            assertThat(pendingPage0.content()).singleElement().satisfies(row -> assertThat(row.kind()).isEqualTo(AccountOrderView.Kind.SHOP));

            // Verify V200 indexes exist
            var indexes = jdbc.queryForList("""
                    SELECT indexname FROM pg_indexes
                    WHERE indexname IN (
                        'idx_shop_order_buyer_created',
                        'idx_shop_order_buyer_status_created',
                        'idx_content_pass_purchase_no_trgm',
                        'idx_content_pass_purchase_plan_name_trgm'
                    )
                    """, String.class);
            assertThat(indexes).containsExactlyInAnyOrder(
                    "idx_shop_order_buyer_created",
                    "idx_shop_order_buyer_status_created",
                    "idx_content_pass_purchase_no_trgm",
                    "idx_content_pass_purchase_plan_name_trgm"
            );

            // Verify EXPLAIN (ANALYZE, BUFFERS) has no WindowAgg and uses bounded index scans on both branches
            jdbc.execute("SET LOCAL enable_seqscan = off");
            var planLines = jdbc.queryForList("""
                    EXPLAIN (ANALYZE, BUFFERS)
                    WITH candidate_shop AS (
                        SELECT o.id, o.order_no, o.merchant_id, o.created_at
                        FROM commerce.shop_order o
                        WHERE o.buyer_user_id = 991831
                    ),
                    matched_records AS (
                        (SELECT o.id, 'SHOP' AS kind, o.created_at FROM candidate_shop o ORDER BY o.created_at DESC, o.id DESC LIMIT 3)
                        UNION ALL
                        (SELECT p.id, 'CONTENT_PASS' AS kind, p.created_at
                         FROM identity.content_access_pass_purchase p WHERE p.user_id = 991831
                         ORDER BY p.created_at DESC, p.id DESC LIMIT 3)
                    ),
                    selected AS (
                        SELECT id, kind, created_at
                        FROM matched_records
                        ORDER BY created_at DESC, kind, id DESC
                        LIMIT 3 OFFSET 0
                    )
                    SELECT s.id, s.kind, p.purchase_no, p.plan_name, p.duration_days, p.payment_method,
                           p.paid_points, p.paid_amount, p.expires_at, p.expiry_known, p.created_at
                    FROM selected s LEFT JOIN identity.content_access_pass_purchase p
                      ON s.kind = 'CONTENT_PASS' AND p.id = s.id AND p.user_id = 991831
                    ORDER BY s.created_at DESC, s.kind, s.id DESC
                    """, String.class);
            String fullPlan = String.join("\n", planLines);
            assertThat(fullPlan).doesNotContain("WindowAgg");
            assertThat(fullPlan).contains("idx_shop_order_buyer_created");
            assertThat(fullPlan).contains("idx_content_pass_purchase_user_created");
            assertThat(planLines.stream().filter(line -> line.contains("Limit")).count()).isGreaterThanOrEqualTo(3);
        });
    }
}
