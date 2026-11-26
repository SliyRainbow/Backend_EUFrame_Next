package com.eypasoft.euframe.commerce.product.adapter.out.persistence;

import com.eypasoft.euframe.commerce.product.application.port.out.ProductTransactionGuardPort;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Map;

/**
 * 基于订单行外键索引校验商品是否存在未完结交易或处理中售后。
 */
@Repository
public class JdbcProductTransactionGuardAdapter implements ProductTransactionGuardPort {

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcProductTransactionGuardAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean hasUnclosedTransactions(long productId) {
        Boolean exists = jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1
                    FROM commerce.order_line line
                    JOIN commerce.shop_order ord ON ord.id = line.order_id
                    WHERE line.product_id = :productId
                      AND (
                          ord.status IN ('PENDING_PAYMENT', 'PAID', 'SHIPPED')
                          OR EXISTS (
                              SELECT 1
                              FROM commerce.after_sale sale
                              WHERE sale.order_id = ord.id
                                AND sale.status NOT IN ('REFUNDED', 'WITHDRAWN', 'CLOSED')
                          )
                      )
                )
                """, Map.of("productId", productId), Boolean.class);
        return Boolean.TRUE.equals(exists);
    }
}
