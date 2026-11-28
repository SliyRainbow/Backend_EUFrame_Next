package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.utils.ImageMetadataInspector;
import com.eypasoft.euframe.content.application.port.out.MediaUploadSessionPort;
import com.eypasoft.euframe.content.application.support.MediaContentInspector;
import com.eypasoft.euframe.objectstorage.ObjectStorageProvider;
import com.eypasoft.euframe.objectstorage.StorageCapability;
import com.eypasoft.euframe.objectstorage.ObjectStat;
import com.eypasoft.euframe.objectstorage.StorageObjectRef;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.SequenceInputStream;
import java.util.Map;
import java.util.Optional;

/** Content validation is independent of work scheduling and provider protocols. */
@Component
public class UploadedMediaInspector {
    /** 站内小图的尺寸上限（与原来的站内图片上传口一致）：单边 12000 像素、总共 4000 万像素。 */
    static final int SITE_IMAGE_MAX_DIMENSION = 12_000;
    static final long SITE_IMAGE_MAX_PIXELS = 40_000_000L;
    /** 宽高都在文件头里：PNG/GIF/WebP 在前几十字节，JPEG 在 EXIF、ICC 等前置段之后，读前 4 MB 足够。 */
    private static final int DIMENSION_PROBE_BYTES = 4 * 1024 * 1024;
    public static final long MAX_REMOTE_TEXT_BYTES = 4 * 1024 * 1024;

    public MediaUploadSessionPort.StoredMediaObject inspect(
            ObjectStorageProvider provider,
            MediaUploadSessionPort.SessionView session,
            StorageObjectRef object
    ) {
        try {
            if (!provider.describe().supports(StorageCapability.LOCAL_BYTES)) {
                if (!provider.describe().supports(StorageCapability.BOUNDED_PREFIX_READ)) {
                    throw new BusinessException(503, "storage.bounded_inspection_required", "存储适配器未提供有限范围校验");
                }
                return inspectMetadata(provider, session, object)
                        .orElseThrow(() -> new BusinessException(503, "storage.bounded_inspection_required", "存储未提供范围样本，已保留重试任务"));
            }
            if (!MediaContentInspector.requiresCompleteContent(session.expectedMimeType())) {
                Optional<MediaUploadSessionPort.StoredMediaObject> inspected = inspectMetadata(provider, session, object);
                if (inspected.isPresent()) return inspected.get();
            }
            MediaContentInspector.Inspection inspection;
            ImageMetadataInspector.Dimensions dimensions = null;
            try (InputStream content = provider.openObjectForInspection(object)) {
                if (session.purpose().siteImage()) {
                    byte[] prefix = content.readNBytes((int) Math.min(session.expectedSize(), DIMENSION_PROBE_BYTES));
                    inspection = MediaContentInspector.inspect(
                            new SequenceInputStream(new ByteArrayInputStream(prefix), content),
                            session.expectedSize(), session.expectedMimeType());
                    dimensions = siteImageDimensions(prefix, inspection.mimeType());
                } else {
                    inspection = MediaContentInspector.inspect(content, session.expectedSize(), session.expectedMimeType());
                }
            }
            if (!MediaUploadCategories.supportsMimeType(session.mediaKind(), inspection.mimeType())) {
                throw new BusinessException("文件真实格式与声明的媒体类型不一致");
            }
            return new MediaUploadSessionPort.StoredMediaObject(
                    object.providerObjectId(), inspection.mimeType(), inspection.byteSize(), inspection.sha256(),
                    dimensions == null ? null : dimensions.width(), dimensions == null ? null : dimensions.height(),
                    null, Map.of(
                    "inspection", "provider-stream-signature-v1",
                    "uploadStrategy", session.uploadStrategy().name(),
                    "inspectedBytes", inspection.byteSize(),
                    "sha256Verification", "FULL_OBJECT"
            ));
        } catch (IOException exception) {
            throw new IllegalStateException("媒体对象检查失败", exception);
        }
    }

    private Optional<MediaUploadSessionPort.StoredMediaObject> inspectMetadata(
            ObjectStorageProvider provider, MediaUploadSessionPort.SessionView session, StorageObjectRef object
    ) throws IOException {
        ObjectStat stat = provider.headObject(object)
                .orElseThrow(() -> new IllegalStateException("Uploaded object is missing during metadata inspection"));
        if (stat.byteSize() != session.expectedSize()) {
            throw new BusinessException("Uploaded content size does not match the declared session size");
        }
        boolean text = MediaContentInspector.requiresCompleteContent(session.expectedMimeType());
        if (text && session.expectedSize() > MAX_REMOTE_TEXT_BYTES) throw new BusinessException(400, "upload.text_too_large", "文本附件最多 4 MiB");
        int limit = session.purpose().siteImage() || text ? DIMENSION_PROBE_BYTES : MediaContentInspector.SAMPLE_LIMIT;
        Optional<byte[]> sample = provider.readObjectPrefix(object, stat, limit);
        if (sample.isEmpty()) return Optional.empty();
        byte[] prefix = sample.get();
        if (prefix.length != Math.min(stat.byteSize(), limit)) {
            throw new IllegalStateException("Object storage returned an incomplete inspection prefix");
        }
        MediaContentInspector.Inspection inspection = text
                ? MediaContentInspector.inspect(new ByteArrayInputStream(prefix), stat.byteSize(), session.expectedMimeType())
                : MediaContentInspector.inspectPrefix(prefix, stat.byteSize(), session.expectedMimeType());
        if (!MediaUploadCategories.supportsMimeType(session.mediaKind(), inspection.mimeType())) {
            throw new BusinessException("文件真实格式与声明的媒体类型不一致");
        }
        ImageMetadataInspector.Dimensions dimensions = session.purpose().siteImage()
                ? siteImageDimensions(prefix, inspection.mimeType()) : null;
        return Optional.of(new MediaUploadSessionPort.StoredMediaObject(
                object.providerObjectId(), inspection.mimeType(), stat.byteSize(), inspection.sha256(),
                dimensions == null ? null : dimensions.width(), dimensions == null ? null : dimensions.height(), null,
                Map.of("inspection", "provider-metadata-prefix-v1", "uploadStrategy", session.uploadStrategy().name(),
                        "providerEtag", stat.etag() == null ? "" : stat.etag(), "inspectedBytes", prefix.length,
                        "sha256Verification", inspection.sha256() == null ? "NOT_COMPUTED" : "FULL_OBJECT")));
    }

    private static ImageMetadataInspector.Dimensions siteImageDimensions(byte[] head, String mimeType) {
        ImageMetadataInspector.Dimensions dimensions = ImageMetadataInspector.dimensions(head, extensionOf(mimeType));
        if (dimensions == null) throw new BusinessException("无法识别图片尺寸");
        if (dimensions.width() > SITE_IMAGE_MAX_DIMENSION || dimensions.height() > SITE_IMAGE_MAX_DIMENSION
                || dimensions.pixels() > SITE_IMAGE_MAX_PIXELS) {
            throw new BusinessException("图片尺寸过大");
        }
        return dimensions;
    }

    private static String extensionOf(String mimeType) {
        return switch (mimeType) {
            case "image/png" -> "png";
            case "image/gif" -> "gif";
            case "image/jpeg" -> "jpg";
            case "image/webp" -> "webp";
            default -> "";
        };
    }
}
