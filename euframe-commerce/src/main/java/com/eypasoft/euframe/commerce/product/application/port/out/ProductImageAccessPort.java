package com.eypasoft.euframe.commerce.product.application.port.out;

import java.util.Set;

/** 校验详情插图的就绪状态与归属，允许保留当前商品已使用的历史图片。 */
public interface ProductImageAccessPort {
    void requireUsable(long actorId, Set<Long> assetIds, Set<Long> retainedAssetIds);
}
