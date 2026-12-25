package com.eypasoft.euframe.commerce.order.application.port.out;

import com.eypasoft.euframe.commerce.order.domain.CartItem;

import java.util.List;
import java.util.Optional;

/**
 * 购物车的持久化出站端口。签名只用领域类型（对齐 product 子域的端口约定）。
 */
public interface CartPersistencePort {

    /** 串行化同一买家的购物车写入，锁随当前事务结束释放。 */
    void lockForWrite(long userId);

    /** 该买家的全部条目，按 id 排。 */
    List<CartItem> findByUser(long userId);

    List<CartItem> findByUserAndIds(long userId, List<Long> itemIds);

    Optional<CartItem> findByUserAndSku(long userId, long skuId);

    /** 新建或更新（数量合并/改写）。返回带已落库 id 的条目。 */
    CartItem save(CartItem item);

    /** 删除该买家的一批条目（结算成功后清掉已下单的）。 */
    void deleteByIds(long userId, List<Long> itemIds);
}
