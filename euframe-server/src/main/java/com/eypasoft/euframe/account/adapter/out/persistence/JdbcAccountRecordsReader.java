package com.eypasoft.euframe.account.adapter.out.persistence;

import com.eypasoft.euframe.account.application.AccountOrderView;
import com.eypasoft.euframe.account.application.WalletRecordView;
import com.eypasoft.euframe.account.application.port.out.AccountRecordsReader;
import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.utils.JdbcValues;
import com.eypasoft.euframe.common.utils.SqlLikePatterns;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;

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
                LOWER(o.order_no) LIKE :pattern ESCAPE '\\'
                OR o.id = ANY(ARRAY(
                    SELECT l.order_id FROM commerce.order_line l
                    WHERE LOWER(l.product_title) LIKE :pattern ESCAPE '\\'
                       OR LOWER(l.sku_name) LIKE :pattern ESCAPE '\\'
                ))
                OR o.merchant_id = ANY(ARRAY(
                    SELECT m.id FROM commerce.merchant m
                    WHERE LOWER(m.display_name) LIKE :pattern ESCAPE '\\'
                ))
            )""";
    private static final String PASS_KEYWORD_FILTER = """
             AND (
                LOWER(p.purchase_no) LIKE :pattern ESCAPE '\\'
                OR LOWER(p.plan_name) LIKE :pattern ESCAPE '\\'
            )""";
    private final NamedParameterJdbcTemplate jdbc;

    public JdbcAccountRecordsReader(NamedParameterJdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override
    public PageResult<OrderReference> orders(long userId, OrderStatus status, String keyword, PageWindow window) {
        long offset = window.offset();
        long branchLimit = offset + window.size();
        var parameters = new MapSqlParameterSource("user", userId)
                .addValue("limit", window.size())
                .addValue("offset", offset)
                .addValue("branchLimit", branchLimit);
        String pattern = SqlLikePatterns.containsLower(keyword);
        boolean hasKeyword = pattern != null;
        if (hasKeyword) parameters.addValue("pattern", pattern);
        if (status != null) parameters.addValue("status", status.name());
        boolean includePasses = status == null || status == OrderStatus.FULFILLED;

        String shopStatusFilter = status == null ? "" : " AND o.status = :status";
        String shopKeywordWhere = hasKeyword ? " WHERE " + SHOP_KEYWORD_PREDICATE : "";
        String passFilter = hasKeyword ? PASS_KEYWORD_FILTER : "";
        String shop = "SELECT o.id, 'SHOP' AS kind, o.created_at FROM candidate_shop o" + shopKeywordWhere;
        String pass = "SELECT p.id, 'CONTENT_PASS' AS kind, p.created_at"
                + " FROM identity.content_access_pass_purchase p WHERE p.user_id = :user" + passFilter;
        String pagedShop = "(" + shop + " ORDER BY o.created_at DESC, o.id DESC LIMIT :branchLimit)";
        String pagedPass = "(" + pass + " ORDER BY p.created_at DESC, p.id DESC LIMIT :branchLimit)";
        String pagedCombined = includePasses ? pagedShop + " UNION ALL " + pagedPass : pagedShop;
        String countCombined = includePasses ? shop + " UNION ALL " + pass : shop;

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
                    SELECT id, kind, created_at
                    FROM matched_records
                    ORDER BY created_at DESC, kind, id DESC
                    LIMIT :limit OFFSET :offset
                )
                SELECT s.id, s.kind, p.purchase_no, p.plan_name, p.duration_days, p.payment_method,
                       p.paid_points, p.paid_amount, p.expires_at, p.expiry_known, p.created_at
                FROM selected s LEFT JOIN identity.content_access_pass_purchase p
                  ON s.kind = 'CONTENT_PASS' AND p.id = s.id AND p.user_id = :user
                ORDER BY s.created_at DESC, s.kind, s.id DESC
                """.formatted(shopStatusFilter, pagedCombined), parameters, (rs, index) -> {
            var kind = AccountOrderView.Kind.valueOf(rs.getString("kind"));
            var passOrder = kind == AccountOrderView.Kind.CONTENT_PASS ? new AccountOrderView.PassOrder(rs.getLong("id"),
                    rs.getString("purchase_no"), rs.getString("plan_name"), rs.getObject("duration_days", Integer.class),
                    rs.getString("payment_method"), rs.getObject("paid_points", Long.class), rs.getBigDecimal("paid_amount"),
                    JdbcValues.timestampInstant(rs, "expires_at"), rs.getBoolean("expiry_known"),
                    JdbcValues.timestampInstant(rs, "created_at")) : null;
            return new OrderReference(rs.getLong("id"), kind, passOrder);
        });
        long total = window.number() == 0 && rows.size() < window.size()
                ? rows.size()
                : countOrders(parameters, shopStatusFilter, countCombined);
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

    @Override
    public PageResult<WalletRecordView> wallet(long userId, String asset, PageWindow window) {
        long offset = window.offset();
        long branchLimit = offset + window.size();
        var parameters = new MapSqlParameterSource("user", userId)
                .addValue("asset", asset)
                .addValue("limit", window.size())
                .addValue("offset", offset)
                .addValue("branchLimit", branchLimit);
        boolean balance = "BALANCE".equals(asset);
        String pagedEntry = "(SELECT e.id, 'ENTRY' AS kind, e.created_at FROM ledger.wallet_entry e"
                + " WHERE e.user_id = :user AND e.asset_type = :asset"
                + " ORDER BY e.created_at DESC, e.id DESC LIMIT :branchLimit)";
        String pagedRecharge = "(SELECT r.id, 'RECHARGE' AS kind, r.created_at FROM commerce.wallet_recharge r"
                + " WHERE r.user_id = :user AND " + UNLINKED_RECHARGE
                + " ORDER BY r.created_at DESC, r.id DESC LIMIT :branchLimit)";
        String combined = balance ? pagedEntry + " UNION ALL " + pagedRecharge : pagedEntry;
        List<WalletRecordView> rows = jdbc.query("""
                WITH matched_records AS (
                    %s
                ),
                selected AS (
                    SELECT id, kind, created_at
                    FROM matched_records
                    ORDER BY created_at DESC, kind, id DESC
                    LIMIT :limit OFFSET :offset
                )
                SELECT s.id, s.kind, s.created_at, e.amount, e.balance_after, e.description,
                       COALESCE(r_direct.pay_no, r_linked.pay_no) AS pay_no,
                       COALESCE(r_direct.status, r_linked.status) AS status,
                       COALESCE(r_direct.channel, r_linked.channel) AS channel,
                       COALESCE(r_direct.amount, r_linked.amount) AS recharge_amount
                FROM selected s
                LEFT JOIN ledger.wallet_entry e ON s.kind = 'ENTRY' AND e.id = s.id AND e.user_id = :user AND e.asset_type = :asset
                LEFT JOIN commerce.wallet_recharge r_direct
                  ON :asset = 'BALANCE' AND s.kind = 'RECHARGE' AND r_direct.id = s.id AND r_direct.user_id = :user
                LEFT JOIN commerce.wallet_recharge r_linked
                  ON :asset = 'BALANCE' AND s.kind = 'ENTRY' AND e.business_type = 'WALLET_RECHARGE'
                 AND r_linked.pay_no = e.business_key AND r_linked.user_id = :user
                ORDER BY s.created_at DESC, s.kind, s.id DESC
                """.formatted(combined), parameters, (rs, index) -> {
            String payNo = rs.getString("pay_no");
            var recharge = payNo == null ? null : new WalletRecordView.Recharge(payNo, rs.getString("status"),
                    rs.getString("channel"), rs.getBigDecimal("recharge_amount"));
            return new WalletRecordView(rs.getString("kind") + ":" + rs.getLong("id"), userId, asset,
                    rs.getBigDecimal("amount"), rs.getBigDecimal("balance_after"), rs.getString("description"),
                    JdbcValues.timestampInstant(rs, "created_at"), recharge);
        });
        long total = window.number() == 0 && rows.size() < window.size()
                ? rows.size()
                : countWallet(parameters, balance);
        return PageResult.of(rows, window, total);
    }

    private long countWallet(MapSqlParameterSource parameters, boolean balance) {
        Long entryCount = jdbc.queryForObject(
                "SELECT count(*) FROM ledger.wallet_entry WHERE user_id = :user AND asset_type = :asset",
                parameters, Long.class);
        long total = entryCount == null ? 0L : entryCount;
        if (balance) {
            Long rechargeCount = jdbc.queryForObject(
                    "SELECT count(*) FROM commerce.wallet_recharge r WHERE r.user_id = :user AND " + UNLINKED_RECHARGE,
                    parameters, Long.class);
            total += rechargeCount == null ? 0L : rechargeCount;
        }
        return total;
    }
}
