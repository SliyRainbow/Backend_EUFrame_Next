package com.eypasoft.euframe;

import com.eypasoft.euframe.user.identity.adapter.in.web.dto.RegisterRequest;
import com.eypasoft.euframe.user.identity.application.AuthService;
import com.eypasoft.euframe.user.ledger.application.UserWalletService;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Account setup only; merchant, product, order and refund transitions are driven by the browser. */
final class CommerceBrowserFixture {
    private final JdbcTemplate jdbc;

    CommerceBrowserFixture(AuthService auth, UserWalletService wallets, JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        for (String device : List.of("desktop", "mobile")) {
            for (String role : List.of("buyer", "seller", "seller2", "admin")) {
                String username = "acceptance_" + role + "_" + device;
                var request = new RegisterRequest();
                request.setUsername(username);
                request.setEmail(username + "@example.test");
                request.setPassword("FixturePassword1234");
                long id = auth.register(request.toCommand()).id();
                if (role.equals("admin")) jdbc.update("UPDATE identity.user_account SET role='ADMIN' WHERE id=?", id);
                if (role.equals("buyer")) {
                    wallets.creditBalance(id, new BigDecimal("100.00"), "TEST", username, "Browser acceptance opening funds");
                    wallets.creditPoints(id, 1000, "TEST", username + ":points", null, "Browser acceptance opening points");
                }
            }
        }
    }

    void verify() {
        for (String device : List.of("desktop", "mobile")) {
            String username = "acceptance_buyer_" + device;
            BigDecimal balance = jdbc.queryForObject("""
                    SELECT w.balance FROM ledger.user_wallet w JOIN identity.user_account u ON u.id=w.user_id
                    WHERE u.username=?
                    """, BigDecimal.class, username);
            assertThat(balance).as("one fulfilled purchase; other orders refunded or cancelled: %s", device)
                    .isEqualByComparingTo("90.00");
            Long points = jdbc.queryForObject("""
                    SELECT w.points FROM ledger.user_wallet w JOIN identity.user_account u ON u.id=w.user_id
                    WHERE u.username=?
                    """, Long.class, username);
            assertThat(points).as("one completed points purchase, one refunded: %s", device).isEqualTo(910);
            Integer brokenEntries = jdbc.queryForObject("""
                    SELECT count(*) FROM ledger.wallet_entry e JOIN identity.user_account u ON u.id=e.user_id
                    WHERE u.username=? AND e.balance_before+e.amount<>e.balance_after
                    """, Integer.class, username);
            assertThat(brokenEntries).as("wallet arithmetic: %s", device).isZero();
        }
    }

    /** Advance only synthetic order timestamps across the seven-day hold, then run the real settlement use case. */
    void prepareSettlements(com.eypasoft.euframe.commerce.settlement.application.MerchantSettlementService settlements,
                            com.eypasoft.euframe.system.service.SysConfigService settings) {
        var policy = new java.util.HashMap<>(settings.getConfig("mall_policy"));
        policy.put("minWithdrawAmount", new BigDecimal("1.00"));
        settings.saveConfig("mall_policy", "Disposable withdrawal threshold", policy, null);
        for (String device : List.of("desktop", "mobile")) {
            List<Long> orderIds = jdbc.queryForList("""
                    SELECT o.id FROM commerce.shop_order o JOIN identity.user_account u ON u.id=o.buyer_user_id
                    WHERE u.username=? AND o.status='FULFILLED'
                    """, Long.class, "acceptance_buyer_" + device);
            assertThat(orderIds).hasSize(2);
            for (Long orderId : orderIds) {
                assertThat(settlements.settle(orderId)).as("hold period must prevent early settlement").isFalse();
                jdbc.update("""
                    UPDATE commerce.shop_order SET created_at=created_at-interval '8 days', paid_at=paid_at-interval '8 days'
                    WHERE id=?
                    """, orderId);
                jdbc.update("""
                    UPDATE commerce.order_shipment SET confirmed_at=confirmed_at-interval '8 days',
                        shipped_at=shipped_at-interval '8 days', created_at=created_at-interval '8 days'
                    WHERE order_id=?
                    """, orderId);
                assertThat(settlements.settle(orderId)).as("eligible synthetic order settles").isTrue();
                assertThat(settlements.settle(orderId)).as("settlement is idempotent").isFalse();
            }
            assertThat(jdbc.queryForObject("""
                    SELECT w.points FROM ledger.user_wallet w JOIN identity.user_account u ON u.id=w.user_id
                    WHERE u.username=?
                    """, Long.class, "acceptance_seller_" + device)).isEqualTo(90);
        }
    }

    void verifyWithdrawals() {
        for (String device : List.of("desktop", "mobile")) {
            var totals = jdbc.queryForMap("""
                    SELECT count(*) AS count, sum(w.amount) FILTER (WHERE w.status='PAID') AS paid
                    FROM commerce.merchant_withdrawal w JOIN commerce.merchant m ON m.id=w.merchant_id
                    JOIN identity.user_account u ON u.id=m.owner_user_id WHERE u.username=?
                    """, "acceptance_seller_" + device);
            assertThat(((Number) totals.get("count")).intValue()).isEqualTo(3);
            assertThat((BigDecimal) totals.get("paid")).isEqualByComparingTo("4.00");
        }
    }
}
