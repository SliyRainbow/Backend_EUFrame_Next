package com.eypasoft.euframe;

import com.eypasoft.euframe.commerce.order.application.CartService;
import com.eypasoft.euframe.commerce.order.application.CheckoutService;
import com.eypasoft.euframe.common.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

class CartCheckoutConcurrencyIntegrationTest extends ApplicationHttpTestSupport {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;

    @Autowired
    CartCheckoutConcurrencyIntegrationTest(JdbcTemplate jdbc, TransactionTemplate transactions) {
        this.jdbc = jdbc;
        this.transactions = transactions;
    }

    @Test
    void concurrentAddsAccumulateAndDifferentCheckoutsConsumeTheCartOnlyOnce(
            @Autowired CartService cart, @Autowired CheckoutService checkout) throws Exception {
        long buyer = account("cart-buyer");
        long owner = account("cart-seller");
        long shop = jdbc.queryForObject("""
                INSERT INTO commerce.merchant(owner_user_id, display_name) VALUES (?, 'Cart shop') RETURNING id
                """, Long.class, owner);
        long product = jdbc.queryForObject("""
                INSERT INTO commerce.product(merchant_id,title,status,listed_at) VALUES (?,'Toy','LISTED',now()) RETURNING id
                """, Long.class, shop);
        long sku = jdbc.queryForObject("""
                INSERT INTO commerce.product_sku(product_id,display_name,price_amount,stock_quantity)
                VALUES (?,'Standard',10,6) RETURNING id
                """, Long.class, product);
        jdbc.update("""
                INSERT INTO commerce.shipping_address(user_id,receiver_name,receiver_phone,province,city,district,detail,is_default)
                VALUES (?,'Buyer','13800000000','P','C','D','Test street',true)
                """, buyer);

        var merged = overlap(() -> cart.add(buyer, sku, 1), () -> cart.add(buyer, sku, 2));
        assertThat(merged.quantity()).isEqualTo(3);
        var selection = List.of(merged.itemId());
        assertThat(cart.list(buyer)).extracting(CartService.CartItemView::itemId).containsExactly(merged.itemId());
        assertThat(checkout.quote(buyer, List.of(), selection).getFirst().totalAmount()).isEqualByComparingTo("30");

        overlap(() -> checkout.checkout(buyer, List.of(), selection, null, "first-tab", null), () -> {
            assertThatThrownBy(() -> checkout.checkout(buyer, List.of(), selection, null, "second-tab", null))
                    .isInstanceOfSatisfying(BusinessException.class, error ->
                            assertThat(error.getMessageKey()).isEqualTo("commerce.cart.item_not_found"));
            return null;
        });
        assertThat(checkout.checkout(buyer, List.of(), selection, null, "first-tab", null)).hasSize(1);
        assertThat(cart.list(buyer)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT stock_quantity FROM commerce.product_sku WHERE id=?", Integer.class, sku))
                .isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM commerce.shop_order WHERE buyer_user_id=?", Integer.class, buyer))
                .isOne();
    }

    private long account(String username) {
        return jdbc.queryForObject("""
                INSERT INTO identity.user_account(username,password,role,status,created_at,updated_at)
                VALUES (?,'fixture','USER',1,now(),now()) RETURNING id
                """, Long.class, username);
    }

    /** 在第一笔事务提交前，等到 PostgreSQL 确认另一笔请求已经进入锁等待。 */
    private <T> T overlap(Runnable first, Callable<T> second) throws Exception {
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<T> other = transactions.execute(status -> {
                first.run();
                int holder = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
                var pending = executor.submit(second);
                await().atMost(10, TimeUnit.SECONDS).until(() -> jdbc.queryForObject("""
                        SELECT EXISTS (SELECT 1 FROM pg_locks
                            WHERE NOT granted AND ? = ANY(pg_blocking_pids(pid)))
                        """, Boolean.class, holder));
                return pending;
            });
            return other.get(10, TimeUnit.SECONDS);
        }
    }
}
