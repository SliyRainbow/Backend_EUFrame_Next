package com.eypasoft.euframe.config;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.api.model.MediaAssetStatus;
import com.eypasoft.euframe.content.api.model.MediaKind;
import com.eypasoft.euframe.content.application.port.out.MediaAssetReader;
import com.eypasoft.euframe.system.application.port.out.SystemImageAccessPort;
import org.springframework.stereotype.Component;

import java.util.Set;

/**
 * 在装配层连接系统设置图片校验端口与媒体目录，确保管理端从媒体库选取的站点图片就绪且归属当前管理员。
 */
@Component
public class SystemImageAccessAdapter implements SystemImageAccessPort {

    private final MediaAssetReader assets;

    public SystemImageAccessAdapter(MediaAssetReader assets) {
        this.assets = assets;
    }

    @Override
    public void requireUsableImages(long actorId, Set<Long> assetIds, Set<Long> retainedAssetIds) {
        if (assetIds == null || assetIds.isEmpty()) return;
        var found = assets.findAllById(assetIds);
        for (long id : assetIds) {
            var asset = found.get(id);
            if (asset == null || asset.status() != MediaAssetStatus.READY || asset.kind() != MediaKind.IMAGE) {
                throw new BusinessException(400, "system.config.image_invalid", "所选站内图片不存在、尚未就绪或不是有效图片资源");
            }
            if (asset.ownerId() != actorId && (retainedAssetIds == null || !retainedAssetIds.contains(id))) {
                throw new BusinessException(403, "system.config.image_forbidden", "只能选用当前管理员本人媒体库中的图片资源");
            }
        }
    }
}
