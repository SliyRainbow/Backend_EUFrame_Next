package com.eypasoft.euframe.common.config;

import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.springframework.stereotype.Component;

@Component
public class HibernateSqlInspector implements StatementInspector {

    private static final ThreadLocal<Long> SQL_COUNT = ThreadLocal.withInitial(() -> 0L);

    @Override
    public String inspect(String sql) {
        if (sql != null) {
            SQL_COUNT.set(SQL_COUNT.get() + 1);
        }
        return sql;
    }

    public static Long getSqlCount() {
        return SQL_COUNT.get();
    }

    public static void reset() {
        SQL_COUNT.remove();
    }
}
