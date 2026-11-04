package com.eypasoft.euframe.content.application.support;

import com.eypasoft.euframe.common.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** 游戏资源的几种压缩包/安装包：声明的 MIME 必须与文件头对得上。 */
class MediaContentInspectorArchiveTest {

    private static final byte[] ZIP = {0x50, 0x4B, 0x03, 0x04, 0x14, 0x00, 0x00, 0x00};
    private static final byte[] SEVEN_ZIP = {0x37, 0x7A, (byte) 0xBC, (byte) 0xAF, 0x27, 0x1C, 0x00, 0x04};
    private static final byte[] RAR4 = {0x52, 0x61, 0x72, 0x21, 0x1A, 0x07, 0x00, 0x00};
    private static final byte[] RAR5 = {0x52, 0x61, 0x72, 0x21, 0x1A, 0x07, 0x01, 0x00};

    @TempDir
    Path temporary;

    @Test
    void acceptsSevenZipRarAndApkWhenTheSignatureMatches() throws IOException {
        assertEquals("application/x-7z-compressed", inspect(SEVEN_ZIP, "application/x-7z-compressed"));
        assertEquals("application/vnd.rar", inspect(RAR4, "application/vnd.rar"));
        assertEquals("application/x-rar-compressed", inspect(RAR5, "application/x-rar-compressed"));
        // apk 本身是 zip
        assertEquals("application/vnd.android.package-archive", inspect(ZIP, "application/vnd.android.package-archive"));
    }

    @Test
    void rejectsAnArchiveWhoseSignatureDoesNotMatchTheDeclaredType() {
        assertThrows(BusinessException.class, () -> inspect(ZIP, "application/x-7z-compressed"));
        assertThrows(BusinessException.class, () -> inspect(SEVEN_ZIP, "application/vnd.rar"));
        assertThrows(BusinessException.class, () -> inspect(RAR4, "application/vnd.android.package-archive"));
    }

    private String inspect(byte[] content, String mimeType) throws IOException {
        return MediaContentInspector.inspectToFile(
                new ByteArrayInputStream(content), temporary.resolve("upload.bin"), content.length, mimeType
        ).mimeType();
    }
}
