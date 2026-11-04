package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.utils.ImageMetadataInspector;
import com.eypasoft.euframe.content.application.port.out.MediaMalwareScanner;
import com.eypasoft.euframe.content.application.port.out.MediaUploadSessionPort;
import com.eypasoft.euframe.content.application.support.MediaContentInspector;
import com.eypasoft.euframe.objectstorage.ObjectStorageProvider;
import com.eypasoft.euframe.objectstorage.StorageObjectRef;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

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
    public UploadedMediaInspector(MediaMalwareScanner scanner,
            @Value("${app.content.media-upload.inspection-temp-path:${java.io.tmpdir}/euframe-media-inspection}") String root) {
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

    /** 站内小图要读得出宽高，并且不超过上限：太大的图会拖垮看它的浏览器。 */
    private static ImageMetadataInspector.Dimensions siteImageDimensions(Path file, String mimeType) throws IOException {
        byte[] head;
        try (InputStream content = Files.newInputStream(file)) {
            head = content.readNBytes(DIMENSION_PROBE_BYTES);
        }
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
