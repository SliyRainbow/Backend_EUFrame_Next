package com.eypasoft.euframe.system.application.port.out;

import java.util.Set;

/**
 * 校验系统设置引用的站内媒体资产（{@code /api/v1/media/{id}/content}）是否存在、就绪且归属当前操作管理员（或为库中已保存的沿用资产）。
 */
@FunctionalInterface
public interface SystemImageAccessPort {

    void requireUsableImages(long actorId, Set<Long> assetIds, Set<Long> retainedAssetIds);

    static SystemImageAccessPort noop() {
        return (actorId, assetIds, retainedAssetIds) -> { };
    }
}
