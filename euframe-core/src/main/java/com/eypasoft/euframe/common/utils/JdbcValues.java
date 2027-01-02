package com.eypasoft.euframe.common.utils;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

/**
 * JDBC {@link ResultSet} 常用可空标量与时间字段读取工具。
 */
public final class JdbcValues {
    private JdbcValues() {
    }

    /**
     * 读取可空 {@code BIGINT} 列；当列值为 SQL {@code NULL} 时返回 {@code null}。
     */
    public static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    /**
     * 读取可空 {@code INTEGER} 列；当列值为 SQL {@code NULL} 时返回 {@code null}。
     */
    public static Integer nullableInt(ResultSet rs, String column) throws SQLException {
        int value = rs.getInt(column);
        return rs.wasNull() ? null : value;
    }

    /**
     * 通过 {@link OffsetDateTime} 读取可空时间戳列并转换为 {@link Instant}。
     */
    public static Instant offsetInstant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    /**
     * 通过 {@link Timestamp} 读取可空时间戳列并转换为 {@link Instant}。
     */
    public static Instant timestampInstant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    /**
     * 将可空 {@link Instant} 转换为 UTC {@link OffsetDateTime}；输入为 {@code null} 时返回 {@code null}。
     */
    public static OffsetDateTime utcOffset(Instant value) {
        return value == null ? null : OffsetDateTime.ofInstant(value, ZoneOffset.UTC);
    }
}
