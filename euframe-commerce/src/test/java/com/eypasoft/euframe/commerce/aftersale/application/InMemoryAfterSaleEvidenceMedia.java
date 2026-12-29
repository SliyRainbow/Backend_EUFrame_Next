package com.eypasoft.euframe.commerce.aftersale.application;

import com.eypasoft.euframe.commerce.aftersale.application.port.out.AfterSaleEvidenceMediaPort;
import com.eypasoft.euframe.common.exception.BusinessException;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 售后私有凭证媒体端口的内存替身，复刻所有权、私有性、MIME、大小与就绪校验。 */
final class InMemoryAfterSaleEvidenceMedia implements AfterSaleEvidenceMediaPort {

    record StoredAsset(long id, long ownerId, boolean ready, boolean publiclyReadable, boolean image,
                       String mimeType, long byteSize, Integer width, Integer height) { }

    private final Map<Long, StoredAsset> assets = new LinkedHashMap<>();

    void registerPrivateImage(long id, long ownerId, String mimeType, long byteSize, Integer width, Integer height) {
        assets.put(id, new StoredAsset(id, ownerId, true, false, true, mimeType, byteSize, width, height));
    }

    void register(StoredAsset asset) {
        assets.put(asset.id(), asset);
    }

    @Override
    public void requireUsablePrivateImages(long actorId, List<Long> assetIds) {
        List<Long> normalized = AfterSaleEvidenceMediaPort.normalizeAssetIds(assetIds);
        for (long id : normalized) {
            StoredAsset asset = assets.get(id);
            if (asset == null || !asset.ready()) {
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
            if (!asset.image() || !ALLOWED_MIME_TYPES.contains(mime)) {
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
        Map<Long, EvidenceAssetMetadata> result = new LinkedHashMap<>();
        for (long id : assetIds) {
            StoredAsset asset = assets.get(id);
            if (asset != null) {
                result.put(id, new EvidenceAssetMetadata(
                        asset.id(),
                        EvidenceAssetMetadata.contentUrl(asset.id()),
                        asset.mimeType(),
                        asset.byteSize(),
                        asset.width(),
                        asset.height()));
            }
        }
        return result;
    }
}
