package com.eypasoft.euframe.config;

import com.eypasoft.euframe.commerce.aftersale.application.port.out.AfterSaleEvidenceMediaPort;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.api.model.MediaAssetStatus;
import com.eypasoft.euframe.content.api.model.MediaKind;
import com.eypasoft.euframe.content.application.port.out.MediaAssetReader;
import com.eypasoft.euframe.content.domain.model.MediaAsset;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 在装配层连接售后私有凭证端口与媒体资产目录，不引入 commerce 与 content 间的实现依赖。 */
@Component
public class AfterSaleEvidenceMediaAdapter implements AfterSaleEvidenceMediaPort {

    private final MediaAssetReader assets;

    public AfterSaleEvidenceMediaAdapter(MediaAssetReader assets) {
        this.assets = assets;
    }

    @Override
    public void requireUsablePrivateImages(long actorId, List<Long> assetIds) {
        List<Long> normalized = AfterSaleEvidenceMediaPort.normalizeAssetIds(assetIds);
        if (normalized.isEmpty()) {
            return;
        }
        Map<Long, MediaAsset> found = assets.findAllById(normalized);
        for (long id : normalized) {
            MediaAsset asset = found.get(id);
            if (asset == null || asset.status() != MediaAssetStatus.READY) {
                throw new BusinessException(400, "commerce.after_sale.evidence_invalid", "凭证图片不存在或尚未就绪");
            }
            if (asset.ownerId() != actorId) {
                throw new BusinessException(403, "commerce.after_sale.evidence_forbidden", "凭证图片不属于当前账号");
            }
            if (asset.publiclyReadable()) {
                throw new BusinessException(400, "commerce.after_sale.evidence_must_be_private",
                        "售后凭证图片必须使用私有图片上传");
            }
            String mime = asset.mimeType() == null ? "" : asset.mimeType().trim().toLowerCase(Locale.ROOT);
            if (asset.kind() != MediaKind.IMAGE || !ALLOWED_MIME_TYPES.contains(mime)) {
                throw new BusinessException(400, "commerce.after_sale.evidence_unsupported_type",
                        "凭证图片仅支持 JPEG、PNG 或 WebP 格式");
            }
            if (asset.byteSize() > MAX_IMAGE_BYTES) {
                throw new BusinessException(400, "commerce.after_sale.evidence_too_large",
                        "单张凭证图片不能超过 15 MB");
            }
        }
    }

    @Override
    public Map<Long, EvidenceAssetMetadata> findMetadataByIds(Collection<Long> assetIds) {
        if (assetIds == null || assetIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, MediaAsset> found = assets.findAllById(assetIds);
        Map<Long, EvidenceAssetMetadata> result = new LinkedHashMap<>();
        for (MediaAsset asset : found.values()) {
            result.put(asset.id(), new EvidenceAssetMetadata(
                    asset.id(),
                    EvidenceAssetMetadata.contentUrl(asset.id()),
                    asset.mimeType(),
                    asset.byteSize(),
                    asset.width(),
                    asset.height()));
        }
        return result;
    }
}
