package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.utils.ImageMetadataInspector;
import com.eypasoft.euframe.content.application.port.out.MediaUploadSessionPort;
import com.eypasoft.euframe.content.application.support.MediaContentInspector;
import com.eypasoft.euframe.content.application.support.MediaDurationProbe;
import com.eypasoft.euframe.content.domain.model.MediaKind;
import com.eypasoft.euframe.objectstorage.ObjectReadRange;
import com.eypasoft.euframe.objectstorage.ObjectStorageProvider;
import com.eypasoft.euframe.objectstorage.StorageCapability;
import com.eypasoft.euframe.objectstorage.ObjectStat;
import com.eypasoft.euframe.objectstorage.StorageObjectRef;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.SequenceInputStream;
import java.util.Map;
import java.util.Optional;

/** 上传媒体对象内容校验与元数据提取器，独立于异步调度机制与底层对象存储协议。 */
@Component
public class UploadedMediaInspector {
    private static final Logger log = LoggerFactory.getLogger(UploadedMediaInspector.class);
    /** 站内图片单边像素上限（12000 px）与总像素上限（4000 万像素）。 */
    static final int SITE_IMAGE_MAX_DIMENSION = 12_000;
    static final long SITE_IMAGE_MAX_PIXELS = 40_000_000L;
    /** 图片尺寸探测最大前缀字节数（4 MiB，覆盖 PNG/GIF/WebP 头部及含 EXIF/ICC 段的 JPEG 头部）。 */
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
            byte[] capturedPrefix = null;
            boolean probeAudioVideo = isAudioOrVideo(session.mediaKind());
            try (InputStream content = provider.openObjectForInspection(object)) {
                if (session.purpose().siteImage()) {
                    byte[] prefix = content.readNBytes((int) Math.min(session.expectedSize(), DIMENSION_PROBE_BYTES));
                    inspection = MediaContentInspector.inspect(
                            new SequenceInputStream(new ByteArrayInputStream(prefix), content),
                            session.expectedSize(), session.expectedMimeType());
                    dimensions = siteImageDimensions(prefix, inspection.mimeType());
                } else if (probeAudioVideo) {
                    capturedPrefix = content.readNBytes((int) Math.min(session.expectedSize(), MediaContentInspector.SAMPLE_LIMIT));
                    inspection = MediaContentInspector.inspect(
                            new SequenceInputStream(new ByteArrayInputStream(capturedPrefix), content),
                            session.expectedSize(), session.expectedMimeType());
                } else {
                    inspection = MediaContentInspector.inspect(content, session.expectedSize(), session.expectedMimeType());
                }
            }
            if (!MediaUploadCategories.supportsMimeType(session.mediaKind(), inspection.mimeType())) {
                throw new BusinessException("文件真实格式与声明的媒体类型不一致");
            }
            Long durationMs = probeAudioVideo
                    ? probeDuration(provider, object, null, inspection.byteSize(), capturedPrefix, inspection.mimeType())
                    : null;
            return new MediaUploadSessionPort.StoredMediaObject(
                    object.providerObjectId(), inspection.mimeType(), inspection.byteSize(), inspection.sha256(),
                    dimensions == null ? null : dimensions.width(), dimensions == null ? null : dimensions.height(),
                    durationMs, Map.of(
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
        Long durationMs = isAudioOrVideo(session.mediaKind())
                ? probeDuration(provider, object, stat, stat.byteSize(), prefix, inspection.mimeType())
                : null;
        return Optional.of(new MediaUploadSessionPort.StoredMediaObject(
                object.providerObjectId(), inspection.mimeType(), stat.byteSize(), inspection.sha256(),
                dimensions == null ? null : dimensions.width(), dimensions == null ? null : dimensions.height(), durationMs,
                Map.of("inspection", "provider-metadata-prefix-v1", "uploadStrategy", session.uploadStrategy().name(),
                        "providerEtag", stat.etag() == null ? "" : stat.etag(), "inspectedBytes", prefix.length,
                        "sha256Verification", inspection.sha256() == null ? "NOT_COMPUTED" : "FULL_OBJECT")));
    }

    private static boolean isAudioOrVideo(MediaKind kind) {
        return kind == MediaKind.VIDEO || kind == MediaKind.AUDIO;
    }

    /**
     * 通过已读前缀与有界 Range 探测音视频时长；探测失败仅记录调试日志并优雅降级为 {@code null}，不阻塞上传入库。
     */
    private static Long probeDuration(
            ObjectStorageProvider provider,
            StorageObjectRef object,
            ObjectStat knownStat,
            long byteSize,
            byte[] prefix,
            String mimeType
    ) {
        try {
            MediaDurationProbe.RangeReader rangeReader = null;
            if (provider.describe().supports(StorageCapability.RANGE_READ)) {
                ObjectStat stat = knownStat != null ? knownStat : provider.headObject(object).orElse(null);
                if (stat != null && stat.byteSize() == byteSize) {
                    rangeReader = (offset, length) -> readBoundedRange(provider, object, stat, offset, length);
                }
            }
            return MediaDurationProbe.probe(mimeType, byteSize, prefix, rangeReader);
        } catch (IOException | RuntimeException failure) {
            log.debug("Unable to probe media duration for {} ({}): {}", object.storageKey(), mimeType, failure.getMessage());
            return null;
        }
    }

    private static byte[] readBoundedRange(
            ObjectStorageProvider provider,
            StorageObjectRef object,
            ObjectStat stat,
            long offset,
            int length
    ) throws IOException {
        ObjectReadRange range = new ObjectReadRange(offset, length, stat);
        try (InputStream stream = provider.openObjectRange(object, range)) {
            byte[] bytes = stream.readNBytes(length);
            return bytes.length == length ? bytes : null;
        }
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
