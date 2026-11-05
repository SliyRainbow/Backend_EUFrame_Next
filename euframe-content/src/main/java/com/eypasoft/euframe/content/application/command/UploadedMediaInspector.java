package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.utils.ImageMetadataInspector;
import com.eypasoft.euframe.content.application.port.out.MediaMalwareScanner;
import com.eypasoft.euframe.content.application.port.out.MediaUploadSessionPort;
import com.eypasoft.euframe.content.application.support.MediaContentInspector;
import com.eypasoft.euframe.objectstorage.ObjectStorageProvider;
import com.eypasoft.euframe.objectstorage.ObjectStat;
import com.eypasoft.euframe.objectstorage.StorageObjectRef;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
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
    private final MediaMalwareScanner malwareScanner;
    private final Path inspectionRoot;
    private final boolean metadataInspection;

    public UploadedMediaInspector(MediaMalwareScanner scanner, String root) {
        this(scanner, root, "full");
    }

    @Autowired
    public UploadedMediaInspector(MediaMalwareScanner scanner,
            @Value("${app.content.media-upload.inspection-temp-path:${java.io.tmpdir}/euframe-media-inspection}") String root,
            @Value("${app.content.media-upload.inspection-mode:full}") String mode) {
        if (!"full".equals(mode) && !"metadata".equals(mode)) {
            throw new IllegalArgumentException("Media inspection mode must be full or metadata");
        }
        this.metadataInspection = "metadata".equals(mode);
        if (metadataInspection && scanner.requiresFullContent()) {
            throw new IllegalArgumentException("Metadata inspection requires full-content malware scanning to be disabled");
        }
        this.malwareScanner = scanner;
        this.inspectionRoot = Path.of(root).toAbsolutePath().normalize();
    }
    public MediaUploadSessionPort.StoredMediaObject inspect(
            ObjectStorageProvider provider,
            MediaUploadSessionPort.SessionView session,
            StorageObjectRef object
    ) {
        Path temporary = null;
        try {
            if (metadataInspection && !MediaContentInspector.requiresCompleteContent(session.expectedMimeType())) {
                Optional<MediaUploadSessionPort.StoredMediaObject> inspected = inspectMetadata(provider, session, object);
                if (inspected.isPresent()) return inspected.get();
            }
            Files.createDirectories(inspectionRoot);
            temporary = Files.createTempFile(inspectionRoot, "media-", ".inspect");
            MediaContentInspector.Inspection inspection;
            try (InputStream content = provider.openObjectForInspection(object)) {
                inspection = MediaContentInspector.inspectToFile(
                        content, temporary, session.expectedSize(), session.expectedMimeType());
            }
            if (!MediaUploadCategories.supportsMimeType(session.mediaKind(), inspection.mimeType())) {
                throw new BusinessException("文件真实格式与声明的媒体类型不一致");
            }
            MediaMalwareScanner.ScanResult scan;
            try (InputStream content = Files.newInputStream(temporary)) {
                scan = malwareScanner.scan(content, new MediaMalwareScanner.ScanRequest(
                        session.storageKey(), inspection.mimeType(), inspection.byteSize(), inspection.sha256()));
            }
            ImageMetadataInspector.Dimensions dimensions = session.purpose().siteImage()
                    ? siteImageDimensions(temporary, inspection.mimeType()) : null;
            return new MediaUploadSessionPort.StoredMediaObject(
                    object.providerObjectId(), inspection.mimeType(), inspection.byteSize(), inspection.sha256(),
                    dimensions == null ? null : dimensions.width(), dimensions == null ? null : dimensions.height(),
                    null, Map.of(
                    "inspection", "provider-stream-signature-v1",
                    "uploadStrategy", session.uploadStrategy().name(),
                    "malwareScanEngine", scan.engine(),
                    "malwareScanStatus", scan.status()
            ));
        } catch (IOException exception) {
            throw new IllegalStateException("媒体对象检查失败", exception);
        } finally {
            if (temporary != null) MediaContentInspector.deleteQuietly(temporary);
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
        int limit = session.purpose().siteImage() ? DIMENSION_PROBE_BYTES : MediaContentInspector.SAMPLE_LIMIT;
        Optional<byte[]> sample = provider.readObjectPrefix(object, stat, limit);
        if (sample.isEmpty()) return Optional.empty();
        byte[] prefix = sample.get();
        if (prefix.length != Math.min(stat.byteSize(), limit)) {
            throw new IllegalStateException("Object storage returned an incomplete inspection prefix");
        }
        MediaContentInspector.Inspection inspection = MediaContentInspector.inspectPrefix(
                prefix, stat.byteSize(), session.expectedMimeType());
        if (!MediaUploadCategories.supportsMimeType(session.mediaKind(), inspection.mimeType())) {
            throw new BusinessException("文件真实格式与声明的媒体类型不一致");
        }
        ImageMetadataInspector.Dimensions dimensions = session.purpose().siteImage()
                ? siteImageDimensions(prefix, inspection.mimeType()) : null;
        MediaMalwareScanner.ScanResult scan = malwareScanner.scan(InputStream.nullInputStream(),
                new MediaMalwareScanner.ScanRequest(session.storageKey(), inspection.mimeType(), stat.byteSize(), inspection.sha256()));
        return Optional.of(new MediaUploadSessionPort.StoredMediaObject(
                object.providerObjectId(), inspection.mimeType(), stat.byteSize(), inspection.sha256(),
                dimensions == null ? null : dimensions.width(), dimensions == null ? null : dimensions.height(), null,
                Map.of("inspection", "provider-metadata-prefix-v1", "uploadStrategy", session.uploadStrategy().name(),
                        "malwareScanEngine", scan.engine(), "malwareScanStatus", scan.status(),
                        "providerEtag", stat.etag() == null ? "" : stat.etag(), "inspectedBytes", prefix.length,
                        "sha256Verification", inspection.sha256() == null ? "NOT_COMPUTED" : "FULL_OBJECT")));
    }

    /** 站内小图要读得出宽高，并且不超过上限：太大的图会拖垮看它的浏览器。 */
    private static ImageMetadataInspector.Dimensions siteImageDimensions(Path file, String mimeType) throws IOException {
        byte[] head;
        try (InputStream content = Files.newInputStream(file)) {
            head = content.readNBytes(DIMENSION_PROBE_BYTES);
        }
        return siteImageDimensions(head, mimeType);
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
