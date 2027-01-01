package com.eypasoft.euframe.commerce.payment.adapter.out.persistence;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.utils.JdbcValues;
import com.eypasoft.euframe.commerce.payment.application.port.out.WalletRechargeHistoryPort;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import java.util.Map;

@Component
class JdbcWalletRechargeHistoryAdapter implements WalletRechargeHistoryPort {
    private final NamedParameterJdbcTemplate jdbc;

    JdbcWalletRechargeHistoryAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public PageResult<Recharge> findByUser(long userId, PageWindow window) {
        var params = Map.of("user", userId, "limit", window.size(), "offset", window.offset());
        long total = jdbc.queryForObject("SELECT count(*) FROM commerce.wallet_recharge WHERE user_id=:user", params, Long.class);
        var rows = jdbc.query("""
                SELECT id,pay_no,status,amount,channel,created_at,paid_at FROM commerce.wallet_recharge
                WHERE user_id=:user ORDER BY created_at DESC,id DESC LIMIT :limit OFFSET :offset
                """, params, (rs, index) -> new Recharge(rs.getLong("id"), rs.getString("pay_no"), rs.getString("status"),
                rs.getBigDecimal("amount"), rs.getString("channel"), JdbcValues.timestampInstant(rs, "created_at"),
                JdbcValues.timestampInstant(rs, "paid_at")));
        return PageResult.of(rows, window, total);
    }
}
