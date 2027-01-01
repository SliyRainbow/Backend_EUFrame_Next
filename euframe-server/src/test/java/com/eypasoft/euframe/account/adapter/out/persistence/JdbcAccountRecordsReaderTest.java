package com.eypasoft.euframe.account.adapter.out.persistence;

import com.eypasoft.euframe.account.application.AccountOrderView;
import com.eypasoft.euframe.account.application.port.out.AccountRecordsReader;
import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.common.model.PageWindow;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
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
}
