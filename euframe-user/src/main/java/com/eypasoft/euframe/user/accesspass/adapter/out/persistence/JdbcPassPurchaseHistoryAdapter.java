package com.eypasoft.euframe.user.accesspass.adapter.out.persistence;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.utils.JdbcValues;
import com.eypasoft.euframe.user.accesspass.application.port.out.PassPurchaseHistoryPort;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import java.util.Map;

@Component
class JdbcPassPurchaseHistoryAdapter implements PassPurchaseHistoryPort {
    private final NamedParameterJdbcTemplate jdbc;

    JdbcPassPurchaseHistoryAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public java.util.Optional<String> nameForGrant(long userId, java.time.Instant grantedAt) {
        return jdbc.queryForList("""
                SELECT plan_name FROM identity.content_access_pass_purchase
                WHERE user_id=:user AND created_at=:granted ORDER BY id DESC LIMIT 1
                """, Map.of("user", userId, "granted", java.sql.Timestamp.from(grantedAt)), String.class).stream().findFirst();
    }

    @Override
    public PageResult<Purchase> findByUser(long userId, PageWindow window) {
        var params = Map.of("user", userId, "limit", window.size(), "offset", window.offset());
        long total = jdbc.queryForObject("SELECT count(*) FROM identity.content_access_pass_purchase WHERE user_id=:user", params, Long.class);
        var rows = jdbc.query("""
                SELECT p.id,p.purchase_no,p.plan_name,p.max_rating,p.duration_days,p.payment_method,
                       p.paid_points,p.paid_amount,p.expires_at,p.expiry_known,p.created_at
                FROM identity.content_access_pass_purchase p
                WHERE p.user_id=:user ORDER BY p.created_at DESC,p.id DESC LIMIT :limit OFFSET :offset
                """, params, (rs, index) -> new Purchase(rs.getLong("id"), rs.getString("purchase_no"),
                rs.getString("plan_name"), rs.getString("max_rating"), rs.getObject("duration_days", Integer.class),
                rs.getString("payment_method"), rs.getObject("paid_points", Long.class), rs.getBigDecimal("paid_amount"),
                JdbcValues.timestampInstant(rs, "expires_at"),
                rs.getBoolean("expiry_known"), rs.getTimestamp("created_at").toInstant()));
        return PageResult.of(rows, window, total);
    }
}
