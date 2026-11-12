package com.eypasoft.euframe;

import com.eypasoft.euframe.user.identity.adapter.in.web.dto.RegisterRequest;
import com.eypasoft.euframe.user.identity.application.AuthService;
import com.eypasoft.euframe.user.ledger.application.UserWalletService;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Accounts and opening funds are seeded; premium plans come from migrations and purchases use the actual UI. */
final class AccountBrowserFixture {
    private final JdbcTemplate jdbc;

    AccountBrowserFixture(AuthService auth, UserWalletService wallets, JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        for (String device : List.of("desktop", "mobile")) {
            for (String role : List.of("member", "staff")) {
                String username = "acceptance_" + role + "_" + device;
                var request = new RegisterRequest();
                request.setUsername(username);
                request.setEmail(username + "@example.test");
                request.setPassword("FixturePassword1234");
                long id = auth.register(request.toCommand()).id();
                if (role.equals("staff")) jdbc.update("UPDATE identity.user_account SET role='ADMIN' WHERE id=?", id);
                else {
                    wallets.creditBalance(id, new BigDecimal("100.00"), "TEST", username, "Account acceptance opening funds");
                    wallets.creditPoints(id, 2000, "TEST", username + ":points", null, "Account acceptance opening points");
                }
            }
        }
    }

    void verify() {
        for (String device : List.of("desktop", "mobile")) {
            var wallet = jdbc.queryForMap("SELECT w.* FROM ledger.user_wallet w JOIN identity.user_account u ON u.id=w.user_id "
                    + "WHERE u.username=?", "acceptance_member_" + device);
            assertThat((BigDecimal) wallet.get("balance")).isEqualByComparingTo("98.00");
            assertThat(((Number) wallet.get("points")).longValue()).isEqualTo(1129);
            assertThat(jdbc.queryForList("SELECT paid_points FROM identity.content_access_pass_purchase "
                    + "WHERE user_id=? ORDER BY created_at,id", Long.class, wallet.get("user_id"))).containsExactly(256L, 620L);
            assertThat(jdbc.queryForObject("""
                    SELECT count(*) FROM identity.content_access_pass_purchase p
                    JOIN ledger.wallet_entry e ON e.user_id=p.user_id AND e.asset_type='POINTS'
                      AND e.business_type='CONTENT_PASS_PURCHASE' AND e.business_key=p.purchase_no AND e.amount=-p.paid_points
                    WHERE p.user_id=?
                    """, Integer.class, wallet.get("user_id"))).isEqualTo(2);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM ledger.wallet_entry "
                    + "WHERE user_id=? AND balance_before+amount<>balance_after", Integer.class, wallet.get("user_id"))).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM theme.user_theme WHERE user_id=?", Integer.class,
                    wallet.get("user_id"))).isZero();
        }
    }
}
