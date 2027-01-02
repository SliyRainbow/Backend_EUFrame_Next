package com.eypasoft.euframe.common.utils;

import org.junit.jupiter.api.Test;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** {@link JdbcValues} 单元测试。 */
class JdbcValuesTest {

    @Test
    void nullableLongReturnsValueWhenNotNull() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getLong("asset_id")).thenReturn(42L);
        when(rs.wasNull()).thenReturn(false);

        assertEquals(42L, JdbcValues.nullableLong(rs, "asset_id"));
        verify(rs).getLong("asset_id");
        verify(rs).wasNull();
    }

    @Test
    void nullableLongReturnsZeroWhenNotSqlNull() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getLong("asset_id")).thenReturn(0L);
        when(rs.wasNull()).thenReturn(false);

        assertEquals(0L, JdbcValues.nullableLong(rs, "asset_id"));
    }

    @Test
    void nullableLongReturnsNullWhenSqlNull() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getLong("asset_id")).thenReturn(0L);
        when(rs.wasNull()).thenReturn(true);

        assertNull(JdbcValues.nullableLong(rs, "asset_id"));
        verify(rs).getLong("asset_id");
        verify(rs).wasNull();
    }

    @Test
    void nullableIntReturnsValueWhenNotNull() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getInt("width")).thenReturn(1920);
        when(rs.wasNull()).thenReturn(false);

        assertEquals(1920, JdbcValues.nullableInt(rs, "width"));
        verify(rs).getInt("width");
        verify(rs).wasNull();
    }

    @Test
    void nullableIntReturnsZeroWhenNotSqlNull() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getInt("width")).thenReturn(0);
        when(rs.wasNull()).thenReturn(false);

        assertEquals(0, JdbcValues.nullableInt(rs, "width"));
    }

    @Test
    void nullableIntReturnsNullWhenSqlNull() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getInt("width")).thenReturn(0);
        when(rs.wasNull()).thenReturn(true);

        assertNull(JdbcValues.nullableInt(rs, "width"));
        verify(rs).getInt("width");
        verify(rs).wasNull();
    }

    @Test
    void offsetInstantReturnsInstantWhenNotNull() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        OffsetDateTime offsetDateTime = OffsetDateTime.of(2026, 4, 15, 12, 30, 0, 0, ZoneOffset.ofHours(8));
        when(rs.getObject("published_at", OffsetDateTime.class)).thenReturn(offsetDateTime);

        assertEquals(Instant.parse("2026-04-15T04:30:00Z"), JdbcValues.offsetInstant(rs, "published_at"));
        verify(rs).getObject("published_at", OffsetDateTime.class);
    }

    @Test
    void offsetInstantReturnsNullWhenNull() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("published_at", OffsetDateTime.class)).thenReturn(null);

        assertNull(JdbcValues.offsetInstant(rs, "published_at"));
        verify(rs).getObject("published_at", OffsetDateTime.class);
    }

    @Test
    void timestampInstantReturnsInstantWhenNotNull() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        Instant expected = Instant.parse("2026-04-15T04:30:00Z");
        when(rs.getTimestamp("created_at")).thenReturn(Timestamp.from(expected));

        assertEquals(expected, JdbcValues.timestampInstant(rs, "created_at"));
        verify(rs).getTimestamp("created_at");
    }

    @Test
    void timestampInstantReturnsNullWhenNull() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getTimestamp("created_at")).thenReturn(null);

        assertNull(JdbcValues.timestampInstant(rs, "created_at"));
        verify(rs).getTimestamp("created_at");
    }

    @Test
    void utcOffsetReturnsUtcOffsetDateTimeWhenNotNull() {
        Instant instant = Instant.parse("2026-04-15T04:30:00.123456Z");
        OffsetDateTime result = JdbcValues.utcOffset(instant);

        assertEquals(OffsetDateTime.ofInstant(instant, ZoneOffset.UTC), result);
        assertEquals(ZoneOffset.UTC, result.getOffset());
    }

    @Test
    void utcOffsetReturnsNullWhenNull() {
        assertNull(JdbcValues.utcOffset(null));
    }
}
