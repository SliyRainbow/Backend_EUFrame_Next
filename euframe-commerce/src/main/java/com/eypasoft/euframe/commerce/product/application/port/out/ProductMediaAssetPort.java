package com.eypasoft.euframe.commerce.product.application.port.out;

import java.util.Set;

/**
 * 维护商品主图、图册与规格图所关联的站内媒体资产记录。
 */
public interface ProductMediaAssetPort {

    /**
     * 以整体替换语义更新指定商品引用的媒体资产集合。
     *
     * @param productId 商品标识
     * @param assetIds  当前商品有效引用的媒体资产标识集合
     */
    void replace(long productId, Set<Long> assetIds);
}
