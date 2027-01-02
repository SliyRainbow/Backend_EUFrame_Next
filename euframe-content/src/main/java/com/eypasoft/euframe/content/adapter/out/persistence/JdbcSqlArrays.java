package com.eypasoft.euframe.content.adapter.out.persistence;

import org.springframework.jdbc.core.DisposableSqlTypeValue;
import org.springframework.jdbc.core.SqlTypeValue;

import java.sql.Array;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Spring JDBC 参数绑定辅助：把 {@code Long[]} 或 {@code Collection<Long>} 绑定为 PostgreSQL {@code bigint[]}，
 * 并在语句执行结束后释放创建的 {@link Array} 资源。
 */
final class JdbcSqlArrays {

    private static final String BIGINT_TYPE_NAME = "bigint";

    private JdbcSqlArrays() {
    }

    static SqlTypeValue bigintArray(Long[] values) {
        return new DisposableSqlTypeValue() {
            private final List<Array> createdArrays = new ArrayList<>(1);

            @Override
            public void setTypeValue(PreparedStatement ps, int paramIndex, int sqlType, String typeName) throws SQLException {
                if (values == null) {
                    ps.setNull(paramIndex, Types.ARRAY);
                    return;
                }
                Array array = ps.getConnection().createArrayOf(BIGINT_TYPE_NAME, values);
                if (array != null) {
                    createdArrays.add(array);
                }
                ps.setArray(paramIndex, array);
            }

            @Override
            public void cleanup() {
                for (Array array : createdArrays) {
                    try {
                        array.free();
                    } catch (SQLException ignored) {
                        // Best-effort cleanup after statement execution.
                    }
                }
                createdArrays.clear();
            }
        };
    }

    static SqlTypeValue bigintArray(Collection<Long> values) {
        return bigintArray(values == null ? null : values.toArray(Long[]::new));
    }
}
