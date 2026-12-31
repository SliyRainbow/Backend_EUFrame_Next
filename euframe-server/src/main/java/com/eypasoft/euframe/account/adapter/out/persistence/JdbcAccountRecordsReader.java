package com.eypasoft.euframe.account.adapter.out.persistence;

import com.eypasoft.euframe.account.application.AccountOrderView;
import com.eypasoft.euframe.account.application.WalletRecordView;
import com.eypasoft.euframe.account.application.port.out.AccountRecordsReader;
import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Locale;

/** Account read projection in the composition module. It never copies or mutates business records. */
@Repository
public class JdbcAccountRecordsReader implements AccountRecordsReader {
    private static final String UNLINKED_RECHARGE = """
            NOT EXISTS (SELECT 1 FROM ledger.wallet_entry e
                WHERE e.user_id=r.user_id AND e.asset_type='BALANCE'
                  AND e.business_type='WALLET_RECHARGE' AND e.business_key=r.pay_no)
            """;
    private static final String SHOP_KEYWORD_PREDICATE = """
            (
                LOWER(o.order_no) LIKE :pattern ESCAPE '!'
                OR EXISTS (
                    SELECT 1 FROM commerce.order_line l
                    WHERE l.order_id = o.id
                      AND (LOWER(l.product_title) LIKE :pattern ESCAPE '!' OR LOWER(l.sku_name) LIKE :pattern ESCAPE '!')
                )
                OR EXISTS (
                    SELECT 1 FROM commerce.merchant m
                    WHERE m.id = o.merchant_id
                      AND LOWER(m.display_name) LIKE :pattern ESCAPE '!'
                )
            )""";
    private static final String PASS_KEYWORD_FILTER = """
             AND (
                LOWER(p.purchase_no) LIKE :pattern ESCAPE '!'
                OR LOWER(p.plan_name) LIKE :pattern ESCAPE '!'
            )""";
    private final NamedParameterJdbcTemplate jdbc;

    public JdbcAccountRecordsReader(NamedParameterJdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override
    public PageResult<OrderReference> orders(long userId, OrderStatus status, String keyword, PageWindow window) {
        var parameters = new MapSqlParameterSource("user", userId)
                .addValue("limit", window.size())
                .addValue("offset", window.offset());
        String normalizedKeyword = keyword == null ? "" : keyword.trim();
        boolean hasKeyword = !normalizedKeyword.isEmpty();
        if (hasKeyword) parameters.addValue("pattern", toLikePattern(normalizedKeyword));
        if (status != null) parameters.addValue("status", status.name());
        boolean includePasses = status == null || status == OrderStatus.FULFILLED;

        String shopStatusFilter = status == null ? "" : " AND o.status = :status";
        String shopKeywordWhere = hasKeyword ? " WHERE " + SHOP_KEYWORD_PREDICATE : "";
        String passFilter = hasKeyword ? PASS_KEYWORD_FILTER : "";
        String shop = "SELECT o.id, 'SHOP' AS kind, o.created_at FROM candidate_shop o" + shopKeywordWhere;
        String combined = includePasses ? shop + " UNION ALL SELECT p.id, 'CONTENT_PASS' AS kind, p.created_at"
                + " FROM identity.content_access_pass_purchase p WHERE p.user_id = :user" + passFilter : shop;

        long[] totalHolder = new long[1];
        List<OrderReference> rows = jdbc.query("""
                WITH candidate_shop AS (
                    SELECT o.id, o.order_no, o.merchant_id, o.created_at
                    FROM commerce.shop_order o
                    WHERE o.buyer_user_id = :user%s
                ),
                matched_records AS (
                    %s
                ),
                selected AS (
                    SELECT id, kind, created_at, COUNT(*) OVER() AS total_count
                    FROM matched_records
                    ORDER BY created_at DESC, kind, id DESC
                    LIMIT :limit OFFSET :offset
                )
                SELECT s.id, s.kind, s.total_count, p.purchase_no, p.plan_name, p.duration_days, p.payment_method,
                       p.paid_points, p.paid_amount, p.expires_at, p.expiry_known, p.created_at
                FROM selected s LEFT JOIN identity.content_access_pass_purchase p
                  ON s.kind = 'CONTENT_PASS' AND p.id = s.id AND p.user_id = :user
                ORDER BY s.created_at DESC, s.kind, s.id DESC
                """.formatted(shopStatusFilter, combined), parameters, (rs, index) -> {
            if (index == 0) totalHolder[0] = rs.getLong("total_count");
            var kind = AccountOrderView.Kind.valueOf(rs.getString("kind"));
            var pass = kind == AccountOrderView.Kind.CONTENT_PASS ? new AccountOrderView.PassOrder(rs.getLong("id"),
                    rs.getString("purchase_no"), rs.getString("plan_name"), rs.getObject("duration_days", Integer.class),
                    rs.getString("payment_method"), rs.getObject("paid_points", Long.class), rs.getBigDecimal("paid_amount"),
                    instant(rs, "expires_at"), rs.getBoolean("expiry_known"), instant(rs, "created_at")) : null;
            return new OrderReference(rs.getLong("id"), kind, pass);
        });
        long total;
        if (!rows.isEmpty()) {
            total = totalHolder[0];
        } else if (window.number() == 0) {
            total = 0L;
        } else {
            total = countOrders(parameters, shopStatusFilter, combined);
        }
        return PageResult.of(rows, window, total);
    }

    private long countOrders(MapSqlParameterSource parameters, String shopStatusFilter, String combined) {
        Long count = jdbc.queryForObject("""
                WITH candidate_shop AS (
                    SELECT o.id, o.order_no, o.merchant_id, o.created_at
                    FROM commerce.shop_order o
                    WHERE o.buyer_user_id = :user%s
                ),
                matched_records AS (
                    %s
                )
                SELECT COUNT(*) FROM matched_records
                """.formatted(shopStatusFilter, combined), parameters, Long.class);
        return count == null ? 0L : count;
    }

    private static String toLikePattern(String keyword) {
        String escaped = keyword.toLowerCase(Locale.ROOT)
                .replace("!", "!!")
                .replace("%", "!%")
                .replace("_", "!_");
        return "%" + escaped + "%";
    }

    @Override
    public PageResult<WalletRecordView> wallet(long userId, String asset, PageWindow window) {
        var parameters = new MapSqlParameterSource("user", userId).addValue("asset", asset)
                .addValue("limit", window.size()).addValue("offset", window.offset());
        boolean balance = "BALANCE".equals(asset);
        long total = jdbc.queryForObject("SELECT count(*) FROM ledger.wallet_entry WHERE user_id=:user AND asset_type=:asset",
                parameters, Long.class);
        if (balance) total += jdbc.queryForObject("SELECT count(*) FROM commerce.wallet_recharge r WHERE r.user_id=:user AND "
                + UNLINKED_RECHARGE, parameters, Long.class);
        String combined = """
                SELECT e.id,'ENTRY' AS kind,e.created_at FROM ledger.wallet_entry e WHERE e.user_id=:user AND e.asset_type=:asset
                """;
        if (balance) combined += " UNION ALL SELECT r.id,'RECHARGE',r.created_at FROM commerce.wallet_recharge r"
                + " WHERE r.user_id=:user AND " + UNLINKED_RECHARGE;
        List<WalletRecordView> rows = jdbc.query("""
                WITH selected AS (
                    SELECT * FROM (%s) records ORDER BY created_at DESC,kind,id DESC LIMIT :limit OFFSET :offset
                )
                SELECT s.id,s.kind,s.created_at,e.amount,e.balance_after,e.description,
                       r.pay_no,r.status,r.channel,r.amount AS recharge_amount
                FROM selected s
                LEFT JOIN ledger.wallet_entry e ON s.kind='ENTRY' AND e.id=s.id AND e.user_id=:user AND e.asset_type=:asset
                LEFT JOIN commerce.wallet_recharge r ON r.user_id=:user AND :asset='BALANCE'
                  AND ((s.kind='RECHARGE' AND r.id=s.id)
                    OR (s.kind='ENTRY' AND e.business_type='WALLET_RECHARGE' AND r.pay_no=e.business_key))
                ORDER BY s.created_at DESC,s.kind,s.id DESC
                """.formatted(combined), parameters, (rs, index) -> {
            String payNo = rs.getString("pay_no");
            var recharge = payNo == null ? null : new WalletRecordView.Recharge(payNo, rs.getString("status"),
                    rs.getString("channel"), rs.getBigDecimal("recharge_amount"));
            return new WalletRecordView(rs.getString("kind") + ":" + rs.getLong("id"), userId, asset,
                    rs.getBigDecimal("amount"), rs.getBigDecimal("balance_after"), rs.getString("description"),
                    instant(rs, "created_at"), recharge);
        });
        return PageResult.of(rows, window, total);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        var value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
