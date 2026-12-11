package com.eypasoft.euframe.content.application.support;

import com.eypasoft.euframe.common.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MediaContentInspectorTest {
    @Test
    void acceptsWebVttWithTheOptionalUtf8ByteOrderMark() throws IOException {
        byte[] bytes = "\uFEFFWEBVTT\n\n00:00.000 --> 00:01.000\n你好\n".getBytes(StandardCharsets.UTF_8);
        var inspection = MediaContentInspector.inspect(new ByteArrayInputStream(bytes), bytes.length, "text/vtt");
        assertThat(inspection.byteSize()).isEqualTo(bytes.length);
        assertThat(MediaContentInspector.inspectPrefix(bytes, bytes.length, "text/vtt").sha256())
                .isEqualTo(inspection.sha256());
    }

    @ParameterizedTest
    @ValueSource(strings = {"WEBVTTinvalid", "\uFEFF\uFEFFWEBVTT", "WE\uFEFFBVTT"})
    void rejectsMalformedWebVttSignatures(String text) {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> MediaContentInspector.inspect(new ByteArrayInputStream(bytes), bytes.length, "text/vtt"))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> MediaContentInspector.inspectPrefix(bytes, bytes.length, "text/vtt"))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void hashesUtf8TextWithoutRequiringWholeFileBuffersOrAlignedCharacters() throws Exception {
        byte[] bytes = "你好，世界。".repeat(2048).getBytes(StandardCharsets.UTF_8);
        try (InputStream input = new FilterInputStream(new ByteArrayInputStream(bytes)) {
            @Override
            public int read(byte[] buffer, int offset, int length) throws IOException {
                return super.read(buffer, offset, Math.min(length, 1));
            }
        }) {
            var inspection = MediaContentInspector.inspect(input, bytes.length, "text/plain");
            assertThat(inspection.byteSize()).isEqualTo(bytes.length);
            assertThat(inspection.sha256()).isEqualTo(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)));
        }
    }

    @Test
    void textSignaturesMayCrossReaderBufferBoundaries() throws IOException {
        byte[] bytes = (" ".repeat(8191) + "WEBVTT\n\n你好").getBytes(StandardCharsets.UTF_8);
        var inspection = MediaContentInspector.inspect(new ByteArrayInputStream(bytes), bytes.length, "text/vtt");
        assertThat(inspection.mimeType()).isEqualTo("text/vtt");
    }

    @ParameterizedTest
    @ValueSource(strings = {"text/plain", "text/vtt", "text/x-ssa"})
    void rejectsMalformedUtf8AfterAValidPrefix(String mimeType) {
        byte[] bytes = ("WEBVTT\n" + "valid".repeat(2048)).getBytes(StandardCharsets.UTF_8);
        bytes[bytes.length - 1] = (byte) 0xC3;
        assertThatThrownBy(() -> MediaContentInspector.inspect(new ByteArrayInputStream(bytes), bytes.length, mimeType))
                .isInstanceOf(BusinessException.class).hasMessageContaining("signature");
    }

    @Test
    void rejectsNullBytesBeyondTheInspectionPrefix() {
        byte[] bytes = "valid".repeat(2048).getBytes(StandardCharsets.UTF_8);
        bytes[bytes.length - 1] = 0;
        assertThatThrownBy(() -> MediaContentInspector.inspect(new ByteArrayInputStream(bytes), bytes.length, "text/plain"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("signature");
    }

    @ParameterizedTest
    @ValueSource(strings = {"text/plain", "video/mp4"})
    void refusesBothShortAndOversizedStreams(String mimeType) {
        byte[] bytes = "    ftypisom payload".getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> MediaContentInspector.inspect(new ByteArrayInputStream(bytes), bytes.length - 1, mimeType))
                .isInstanceOf(BusinessException.class).hasMessageContaining("exceeds");
        assertThatThrownBy(() -> MediaContentInspector.inspect(new ByteArrayInputStream(bytes), bytes.length + 1, mimeType))
                .isInstanceOf(BusinessException.class).hasMessageContaining("size does not match");
    }

    @Test
    void unsupportedTextTypesAndPartialTextPrefixesCannotBypassValidation() {
        byte[] bytes = "<tt>text</tt>".getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> MediaContentInspector.inspect(new ByteArrayInputStream(bytes), bytes.length, "text/html"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("signature");
        assertThatThrownBy(() -> MediaContentInspector.inspect(new ByteArrayInputStream(bytes), bytes.length, "application/ttml+xml"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("signature");
        assertThatThrownBy(() -> MediaContentInspector.inspectPrefix(bytes, bytes.length + 1, "text/plain"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void cancellationStopsInspectionWithoutClearingTheInterrupt() {
        Thread.currentThread().interrupt();
        try {
            assertThatThrownBy(() -> MediaContentInspector.inspect(new ByteArrayInputStream(new byte[32]), 32, "video/mp4"))
                    .isInstanceOf(InterruptedIOException.class);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void largeTextUsesBoundedSourceReads() throws IOException {
        long byteSize = 16L * 1024 * 1024;
        try (InputStream input = new InputStream() {
            private long remaining = byteSize;

            @Override
            public int read() {
                if (remaining == 0) return -1;
                remaining--;
                return 'a';
            }

            @Override
            public int read(byte[] buffer, int offset, int length) {
                assertThat(length).isLessThanOrEqualTo(64 * 1024);
                if (length == 0) return 0;
                if (remaining == 0) return -1;
                int count = (int) Math.min(length, remaining);
                Arrays.fill(buffer, offset, offset + count, (byte) 'a');
                remaining -= count;
                return count;
            }
        }) {
            var inspection = MediaContentInspector.inspect(input, byteSize, "text/plain");
            assertThat(inspection.byteSize()).isEqualTo(byteSize);
            assertThat(inspection.sha256()).matches("[a-f0-9]{64}");
        }
    }
}
