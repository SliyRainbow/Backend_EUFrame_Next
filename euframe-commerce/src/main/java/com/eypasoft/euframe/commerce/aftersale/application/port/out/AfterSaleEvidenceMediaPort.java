package com.eypasoft.euframe.commerce.aftersale.application.port.out;

import com.eypasoft.euframe.common.exception.BusinessException;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 售后事件私有凭证图片的出站端口：校验资产所有权与私有图片规则，并按需批量读取展示元数据。
 */
public interface AfterSaleEvidenceMediaPort {

    /** 单个售后时间线事件最多附带的凭证图片数量。 */
    int MAX_EVIDENCE_PER_EVENT = 6;
    /** 单张售后凭证图片的大小上限（15 MB）。 */
    long MAX_IMAGE_BYTES = 15L * 1024 * 1024;
    /** 允许绑定为售后凭证的图片 MIME 类型。 */
    Set<String> ALLOWED_MIME_TYPES = Set.of("image/jpeg", "image/png", "image/webp");

    /**
     * 校验待绑定为售后凭证的私有图片资产：必须存在且处于 READY 状态、为非公开图片（不得为 PUBLIC_IMAGE）、
     * MIME 类型为 JPEG/PNG/WebP、大小不超过 15 MB，且全部归属当前操作人。
     */
    void requireUsablePrivateImages(long actorId, List<Long> assetIds);

    /**
     * 批量读取凭证图片元数据，供组装售后详情时间线使用。
     */
    Map<Long, EvidenceAssetMetadata> findMetadataByIds(Collection<Long> assetIds);

    /**
     * 归一化并做基本数量与正整数校验，去重同时保持提交顺序。
     */
    static List<Long> normalizeAssetIds(List<Long> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        if (raw.size() > MAX_EVIDENCE_PER_EVENT) {
            throw new BusinessException(400, "commerce.after_sale.evidence_too_many",
                    "单次最多上传 " + MAX_EVIDENCE_PER_EVENT + " 张凭证图片");
        }
        LinkedHashSet<Long> deduplicated = new LinkedHashSet<>();
        for (Long id : raw) {
            if (id == null || id <= 0) {
                throw new BusinessException(400, "commerce.after_sale.evidence_invalid", "凭证图片参数无效");
            }
            deduplicated.add(id);
        }
        return List.copyOf(deduplicated);
    }

    /** 凭证图片元数据视图。 */
    record EvidenceAssetMetadata(
            long assetId,
            String url,
            String mimeType,
            long byteSize,
            Integer width,
            Integer height
    ) {
        public static String contentUrl(long assetId) {
            return "/api/v1/media/" + assetId + "/content";
        }
    }
}
