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
        if (assetIds.isEmpty()) return;
        var found = assets.findAllById(assetIds);
        for (long id : assetIds) {
            var asset = found.get(id);
            if (asset == null || asset.status() != MediaAssetStatus.READY || asset.kind() != MediaKind.IMAGE) {
                throw new BusinessException(400, "commerce.product.description_image_invalid", "商品详情图片不存在或尚未就绪");
            }
            if (asset.ownerId() != actorId && !retainedAssetIds.contains(id)) {
                throw new BusinessException(403, "commerce.product.description_image_forbidden", "商品详情图片不属于当前账号");
            }
        }
    }
}
