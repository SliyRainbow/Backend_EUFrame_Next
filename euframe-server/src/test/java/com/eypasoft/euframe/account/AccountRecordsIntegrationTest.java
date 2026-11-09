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
            var first = records.orders(991811, null, new PageWindow(0, 2));
            var second = records.orders(991811, null, new PageWindow(1, 2));
            assertThat(first.totalElements()).isEqualTo(3);
            assertThat(first.content()).extracting(row -> row.kind()).containsExactly(AccountOrderView.Kind.SHOP, AccountOrderView.Kind.CONTENT_PASS);
            assertThat(second.content()).singleElement().satisfies(row -> assertThat(row.id()).isEqualTo(991812));
            assertThat(records.orders(991811, OrderStatus.FULFILLED, new PageWindow(0, 20)).totalElements()).isEqualTo(2);
            assertThat(records.orders(991811, OrderStatus.PENDING_PAYMENT, new PageWindow(0, 20)).content())
                    .allSatisfy(row -> assertThat(row.kind()).isEqualTo(AccountOrderView.Kind.SHOP));
            assertThat(records.orders(991812, null, new PageWindow(0, 20)).content()).singleElement()
                    .satisfies(row -> assertThat(row.pass().name()).isEqualTo("Other"));
        });
    }
}
