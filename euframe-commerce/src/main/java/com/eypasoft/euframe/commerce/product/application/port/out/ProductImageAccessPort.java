package com.eypasoft.euframe.commerce.product.application.port.out;

import java.util.Set;

/** 校验商品关联媒体资产的就绪状态、类型与归属，允许保留当前商品已使用的历史媒体资产。 */
public interface ProductImageAccessPort {
    void requireUsable(long actorId, Set<Long> assetIds, Set<Long> retainedAssetIds);

    /** 校验商品主图介绍视频资产处于就绪状态、类型为视频且归属当前操作人（或为当前商品沿用的既有视频）。 */
    default void requireUsableVideos(long actorId, Set<Long> assetIds, Set<Long> retainedAssetIds) {
    }
}
