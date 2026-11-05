package com.eypasoft.euframe.content.application.support;

import com.eypasoft.euframe.common.exception.BusinessException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * 投稿媒体的供应商无关内容检查器。
 *
 * <p>对象到达存储 provider 后，上传编排器从 provider 打开受控输入流，
 * 本类负责：严格字节数核对、SHA-256/MD5、magic bytes/文本格式检查。
 * 病毒扫描由 {@code MediaMalwareScanner} 在同一临时文件上继续执行。</p>
 */
public final class MediaContentInspector {

    public static final int SAMPLE_LIMIT = 4096;

    private MediaContentInspector() {
    }

    public static boolean requiresCompleteContent(String mimeType) {
        return isTextType(mimeType);
    }

    public static Inspection inspectPrefix(byte[] bytes, long expectedSize, String expectedMimeType) {
        if (bytes.length > expectedSize || (isTextType(expectedMimeType) && bytes.length != expectedSize)) {
            throw new IllegalArgumentException("The supplied prefix cannot validate the complete text content");
        }
        String mimeType = detectMimeType(bytes, expectedMimeType);
        if (bytes.length != expectedSize) return new Inspection(mimeType, expectedSize, null, null);
        try {
            return new Inspection(mimeType, expectedSize,
                    HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)),
                    HexFormat.of().formatHex(MessageDigest.getInstance("MD5").digest(bytes)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("Required digest algorithm is unavailable", exception);
        }
    }

    /**
     * 把 provider 对象流检查并写入临时文件。返回的临时文件供 ClamAV 再次读取；
     * 调用方必须在 finally 中删除。
     */
    public static Inspection inspectToFile(
            InputStream input,
            Path temporary,
            long expectedSize,
            String expectedMimeType
    ) throws IOException {
        try {
            MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
            MessageDigest md5 = MessageDigest.getInstance("MD5");
            ByteArrayOutputStream sample = new ByteArrayOutputStream(SAMPLE_LIMIT);
            long total = writeBounded(input, temporary, expectedSize, sha256, md5, sample);
            byte[] inspectionBytes = isTextType(expectedMimeType)
                    ? Files.readAllBytes(temporary) : sample.toByteArray();
            String actualMimeType = detectMimeType(inspectionBytes, expectedMimeType);
            return new Inspection(
                    actualMimeType,
                    total,
                    HexFormat.of().formatHex(sha256.digest()),
                    HexFormat.of().formatHex(md5.digest())
            );
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("Required digest algorithm is unavailable", exception);
        }
    }

    public static void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
        }
    }

    private static long writeBounded(
            InputStream input,
            Path temporary,
            long expectedSize,
            MessageDigest sha256,
            MessageDigest md5,
            ByteArrayOutputStream sample
    ) throws IOException {
        long total = 0;
        byte[] buffer = new byte[64 * 1024];
        try (OutputStream output = Files.newOutputStream(temporary)) {
            int read;
            while ((read = input.read(buffer)) != -1) {
                if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException("upload inspection cancelled");
                total += read;
                if (total > expectedSize) {
                    throw new BusinessException("Uploaded content exceeds the declared session size");
                }
                output.write(buffer, 0, read);
                sha256.update(buffer, 0, read);
                md5.update(buffer, 0, read);
                int sampleBytes = Math.min(read, SAMPLE_LIMIT - sample.size());
                if (sampleBytes > 0) sample.write(buffer, 0, sampleBytes);
            }
        }
        if (total != expectedSize) {
            throw new BusinessException("Uploaded content size does not match the declared session size");
        }
        return total;
    }

    private static String detectMimeType(byte[] bytes, String expected) {
        boolean valid = switch (expected) {
            case "image/jpeg" -> starts(bytes, 0xFF, 0xD8, 0xFF);
            case "image/png" -> starts(bytes, 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A);
            case "image/gif" -> asciiAt(bytes, 0, "GIF87a") || asciiAt(bytes, 0, "GIF89a");
            case "image/webp" -> asciiAt(bytes, 0, "RIFF") && asciiAt(bytes, 8, "WEBP");
            case "video/mp4", "audio/mp4" -> asciiAt(bytes, 4, "ftyp");
            case "video/quicktime" -> asciiAt(bytes, 4, "ftyp") && asciiAt(bytes, 8, "qt");
            case "video/webm" -> starts(bytes, 0x1A, 0x45, 0xDF, 0xA3);
            case "video/ogg", "audio/ogg" -> asciiAt(bytes, 0, "OggS");
            case "audio/mpeg" -> asciiAt(bytes, 0, "ID3")
                    || (bytes.length >= 2 && unsigned(bytes[0]) == 0xFF && (unsigned(bytes[1]) & 0xE0) == 0xE0);
            case "audio/flac" -> asciiAt(bytes, 0, "fLaC");
            case "audio/wav", "audio/x-wav" -> asciiAt(bytes, 0, "RIFF") && asciiAt(bytes, 8, "WAVE");
            case "audio/aac" -> bytes.length >= 2
                    && unsigned(bytes[0]) == 0xFF && (unsigned(bytes[1]) & 0xF6) == 0xF0;
            case "text/vtt" -> validUtf8(bytes) && text(bytes).stripLeading().startsWith("WEBVTT");
            case "application/ttml+xml" -> validUtf8(bytes) && text(bytes).contains("<tt");
            case "application/x-subrip", "text/plain" -> validUtf8(bytes) && !containsNull(bytes);
            case "application/pdf" -> asciiAt(bytes, 0, "%PDF-");
            case "application/zip", "application/x-zip-compressed", "application/vnd.android.package-archive" ->
                    starts(bytes, 0x50, 0x4B, 0x03, 0x04) || starts(bytes, 0x50, 0x4B, 0x05, 0x06)
                            || starts(bytes, 0x50, 0x4B, 0x07, 0x08);
            case "application/x-7z-compressed" -> starts(bytes, 0x37, 0x7A, 0xBC, 0xAF, 0x27, 0x1C);
            // RAR 4 与 RAR 5 共用前 6 字节：「Rar!」加 0x1A 0x07
            case "application/vnd.rar", "application/x-rar-compressed" -> starts(bytes, 0x52, 0x61, 0x72, 0x21, 0x1A, 0x07);
            default -> false;
        };
        if (!valid) throw new BusinessException("File signature does not match the declared MIME type");
        return expected;
    }

    private static boolean starts(byte[] bytes, int... signature) {
        if (bytes.length < signature.length) return false;
        for (int i = 0; i < signature.length; i++) if (unsigned(bytes[i]) != signature[i]) return false;
        return true;
    }

    private static boolean asciiAt(byte[] bytes, int offset, String value) {
        byte[] expected = value.getBytes(StandardCharsets.US_ASCII);
        if (offset < 0 || bytes.length < offset + expected.length) return false;
        for (int i = 0; i < expected.length; i++) if (bytes[offset + i] != expected[i]) return false;
        return true;
    }

    private static boolean validUtf8(byte[] bytes) {
        try {
            StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes));
            return true;
        } catch (CharacterCodingException ignored) {
            return false;
        }
    }

    private static boolean isTextType(String mimeType) {
        return mimeType.startsWith("text/") || mimeType.equals("application/x-subrip")
                || mimeType.equals("application/ttml+xml");
    }

    private static boolean containsNull(byte[] bytes) {
        for (byte value : bytes) if (value == 0) return true;
        return false;
    }

    private static String text(byte[] bytes) {
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static int unsigned(byte value) {
        return value & 0xFF;
    }

    public record Inspection(String mimeType, long byteSize, String sha256, String md5) {
    }
}
