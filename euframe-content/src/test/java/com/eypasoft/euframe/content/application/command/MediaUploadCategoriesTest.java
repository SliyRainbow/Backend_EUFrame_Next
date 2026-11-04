package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.model.UploadCategory;
import com.eypasoft.euframe.content.application.support.MediaContentInspector;
import com.eypasoft.euframe.content.domain.model.MediaKind;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;

import static java.util.Map.entry;
import static org.assertj.core.api.Assertions.assertThat;

class MediaUploadCategoriesTest {

    /**
     * 后台只能在格式清单里勾选，前提是清单里的每种格式上传检查都认得。
     * 往清单里加格式却没补内容核验，这里会失败——那样的格式放行出去就等于不查内容。
     */
    @Test
    void everyFormatInTheCatalogPassesTheUploadInspectionWithARealHeader(@TempDir Path directory) throws IOException {
        Map<String, byte[]> samples = Map.ofEntries(
                entry("image/jpeg", bytes(0xFF, 0xD8, 0xFF, 0xE0)),
                entry("image/png", bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)),
                entry("image/gif", ascii("GIF89a")),
                entry("image/webp", ascii("RIFF\0\0\0\0WEBPVP8 ")),
                entry("video/mp4", ascii("\0\0\0\u0018ftypisom")),
                entry("video/webm", bytes(0x1A, 0x45, 0xDF, 0xA3)),
                entry("video/ogg", ascii("OggS")),
                entry("video/quicktime", ascii("\0\0\0\u0014ftypqt  ")),
                entry("audio/mpeg", ascii("ID3")),
                entry("audio/mp4", ascii("\0\0\0 ftypM4A ")),
                entry("audio/flac", ascii("fLaC")),
                entry("audio/ogg", ascii("OggS")),
                entry("audio/wav", ascii("RIFF\0\0\0\0WAVE")),
                entry("audio/aac", bytes(0xFF, 0xF1)),
                entry("text/vtt", utf8("WEBVTT\n\n00:00.000 --> 00:01.000\n你好")),
                entry("application/x-subrip", utf8("1\n00:00:00,000 --> 00:00:01,000\n你好")),
                entry("application/ttml+xml", utf8("<tt xmlns=\"http://www.w3.org/ns/ttml\"></tt>")),
                entry("text/plain", utf8("[00:00.00]歌词")),
                entry("application/zip", bytes(0x50, 0x4B, 0x03, 0x04)),
                entry("application/x-7z-compressed", bytes(0x37, 0x7A, 0xBC, 0xAF, 0x27, 0x1C)),
                entry("application/vnd.rar", bytes(0x52, 0x61, 0x72, 0x21, 0x1A, 0x07, 0x01, 0x00)),
                entry("application/vnd.android.package-archive", bytes(0x50, 0x4B, 0x03, 0x04)),
                entry("application/pdf", ascii("%PDF-1.7")));

        for (MediaKind kind : MediaKind.values()) {
            UploadCategory category = MediaUploadCategories.of(kind).orElse(null);
            if (category == null) continue;
            for (UploadCategory.Format format : category.formats()) {
                String mimeType = format.canonicalMimeType();
                byte[] sample = samples.get(mimeType);
                assertThat(sample).as("缺少 %s 的样本", mimeType).isNotNull();
                Path temporary = directory.resolve(format.extension() + "-" + kind);
                var inspection = MediaContentInspector.inspectToFile(
                        new ByteArrayInputStream(sample), temporary, sample.length, mimeType);
                assertThat(inspection.mimeType()).isEqualTo(mimeType);
                assertThat(MediaUploadCategories.supportsMimeType(kind, mimeType)).isTrue();
            }
        }
    }

    @Test
    void onlyKindsWithAnUploadEntryHaveACategory() {
        assertThat(Arrays.stream(MediaKind.values()).filter(kind -> MediaUploadCategories.of(kind).isEmpty()))
                .containsExactly(MediaKind.OTHER);
        assertThat(MediaUploadCategories.supportsMimeType(MediaKind.IMAGE, "application/zip")).isFalse();
    }

    private static byte[] bytes(int... values) {
        byte[] result = new byte[values.length];
        for (int i = 0; i < values.length; i++) result[i] = (byte) values[i];
        return result;
    }

    private static byte[] ascii(String value) {
        return value.getBytes(StandardCharsets.ISO_8859_1);
    }

    private static byte[] utf8(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }
}
