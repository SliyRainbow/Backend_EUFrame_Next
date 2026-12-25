package com.eypasoft.euframe.commerce.product.application.port.out;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;

import java.util.Collection;
import java.util.Set;

/**
 * 商品收藏（心愿单）的持久化出站端口。
 *
 * <p>收藏只有「有」与「没有」两态，没有可变状态，所以这里没有聚合也没有领域对象——
 * 为一张两列的连接表造一个充血模型，只会多一层什么也不校验的转换。</p>
 */
public interface ProductFavoritePersistencePort {

    /**
     * 收藏。已收藏时返回 {@code false} 而不是报错——重复点心形是常见操作，
     * 让它幂等比让它 409 更贴近用户的预期。
     */
    boolean add(long userId, long productId);

    /** 取消收藏。原本就没收藏时返回 {@code false}。 */
    boolean remove(long userId, long productId);

    /** 我收藏的商品 id，新收藏的在前。 */
    PageResult<Long> findProductIdsByUser(long userId, PageWindow window);

    /** 我收藏了多少件商品。 */
    long countByUser(long userId);

    /**
     * 这一批商品里，我收藏了哪些。
     *
     * <p>收 {@code Collection} 而不是逐件问：店面一页二十件商品，逐件查就是二十次往返。</p>
     */
    Set<Long> findFavoritedProductIds(long userId, Collection<Long> productIds);
}
