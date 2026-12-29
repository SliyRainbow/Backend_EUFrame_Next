package com.eypasoft.euframe.commerce.application.port.in;

/**
 * 售后时间线某一步附带的私有凭证图片元数据。
 *
 * @param assetId  媒体资产编号
 * @param url      站内鉴权访问地址（{@code /api/v1/media/{assetId}/content}）
 * @param mimeType 图片 MIME 类型（JPEG / PNG / WebP）
 * @param byteSize 文件字节数
 * @param width    图片宽度（像素，未知时为 null）
 * @param height   图片高度（像素，未知时为 null）
 */
public record AfterSaleEvidenceView(
        long assetId,
        String url,
        String mimeType,
        long byteSize,
        Integer width,
        Integer height
) {
}
