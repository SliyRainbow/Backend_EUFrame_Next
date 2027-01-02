package com.eypasoft.euframe.account.adapter.out.persistence;

import com.eypasoft.euframe.account.application.AccountOrderView;
import com.eypasoft.euframe.account.application.WalletRecordView;
import com.eypasoft.euframe.account.application.port.out.AccountRecordsReader;
import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.common.model.PageWindow;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JdbcAccountRecordsReaderTest {

    @SuppressWarnings("unchecked")
    @Test
    void partialFirstPageShortCircuitsCountAndPushesBranchLimitsWithoutWindowCount() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        var reader = new JdbcAccountRecordsReader(jdbc);
        var row = new AccountRecordsReader.OrderReference(101L, AccountOrderView.Kind.SHOP, null);
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of(row));

        var result = reader.orders(42L, null, "artbook", new PageWindow(0, 10));

        assertThat(result.content()).containsExactly(row);
        assertThat(result.totalElements()).isEqualTo(1L);

        var sqlCaptor = ArgumentCaptor.forClass(String.class);
        var paramsCaptor = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(jdbc).query(sqlCaptor.capture(), paramsCaptor.capture(), any(RowMapper.class));
        verify(jdbc, never()).queryForObject(anyString(), any(MapSqlParameterSource.class), eq(Long.class));

        String sql = sqlCaptor.getValue();
        assertThat(sql).doesNotContain("OVER()");
        assertThat(sql).contains("o.id = ANY(ARRAY(");
        assertThat(sql).contains("o.merchant_id = ANY(ARRAY(");
        assertThat(sql).doesNotContain("OR EXISTS");
        assertThat(sql).contains("ORDER BY o.created_at DESC, o.id DESC LIMIT :branchLimit)");
        assertThat(sql).contains("UNION ALL (SELECT p.id, 'CONTENT_PASS' AS kind, p.created_at");
        assertThat(sql).contains("ORDER BY p.created_at DESC, p.id DESC LIMIT :branchLimit)");
        assertThat(paramsCaptor.getValue().getValue("limit")).isEqualTo(10);
        assertThat(paramsCaptor.getValue().getValue("offset")).isEqualTo(0L);
        assertThat(paramsCaptor.getValue().getValue("branchLimit")).isEqualTo(10L);
    }

    @SuppressWarnings("unchecked")
    @Test
    void fullFirstPageRunsUnboundedCountQuery() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        var reader = new JdbcAccountRecordsReader(jdbc);
        var rows = List.of(
                new AccountRecordsReader.OrderReference(101L, AccountOrderView.Kind.SHOP, null),
                new AccountRecordsReader.OrderReference(102L, AccountOrderView.Kind.SHOP, null)
        );
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(rows);
        when(jdbc.queryForObject(anyString(), any(MapSqlParameterSource.class), eq(Long.class)))
                .thenReturn(7L);

        var result = reader.orders(42L, OrderStatus.FULFILLED, null, new PageWindow(0, 2));

        assertThat(result.content()).hasSize(2);
        assertThat(result.totalElements()).isEqualTo(7L);

        var countSqlCaptor = ArgumentCaptor.forClass(String.class);
        verify(jdbc).queryForObject(countSqlCaptor.capture(), any(MapSqlParameterSource.class), eq(Long.class));
        assertThat(countSqlCaptor.getValue()).contains("SELECT COUNT(*) FROM matched_records");
        assertThat(countSqlCaptor.getValue()).doesNotContain("LIMIT :branchLimit");
        assertThat(countSqlCaptor.getValue()).contains("UNION ALL");
    }

    @SuppressWarnings("unchecked")
    @Test
    void subsequentPageSetsBranchLimitToOffsetPlusLimitAndOmitsPassBranchForNonFulfilledStatus() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        var reader = new JdbcAccountRecordsReader(jdbc);
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of(new AccountRecordsReader.OrderReference(201L, AccountOrderView.Kind.SHOP, null)));
        when(jdbc.queryForObject(anyString(), any(MapSqlParameterSource.class), eq(Long.class)))
                .thenReturn(11L);

        var result = reader.orders(42L, OrderStatus.PENDING_PAYMENT, null, new PageWindow(2, 5));

        assertThat(result.content()).hasSize(1);
        assertThat(result.totalElements()).isEqualTo(11L);

        var sqlCaptor = ArgumentCaptor.forClass(String.class);
        var paramsCaptor = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(jdbc).query(sqlCaptor.capture(), paramsCaptor.capture(), any(RowMapper.class));
        verify(jdbc).queryForObject(anyString(), any(MapSqlParameterSource.class), eq(Long.class));

        assertThat(sqlCaptor.getValue()).doesNotContain("UNION ALL");
        assertThat(sqlCaptor.getValue()).contains("ORDER BY o.created_at DESC, o.id DESC LIMIT :branchLimit)");
        assertThat(paramsCaptor.getValue().getValue("limit")).isEqualTo(5);
        assertThat(paramsCaptor.getValue().getValue("offset")).isEqualTo(10L);
        assertThat(paramsCaptor.getValue().getValue("branchLimit")).isEqualTo(15L);
    }

    @SuppressWarnings("unchecked")
    @Test
    void walletPartialFirstPageShortCircuitsCountAndPushesBranchLimits() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        var reader = new JdbcAccountRecordsReader(jdbc);
        var row = new WalletRecordView("ENTRY:101", 42L, "BALANCE", BigDecimal.TEN, BigDecimal.TEN,
                "Recharge", Instant.parse("2026-11-12T00:00:00Z"), null);
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of(row));

        var result = reader.wallet(42L, "BALANCE", new PageWindow(0, 10));

        assertThat(result.content()).containsExactly(row);
        assertThat(result.totalElements()).isEqualTo(1L);

        var sqlCaptor = ArgumentCaptor.forClass(String.class);
        var paramsCaptor = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(jdbc).query(sqlCaptor.capture(), paramsCaptor.capture(), any(RowMapper.class));
        verify(jdbc, never()).queryForObject(anyString(), any(MapSqlParameterSource.class), eq(Long.class));

        String sql = sqlCaptor.getValue();
        assertThat(sql).contains("(SELECT e.id, 'ENTRY' AS kind, e.created_at FROM ledger.wallet_entry e");
        assertThat(sql).contains("ORDER BY e.created_at DESC, e.id DESC LIMIT :branchLimit)");
        assertThat(sql).contains("UNION ALL (SELECT r.id, 'RECHARGE' AS kind, r.created_at FROM commerce.wallet_recharge r");
        assertThat(sql).contains("ORDER BY r.created_at DESC, r.id DESC LIMIT :branchLimit)");
        assertThat(paramsCaptor.getValue().getValue("user")).isEqualTo(42L);
        assertThat(paramsCaptor.getValue().getValue("asset")).isEqualTo("BALANCE");
        assertThat(paramsCaptor.getValue().getValue("limit")).isEqualTo(10);
        assertThat(paramsCaptor.getValue().getValue("offset")).isEqualTo(0L);
        assertThat(paramsCaptor.getValue().getValue("branchLimit")).isEqualTo(10L);
    }

    @SuppressWarnings("unchecked")
    @Test
    void walletFullFirstPageRunsUnboundedCountQueriesForBalance() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        var reader = new JdbcAccountRecordsReader(jdbc);
        var rows = List.of(
                new WalletRecordView("ENTRY:101", 42L, "BALANCE", BigDecimal.TEN, BigDecimal.TEN,
                        "Entry", Instant.parse("2026-11-12T02:00:00Z"), null),
                new WalletRecordView("RECHARGE:201", 42L, "BALANCE", null, null,
                        null, Instant.parse("2026-11-12T01:00:00Z"),
                        new WalletRecordView.Recharge("pay-201", "CREATED", "EPAY", BigDecimal.TEN))
        );
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(rows);
        when(jdbc.queryForObject(anyString(), any(MapSqlParameterSource.class), eq(Long.class)))
                .thenReturn(4L, 3L);

        var result = reader.wallet(42L, "BALANCE", new PageWindow(0, 2));

        assertThat(result.content()).hasSize(2);
        assertThat(result.totalElements()).isEqualTo(7L);

        var countSqlCaptor = ArgumentCaptor.forClass(String.class);
        verify(jdbc, times(2)).queryForObject(countSqlCaptor.capture(), any(MapSqlParameterSource.class), eq(Long.class));
        assertThat(countSqlCaptor.getAllValues()).hasSize(2);
        assertThat(countSqlCaptor.getAllValues().get(0)).contains("FROM ledger.wallet_entry");
        assertThat(countSqlCaptor.getAllValues().get(0)).doesNotContain("LIMIT :branchLimit");
        assertThat(countSqlCaptor.getAllValues().get(1)).contains("FROM commerce.wallet_recharge");
        assertThat(countSqlCaptor.getAllValues().get(1)).doesNotContain("LIMIT :branchLimit");
    }

    @SuppressWarnings("unchecked")
    @Test
    void walletSubsequentPageSetsBranchLimitToOffsetPlusLimitAndOmitsRechargeBranchForNonBalance() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        var reader = new JdbcAccountRecordsReader(jdbc);
        var row = new WalletRecordView("ENTRY:301", 42L, "POINTS", BigDecimal.ONE, BigDecimal.TEN,
                "Bonus", Instant.parse("2026-11-12T00:00:00Z"), null);
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of(row));
        when(jdbc.queryForObject(anyString(), any(MapSqlParameterSource.class), eq(Long.class)))
                .thenReturn(11L);

        var result = reader.wallet(42L, "POINTS", new PageWindow(2, 5));

        assertThat(result.content()).hasSize(1);
        assertThat(result.totalElements()).isEqualTo(11L);

        var sqlCaptor = ArgumentCaptor.forClass(String.class);
        var paramsCaptor = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(jdbc).query(sqlCaptor.capture(), paramsCaptor.capture(), any(RowMapper.class));
        verify(jdbc, times(1)).queryForObject(anyString(), any(MapSqlParameterSource.class), eq(Long.class));

        assertThat(sqlCaptor.getValue()).doesNotContain("UNION ALL");
        assertThat(sqlCaptor.getValue()).contains("ORDER BY e.created_at DESC, e.id DESC LIMIT :branchLimit)");
        assertThat(paramsCaptor.getValue().getValue("limit")).isEqualTo(5);
        assertThat(paramsCaptor.getValue().getValue("offset")).isEqualTo(10L);
        assertThat(paramsCaptor.getValue().getValue("branchLimit")).isEqualTo(15L);
    }

    @SuppressWarnings("unchecked")
    @Test
    void ordersKeywordSearchDecorrelatesShopPredicateInPageAndCountQueries() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        var reader = new JdbcAccountRecordsReader(jdbc);
        var rows = List.of(
                new AccountRecordsReader.OrderReference(101L, AccountOrderView.Kind.SHOP, null),
                new AccountRecordsReader.OrderReference(102L, AccountOrderView.Kind.SHOP, null)
        );
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(rows);
        when(jdbc.queryForObject(anyString(), any(MapSqlParameterSource.class), eq(Long.class)))
                .thenReturn(5L);

        reader.orders(42L, null, "artbook", new PageWindow(0, 2));

        var pageSqlCaptor = ArgumentCaptor.forClass(String.class);
        var countSqlCaptor = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(pageSqlCaptor.capture(), any(MapSqlParameterSource.class), any(RowMapper.class));
        verify(jdbc).queryForObject(countSqlCaptor.capture(), any(MapSqlParameterSource.class), eq(Long.class));

        for (String sql : List.of(pageSqlCaptor.getValue(), countSqlCaptor.getValue())) {
            assertThat(sql).contains("o.id = ANY(ARRAY(");
            assertThat(sql).contains("o.merchant_id = ANY(ARRAY(");
            assertThat(sql).doesNotContain("OR EXISTS");
        }
    }

    @SuppressWarnings("unchecked")
    @Test
    void walletSplitsRechargeJoinIntoTwoIndexBackedLeftJoins() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        var reader = new JdbcAccountRecordsReader(jdbc);
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of());

        reader.wallet(42L, "BALANCE", new PageWindow(0, 10));

        var sqlCaptor = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(sqlCaptor.capture(), any(MapSqlParameterSource.class), any(RowMapper.class));

        String sql = sqlCaptor.getValue();
        int rechargeJoinCount = sql.split("LEFT JOIN commerce\\.wallet_recharge", -1).length - 1;
        assertThat(rechargeJoinCount).isEqualTo(2);
        assertThat(sql).contains("LEFT JOIN commerce.wallet_recharge r_direct");
        assertThat(sql).contains("LEFT JOIN commerce.wallet_recharge r_linked");
        assertThat(sql).contains("COALESCE(r_direct.pay_no, r_linked.pay_no) AS pay_no");
        assertThat(sql).contains("COALESCE(r_direct.status, r_linked.status) AS status");
        assertThat(sql).contains("COALESCE(r_direct.channel, r_linked.channel) AS channel");
        assertThat(sql).contains("COALESCE(r_direct.amount, r_linked.amount) AS recharge_amount");
    }
}
