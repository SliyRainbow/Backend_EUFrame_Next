package com.eypasoft.euframe.content.application.support;

import com.eypasoft.euframe.common.exception.BusinessException;

import java.io.ByteArrayOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.InterruptedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * 投稿媒体的供应商无关内容检查器。
 *
 * <p>对象到达存储 provider 后，上传编排器从 provider 打开受控输入流，
 * 本类负责：严格字节数核对、SHA-256、magic bytes/文本格式检查；
 * 有界前缀检查不计算未读取对象的摘要，全文检查以固定大小的缓冲区流式执行。</p>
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
        if (bytes.length != expectedSize) return new Inspection(mimeType, expectedSize, null);
        try {
            return new Inspection(mimeType, expectedSize,
                    HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("Required digest algorithm is unavailable", exception);
        }
    }

    public static Inspection inspect(
            InputStream input,
            long expectedSize,
            String expectedMimeType
    ) throws IOException {
        try {
            MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
            InspectionInputStream content = new InspectionInputStream(input, expectedSize, sha256);
            String mimeType;
            if (isTextType(expectedMimeType)) {
                validateText(content, expectedMimeType);
                mimeType = expectedMimeType;
            } else {
                byte[] buffer = new byte[64 * 1024];
                while (content.read(buffer, 0, buffer.length) != -1) { }
                mimeType = detectMimeType(content.sample.toByteArray(), expectedMimeType);
            }
            if (content.byteSize != expectedSize) {
                throw new BusinessException("Uploaded content size does not match the declared session size");
            }
            return new Inspection(mimeType, content.byteSize, HexFormat.of().formatHex(sha256.digest()));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("Required digest algorithm is unavailable", exception);
        }
    }

    private static void validateText(InputStream input, String mimeType) throws IOException {
        InputStreamReader reader = new InputStreamReader(input, StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT));
        char[] buffer = new char[8192];
        StringBuilder header = new StringBuilder(7);
        boolean firstCharacter = true;
        String tail = "";
        boolean ttmlRoot = false;
        try {
            int read;
            while ((read = reader.read(buffer)) != -1) {
                if (mimeType.equals("text/vtt")) {
                    for (int index = 0; index < read && header.length() < 7; index++) {
                        if (firstCharacter) {
                            firstCharacter = false;
                            if (buffer[index] == '\uFEFF') continue;
                        }
                        if (!header.isEmpty() || !Character.isWhitespace(buffer[index])) header.append(buffer[index]);
                    }
                } else if (mimeType.equals("application/ttml+xml")) {
                    if (!ttmlRoot) {
                        String chunk = tail + new String(buffer, 0, read);
                        ttmlRoot = chunk.contains("<tt");
                        tail = chunk.substring(Math.max(0, chunk.length() - 2));
                    }
                } else {
                    for (int index = 0; index < read; index++) {
                        if (buffer[index] == 0) throw invalidSignature();
                    }
                }
            }
        } catch (CharacterCodingException invalid) {
            throw invalidSignature();
        }
        boolean valid = switch (mimeType) {
            case "text/vtt" -> validWebVttHeader(header.toString());
            case "application/ttml+xml" -> ttmlRoot;
            case "application/x-subrip", "text/plain" -> true;
            default -> false;
        };
        if (!valid) throw invalidSignature();
    }

    private static final class InspectionInputStream extends FilterInputStream {
        private final long expectedSize;
        private final MessageDigest sha256;
        private final ByteArrayOutputStream sample = new ByteArrayOutputStream(SAMPLE_LIMIT);
        private long byteSize;

        private InspectionInputStream(InputStream input, long expectedSize, MessageDigest sha256) {
            super(input);
            this.expectedSize = expectedSize;
            this.sha256 = sha256;
        }

        @Override
        public int read() throws IOException {
            byte[] single = new byte[1];
            return read(single, 0, 1) == -1 ? -1 : unsigned(single[0]);
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("upload inspection cancelled");
            int read = super.read(buffer, offset, length);
            if (read > 0) {
                if (read > expectedSize - byteSize) {
                    throw new BusinessException("Uploaded content exceeds the declared session size");
                }
                byteSize += read;
                sha256.update(buffer, offset, read);
                int sampleBytes = Math.min(read, SAMPLE_LIMIT - sample.size());
                if (sampleBytes > 0) sample.write(buffer, offset, sampleBytes);
            }
            return read;
        }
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
            case "text/vtt" -> validUtf8(bytes) && validWebVttHeader(withoutByteOrderMark(text(bytes)));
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
        if (!valid) throw invalidSignature();
        return expected;
    }

    private static BusinessException invalidSignature() {
        return new BusinessException("File signature does not match the declared MIME type");
    }

    /** WebVTT requires a delimiter after its signature; BOM removal applies only at the start of the input. */
    private static boolean validWebVttHeader(String text) {
        String header = text.stripLeading();
        return header.startsWith("WEBVTT") && (header.length() == 6 || " \t\r\n".indexOf(header.charAt(6)) >= 0);
    }

    private static String withoutByteOrderMark(String text) {
        return text.startsWith("\uFEFF") ? text.substring(1) : text;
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

    public record Inspection(String mimeType, long byteSize, String sha256) {
    }
}
