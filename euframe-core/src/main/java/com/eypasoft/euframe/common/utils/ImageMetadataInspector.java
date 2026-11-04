package com.eypasoft.euframe.common.utils;

/**
 * 从图片文件头读出宽高（PNG、GIF、JPEG、WebP），不解码像素。站内小图按它拒绝超大尺寸的图
 * （上传管线的 UploadedMediaInspector），读不出来就返回 null。
 */
public final class ImageMetadataInspector {

    private ImageMetadataInspector() {
    }

    public static Dimensions dimensions(byte[] bytes, String extension) {
        if (bytes == null || extension == null) return null;
        return switch (extension) {
            case "png" -> png(bytes);
            case "gif" -> gif(bytes);
            case "jpg", "jpeg" -> jpeg(bytes);
            case "webp" -> webp(bytes);
            default -> null;
        };
    }

    private static Dimensions png(byte[] bytes) {
        if (bytes.length < 24) return null;
        return valid(readIntBigEndian(bytes, 16), readIntBigEndian(bytes, 20));
    }

    private static Dimensions gif(byte[] bytes) {
        if (bytes.length < 10) return null;
        return valid(readUnsignedShortLittleEndian(bytes, 6), readUnsignedShortLittleEndian(bytes, 8));
    }

    private static Dimensions jpeg(byte[] bytes) {
        if (bytes.length < 4 || unsigned(bytes[0]) != 0xFF || unsigned(bytes[1]) != 0xD8) return null;
        int offset = 2;
        while (offset + 3 < bytes.length) {
            while (offset < bytes.length && unsigned(bytes[offset]) == 0xFF) offset++;
            if (offset >= bytes.length) return null;
            int marker = unsigned(bytes[offset++]);
            if (marker == 0xD8 || marker == 0xD9) continue;
            if (offset + 1 >= bytes.length) return null;
            int segmentLength = readUnsignedShortBigEndian(bytes, offset);
            if (segmentLength < 2 || offset + segmentLength > bytes.length) return null;
            if (isStartOfFrame(marker) && segmentLength >= 7) {
                int height = readUnsignedShortBigEndian(bytes, offset + 3);
                int width = readUnsignedShortBigEndian(bytes, offset + 5);
                return valid(width, height);
            }
            offset += segmentLength;
        }
        return null;
    }

    private static Dimensions webp(byte[] bytes) {
        if (bytes.length < 30) return null;
        String chunk = new String(bytes, 12, 4, java.nio.charset.StandardCharsets.US_ASCII);
        if ("VP8X".equals(chunk)) {
            return valid(1 + readUnsigned24LittleEndian(bytes, 24), 1 + readUnsigned24LittleEndian(bytes, 27));
        }
        if ("VP8L".equals(chunk) && unsigned(bytes[20]) == 0x2F) {
            int b1 = unsigned(bytes[21]);
            int b2 = unsigned(bytes[22]);
            int b3 = unsigned(bytes[23]);
            int b4 = unsigned(bytes[24]);
            int width = 1 + b1 + ((b2 & 0x3F) << 8);
            int height = 1 + (b2 >> 6) + (b3 << 2) + ((b4 & 0x0F) << 10);
            return valid(width, height);
        }
        if ("VP8 ".equals(chunk)
                && unsigned(bytes[23]) == 0x9D
                && unsigned(bytes[24]) == 0x01
                && unsigned(bytes[25]) == 0x2A) {
            int width = readUnsignedShortLittleEndian(bytes, 26) & 0x3FFF;
            int height = readUnsignedShortLittleEndian(bytes, 28) & 0x3FFF;
            return valid(width, height);
        }
        return null;
    }

    private static boolean isStartOfFrame(int marker) {
        return marker >= 0xC0 && marker <= 0xCF
                && marker != 0xC4 && marker != 0xC8 && marker != 0xCC;
    }

    private static Dimensions valid(int width, int height) {
        return width > 0 && height > 0 ? new Dimensions(width, height) : null;
    }

    private static int readIntBigEndian(byte[] bytes, int offset) {
        return (unsigned(bytes[offset]) << 24)
                | (unsigned(bytes[offset + 1]) << 16)
                | (unsigned(bytes[offset + 2]) << 8)
                | unsigned(bytes[offset + 3]);
    }

    private static int readUnsignedShortBigEndian(byte[] bytes, int offset) {
        return (unsigned(bytes[offset]) << 8) | unsigned(bytes[offset + 1]);
    }

    private static int readUnsignedShortLittleEndian(byte[] bytes, int offset) {
        return unsigned(bytes[offset]) | (unsigned(bytes[offset + 1]) << 8);
    }

    private static int readUnsigned24LittleEndian(byte[] bytes, int offset) {
        return unsigned(bytes[offset])
                | (unsigned(bytes[offset + 1]) << 8)
                | (unsigned(bytes[offset + 2]) << 16);
    }

    private static int unsigned(byte value) {
        return value & 0xFF;
    }

    public record Dimensions(int width, int height) {
        public long pixels() {
            return (long) width * height;
        }
    }
}
