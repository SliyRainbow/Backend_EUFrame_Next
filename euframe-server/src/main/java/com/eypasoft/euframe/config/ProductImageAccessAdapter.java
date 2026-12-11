package com.eypasoft.euframe.config;

import com.eypasoft.euframe.commerce.product.application.port.out.ProductImageAccessPort;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.port.out.MediaAssetReader;
import com.eypasoft.euframe.content.domain.model.MediaAssetStatus;
import com.eypasoft.euframe.content.domain.model.MediaKind;
import org.springframework.stereotype.Component;

import java.util.Set;

/** 在装配层连接商城图片校验端口与媒体目录，不引入业务模块间的实现依赖。 */
@Component
public class ProductImageAccessAdapter implements ProductImageAccessPort {
    private final MediaAssetReader assets;

    public ProductImageAccessAdapter(MediaAssetReader assets) { this.assets = assets; }

    @Override
    public void requireUsable(long actorId, Set<Long> assetIds, Set<Long> retainedAssetIds) {
        requireAssetsOfKind(
                actorId,
                assetIds,
                retainedAssetIds,
                MediaKind.IMAGE,
                "commerce.product.description_image_invalid",
                "商品详情图片不存在或尚未就绪",
                "commerce.product.description_image_forbidden",
                "商品详情图片不属于当前账号");
    }

    @Override
    public void requireUsableVideos(long actorId, Set<Long> assetIds, Set<Long> retainedAssetIds) {
        requireAssetsOfKind(
                actorId,
                assetIds,
                retainedAssetIds,
                MediaKind.VIDEO,
                "commerce.product.video_invalid",
                "商品介绍视频不存在或尚未就绪",
                "commerce.product.video_forbidden",
                "商品介绍视频不属于当前账号");
    }

    private void requireAssetsOfKind(long actorId,
                                     Set<Long> assetIds,
                                     Set<Long> retainedAssetIds,
                                     MediaKind expectedKind,
                                     String invalidCode,
                                     String invalidMessage,
                                     String forbiddenCode,
                                     String forbiddenMessage) {
        if (assetIds.isEmpty()) return;
        var found = assets.findAllById(assetIds);
        for (long id : assetIds) {
            var asset = found.get(id);
            if (asset == null || asset.status() != MediaAssetStatus.READY || asset.kind() != expectedKind) {
                throw new BusinessException(400, invalidCode, invalidMessage);
            }
            if (asset.ownerId() != actorId && !retainedAssetIds.contains(id)) {
                throw new BusinessException(403, forbiddenCode, forbiddenMessage);
            }
        }
    }
}
