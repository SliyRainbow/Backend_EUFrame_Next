package com.eypasoft.euframe.content.application.support;

import java.io.IOException;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * 音视频容器头有界时长探测器（纯 Java，零外部二进制依赖）。
 *
 * <p>面向小带宽服务器与对象存储直传场景设计：优先复用上传核验阶段已读取的文件前缀，
 * 仅在容器头位于文件后部或需跳过大段载荷（如 MP4 {@code mdat}、MP3 内嵌封面、OGG 尾页）时，
 * 通过 {@link RangeReader} 发起严格限额的局部 Range 读取。</p>
 *
 * <p>单次探测硬上限：{@value #MAX_RANGE_CALLS} 次 Range 请求、累计最多 {@value #MAX_TOTAL_RANGE_BYTES} 字节。
 * 任何畸形文件、越界偏移、预算耗尽或不支持的内部编码均安全返回 {@code null}，不得阻塞正常上传。</p>
 */
public final class MediaDurationProbe {

    /** 单次探测允许发起的最大 Range 请求次数。 */
    public static final int MAX_RANGE_CALLS = 12;
    /** 单次探测允许累计读取的最大额外 Range 字节数（256 KiB）。 */
    public static final int MAX_TOTAL_RANGE_BYTES = 256 * 1024;
    /** 单次 Range 读取上限（64 KiB）。 */
    public static final int MAX_SINGLE_RANGE_BYTES = 64 * 1024;
    /** 默认跳转窗口大小（16 KiB），兼顾相邻 Box 复用与低流量开销。 */
    private static final int DEFAULT_WINDOW_BYTES = 16 * 1024;
    /** 合理时长上限（30 天），拦截异常或损坏容器头中的溢出值。 */
    static final long MAX_REASONABLE_DURATION_MS = 30L * 24 * 60 * 60 * 1000;
    private static final BigInteger MAX_DURATION_BIG = BigInteger.valueOf(MAX_REASONABLE_DURATION_MS);

    private static final int MAX_CONTAINER_ELEMENTS = 64;
    private static final int[] AAC_SAMPLE_RATES = {
            96_000, 88_200, 64_000, 48_000, 44_100, 32_000,
            24_000, 22_050, 16_000, 12_000, 11_025, 8_000, 7_350
    };
    private static final int[][] MPEG_SAMPLE_RATES = {
            // version index: 0 = MPEG 2.5, 1 = reserved, 2 = MPEG 2, 3 = MPEG 1
            {11_025, 12_000, 8_000},
            {0, 0, 0},
            {22_050, 24_000, 16_000},
            {44_100, 48_000, 32_000}
    };
    private static final int[] MPEG1_L1_BITRATES = {0, 32, 64, 96, 128, 160, 192, 224, 256, 288, 320, 352, 384, 416, 448};
    private static final int[] MPEG1_L2_BITRATES = {0, 32, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 384};
    private static final int[] MPEG1_L3_BITRATES = {0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320};
    private static final int[] MPEG2_L1_BITRATES = {0, 32, 48, 56, 64, 80, 96, 112, 128, 144, 160, 176, 192, 224, 256};
    private static final int[] MPEG2_L23_BITRATES = {0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160};

    private MediaDurationProbe() {
    }

    /** 局部字节读取回调，由存储层以 HTTP Range 或文件通道按需实现。 */
    @FunctionalInterface
    public interface RangeReader {
        /**
         * 读取从 {@code offset} 开始的 {@code length} 字节。
         *
         * @return 恰好包含 {@code length} 字节的数组；若底层无法提供该范围则返回 {@code null}
         */
        byte[] read(long offset, int length) throws IOException;
    }

    /**
     * 探测音视频对象的毫秒时长。
     *
     * @param mimeType    已核验的规范 MIME 类型
     * @param fileSize    对象总字节数
     * @param prefix      已读取的文件前缀字节
     * @param rangeReader 可选的按需 Range 读取器；为 {@code null} 时仅从 {@code prefix} 探测
     * @return 毫秒时长；无法可靠提取时返回 {@code null}
     */
    public static Long probe(String mimeType, long fileSize, byte[] prefix, RangeReader rangeReader) throws IOException {
        if (mimeType == null || fileSize <= 0 || prefix == null || prefix.length == 0) {
            return null;
        }
        BoundedByteSource source = new BoundedByteSource(fileSize, prefix, rangeReader);
        return switch (mimeType.toLowerCase(Locale.ROOT)) {
            case "video/mp4", "audio/mp4", "video/quicktime" -> probeIsoBmff(source);
            case "video/webm" -> probeWebm(source);
            case "audio/flac" -> probeFlac(source);
            case "audio/wav", "audio/x-wav" -> probeWav(source);
            case "audio/ogg", "video/ogg" -> probeOgg(source);
            case "audio/mpeg" -> probeMp3(source);
            case "audio/aac" -> probeAac(source);
            default -> null;
        };
    }

    // ---- ISO BMFF (MP4 / M4A / MOV) ----

    private static Long probeIsoBmff(BoundedByteSource source) throws IOException {
        long pos = 0;
        for (int i = 0; i < MAX_CONTAINER_ELEMENTS && pos + 8 <= source.fileSize; i++) {
            IsoBox box = readIsoBoxHeader(source, pos, source.fileSize);
            if (box == null) return null;
            if ("moov".equals(box.type)) {
                return probeMoov(source, box.payloadOffset, box.endOffset);
            }
            pos = box.endOffset;
        }
        return null;
    }

    private static Long probeMoov(BoundedByteSource source, long start, long end) throws IOException {
        long timescale = 0;
        long mvexStart = -1;
        long mvexEnd = -1;
        long pos = start;
        for (int i = 0; i < MAX_CONTAINER_ELEMENTS && pos + 8 <= end; i++) {
            IsoBox box = readIsoBoxHeader(source, pos, end);
            if (box == null) break;
            if ("mvhd".equals(box.type)) {
                MvhdInfo info = parseMvhd(source, box.payloadOffset, box.endOffset);
                if (info != null) {
                    if (info.durationMs != null) return info.durationMs;
                    timescale = info.timescale;
                }
            } else if ("mvex".equals(box.type)) {
                mvexStart = box.payloadOffset;
                mvexEnd = box.endOffset;
            }
            pos = box.endOffset;
        }
        // 分片 MP4（fMP4）的 mvhd.duration 常为 0，需要读取 mvex -> mehd 的 fragment_duration
        if (timescale > 0 && mvexStart >= 0) {
            return probeMvexMehd(source, mvexStart, mvexEnd, timescale);
        }
        return null;
    }

    private static MvhdInfo parseMvhd(BoundedByteSource source, long start, long end) throws IOException {
        long payloadSize = end - start;
        if (payloadSize < 20) return null;
        byte[] head = source.readExact(start, (int) Math.min(32, payloadSize));
        if (head == null) return null;
        int version = head[0] & 0xFF;
        if (version == 0) {
            long timescale = readUInt32BE(head, 12);
            long duration = readUInt32BE(head, 16);
            if (timescale <= 0) return null;
            Long ms = (duration == 0 || duration == 0xFFFFFFFFL) ? null : scaleToMillis(duration, timescale);
            return new MvhdInfo(timescale, ms);
        }
        if (version == 1 && head.length >= 32) {
            long timescale = readUInt32BE(head, 20);
            long duration = readInt64BE(head, 24);
            if (timescale <= 0) return null;
            Long ms = (duration <= 0) ? null : scaleToMillis(duration, timescale);
            return new MvhdInfo(timescale, ms);
        }
        return null;
    }

    private static Long probeMvexMehd(BoundedByteSource source, long start, long end, long timescale) throws IOException {
        long pos = start;
        for (int i = 0; i < MAX_CONTAINER_ELEMENTS && pos + 8 <= end; i++) {
            IsoBox box = readIsoBoxHeader(source, pos, end);
            if (box == null) break;
            if ("mehd".equals(box.type)) {
                long payloadSize = box.endOffset - box.payloadOffset;
                if (payloadSize < 8) return null;
                byte[] data = source.readExact(box.payloadOffset, (int) Math.min(12, payloadSize));
                if (data == null) return null;
                int version = data[0] & 0xFF;
                if (version == 0) {
                    long duration = readUInt32BE(data, 4);
                    return (duration == 0 || duration == 0xFFFFFFFFL) ? null : scaleToMillis(duration, timescale);
                }
                if (version == 1 && data.length >= 12) {
                    long duration = readInt64BE(data, 4);
                    return duration <= 0 ? null : scaleToMillis(duration, timescale);
                }
                return null;
            }
            pos = box.endOffset;
        }
        return null;
    }

    private static IsoBox readIsoBoxHeader(BoundedByteSource source, long offset, long containerEnd) throws IOException {
        byte[] header = source.readExact(offset, 8);
        if (header == null) return null;
        long size32 = readUInt32BE(header, 0);
        String type = new String(header, 4, 4, StandardCharsets.ISO_8859_1);
        long headerLen = 8;
        long boxSize;
        if (size32 == 1) {
            if (offset + 16 > containerEnd) return null;
            byte[] ext = source.readExact(offset + 8, 8);
            if (ext == null) return null;
            long largeSize = readInt64BE(ext, 0);
            if (largeSize < 16) return null;
            headerLen = 16;
            boxSize = largeSize;
        } else if (size32 == 0) {
            boxSize = containerEnd - offset;
        } else if (size32 < 8) {
            return null;
        } else {
            boxSize = size32;
        }
        if (boxSize > containerEnd - offset) return null;
        return new IsoBox(type, offset + headerLen, offset + boxSize);
    }

    private record IsoBox(String type, long payloadOffset, long endOffset) { }
    private record MvhdInfo(long timescale, Long durationMs) { }

    // ---- WebM / Matroska (EBML) ----

    private static Long probeWebm(BoundedByteSource source) throws IOException {
        // 先复用已读前缀；若 Segment/Info 跨出前缀再由 BoundedByteSource 按需发起 Range
        long pos = 0;
        for (int i = 0; i < MAX_CONTAINER_ELEMENTS && pos < source.fileSize; i++) {
            EbmlElement el = readEbmlHeader(source, pos, source.fileSize);
            if (el == null) return null;
            if (el.id == 0x18538067L) { // Segment
                long segEnd = el.unknownSize ? source.fileSize : Math.min(source.fileSize, el.payloadOffset + el.size);
                return probeWebmSegment(source, el.payloadOffset, segEnd);
            }
            if (el.unknownSize) return null;
            pos = el.payloadOffset + el.size;
        }
        return null;
    }

    private static Long probeWebmSegment(BoundedByteSource source, long start, long end) throws IOException {
        long pos = start;
        for (int i = 0; i < MAX_CONTAINER_ELEMENTS && pos < end; i++) {
            EbmlElement el = readEbmlHeader(source, pos, end);
            if (el == null) return null;
            if (el.id == 0x1549A966L) { // Info
                long infoEnd = el.unknownSize ? end : Math.min(end, el.payloadOffset + el.size);
                return probeWebmInfo(source, el.payloadOffset, infoEnd);
            }
            if (el.id == 0x1F43B675L) { // Cluster（音视频帧起始），说明 Info 未前置
                return null;
            }
            if (el.unknownSize) return null;
            pos = el.payloadOffset + el.size;
        }
        return null;
    }

    private static Long probeWebmInfo(BoundedByteSource source, long start, long end) throws IOException {
        long timestampScale = 1_000_000L; // EBML 规范默认 1,000,000 ns = 1 ms
        Double rawDuration = null;
        long pos = start;
        for (int i = 0; i < MAX_CONTAINER_ELEMENTS && pos < end; i++) {
            EbmlElement el = readEbmlHeader(source, pos, end);
            if (el == null || el.unknownSize) break;
            long childEnd = el.payloadOffset + el.size;
            if (childEnd > end) break;
            if (el.id == 0x2AD7B1L && el.size >= 1 && el.size <= 8) { // TimestampScale
                byte[] bytes = source.readExact(el.payloadOffset, (int) el.size);
                if (bytes != null) {
                    long value = readUnsignedBE(bytes);
                    if (value > 0) timestampScale = value;
                }
            } else if (el.id == 0x4489L && (el.size == 4 || el.size == 8)) { // Duration
                byte[] bytes = source.readExact(el.payloadOffset, (int) el.size);
                if (bytes != null) {
                    double v = el.size == 4
                            ? Float.intBitsToFloat((int) readUInt32BE(bytes, 0))
                            : Double.longBitsToDouble(readInt64BE(bytes, 0));
                    if (Double.isFinite(v) && v > 0) rawDuration = v;
                }
            }
            pos = childEnd;
        }
        if (rawDuration == null) return null;
        double durationMs = rawDuration * (timestampScale / 1_000_000.0);
        if (!Double.isFinite(durationMs) || durationMs <= 0 || durationMs > MAX_REASONABLE_DURATION_MS) {
            return null;
        }
        long rounded = Math.round(durationMs);
        return rounded > 0 ? rounded : null;
    }

    private static EbmlElement readEbmlHeader(BoundedByteSource source, long pos, long limit) throws IOException {
        int available = (int) Math.min(12, limit - pos);
        if (available < 2) return null;
        byte[] buf = source.readExact(pos, available);
        if (buf == null) return null;

        int idFirst = buf[0] & 0xFF;
        int idLen = vintLength(idFirst, 4);
        if (idLen < 1 || idLen >= buf.length) return null;
        long id = 0;
        for (int i = 0; i < idLen; i++) {
            id = (id << 8) | (buf[i] & 0xFFL);
        }

        int sizeFirst = buf[idLen] & 0xFF;
        int sizeLen = vintLength(sizeFirst, 8);
        if (sizeLen < 1 || idLen + sizeLen > buf.length) return null;
        int mask = 0xFF >>> sizeLen;
        long size = sizeFirst & mask;
        for (int i = 1; i < sizeLen; i++) {
            size = (size << 8) | (buf[idLen + i] & 0xFFL);
        }
        long allOnes = (1L << (7 * sizeLen)) - 1;
        boolean unknown = (size == allOnes);
        long payloadOffset = pos + idLen + sizeLen;
        if (!unknown && (size < 0 || size > limit - payloadOffset)) return null;
        return new EbmlElement(id, payloadOffset, size, unknown);
    }

    private static int vintLength(int firstByte, int maxLen) {
        if (firstByte == 0) return -1;
        for (int len = 1; len <= maxLen; len++) {
            if ((firstByte & (0x80 >>> (len - 1))) != 0) return len;
        }
        return -1;
    }

    private record EbmlElement(long id, long payloadOffset, long size, boolean unknownSize) { }

    // ---- FLAC ----

    private static Long probeFlac(BoundedByteSource source) throws IOException {
        byte[] head = source.readExact(0, 42);
        if (head == null || !matchesAscii(head, 0, "fLaC")) return null;
        int blockType = head[4] & 0x7F;
        int blockLength = ((head[5] & 0xFF) << 16) | ((head[6] & 0xFF) << 8) | (head[7] & 0xFF);
        if (blockType != 0 || blockLength != 34) return null;
        // STREAMINFO 偏移 8 起，第 10..17 字节（文件偏移 18..25）包含 20-bit 采样率 + 3-bit 声道 + 5-bit 位深 + 36-bit 总采样数
        long packed = readInt64BE(head, 18);
        long sampleRate = (packed >>> 44) & 0xFFFFFL;
        long totalSamples = packed & 0xFFFFFFFFFL;
        return scaleToMillis(totalSamples, sampleRate);
    }

    // ---- WAV (RIFF WAVE) ----

    private static Long probeWav(BoundedByteSource source) throws IOException {
        byte[] riff = source.readExact(0, 12);
        if (riff == null || !matchesAscii(riff, 0, "RIFF") || !matchesAscii(riff, 8, "WAVE")) {
            return null;
        }
        long byteRate = 0;
        long dataSize = 0;
        long pos = 12;
        for (int i = 0; i < MAX_CONTAINER_ELEMENTS && pos + 8 <= source.fileSize; i++) {
            byte[] chunk = source.readExact(pos, 8);
            if (chunk == null) break;
            String id = new String(chunk, 0, 4, StandardCharsets.ISO_8859_1);
            long size = readUInt32LE(chunk, 4);
            long payload = pos + 8;
            if ("fmt ".equals(id) && size >= 16) {
                byte[] fmt = source.readExact(payload, 16);
                if (fmt != null) byteRate = readUInt32LE(fmt, 8);
            } else if ("data".equals(id)) {
                dataSize = (size == 0xFFFFFFFFL || size > source.fileSize - payload)
                        ? Math.max(0, source.fileSize - payload)
                        : size;
            }
            if (byteRate > 0 && dataSize > 0) {
                return scaleToMillis(dataSize, byteRate);
            }
            long padded = size + (size & 1L);
            if (padded > source.fileSize - payload) break;
            pos = payload + padded;
        }
        return null;
    }

    // ---- OGG (Opus / Vorbis / Ogg FLAC / Theora) ----

    private static Long probeOgg(BoundedByteSource source) throws IOException {
        // 多数 Ogg 的 BOS 头部都在前 4 KiB 内，先复用前缀；仅在前缀不足以容纳全部 BOS 页时扩展至 16 KiB
        byte[] head = source.prefix;
        List<OggStream> streams = parseOggBosPages(head);
        if (streams == null && head.length < source.fileSize) {
            int headLen = (int) Math.min(DEFAULT_WINDOW_BYTES, source.fileSize);
            head = source.readWindow(0, headLen);
            streams = head == null ? List.of() : parseOggBosPages(head);
        }
        if (streams == null || streams.isEmpty()) return null;
        for (OggStream stream : streams) {
            if (stream.knownDurationMs != null) return stream.knownDurationMs;
        }

        // 音频流（Opus / Vorbis / Ogg FLAC）优先于视频 Theora（颗粒时间轴最精确）
        OggStream target = streams.stream().filter(s -> !s.theora).findFirst().orElse(streams.getFirst());

        int tailLen = (int) Math.min(MAX_SINGLE_RANGE_BYTES, source.fileSize);
        long tailOffset = source.fileSize - tailLen;
        byte[] tail = source.readWindow(tailOffset, tailLen);
        if (tail == null || tail.length < 27) return null;

        long lastGranule = findLastOggGranule(tail, target.serial);
        if (lastGranule <= 0) return null;

        if (target.theora) {
            long keyframe = lastGranule >>> target.granuleShift;
            long interframe = lastGranule & ((1L << target.granuleShift) - 1L);
            long frames = keyframe + interframe;
            if (frames <= 0 || target.fpsNumerator <= 0 || target.fpsDenominator <= 0) return null;
            BigInteger num = BigInteger.valueOf(frames)
                    .multiply(BigInteger.valueOf(target.fpsDenominator))
                    .multiply(BigInteger.valueOf(1000L));
            BigInteger den = BigInteger.valueOf(target.fpsNumerator);
            BigInteger rounded = num.add(den.divide(BigInteger.TWO)).divide(den);
            if (rounded.signum() <= 0 || rounded.compareTo(MAX_DURATION_BIG) > 0) return null;
            return rounded.longValue();
        }
        long samples = lastGranule - target.preSkip;
        return scaleToMillis(samples, target.sampleRate);
    }

    /** 解析起始 BOS 页；若缓冲被截断导致 BOS 页未读完则返回 {@code null} 提示调用方扩大窗口。 */
    private static List<OggStream> parseOggBosPages(byte[] head) {
        if (head.length < 27 || !matchesAscii(head, 0, "OggS")) return List.of();
        List<OggStream> streams = new ArrayList<>(4);
        int pos = 0;
        for (int i = 0; i < 16; i++) {
            if (pos + 27 > head.length) return streams.isEmpty() ? null : streams;
            if (!matchesAscii(head, pos, "OggS") || head[pos + 4] != 0) break;
            int headerType = head[pos + 5] & 0xFF;
            if ((headerType & 0x02) == 0) break; // RFC 3533：所有 BOS 页必在非 BOS 页之前
            int serial = readInt32LE(head, pos + 14);
            int segments = head[pos + 26] & 0xFF;
            int payloadOffset = pos + 27 + segments;
            if (payloadOffset > head.length) return null;
            int bodySize = 0;
            for (int s = 0; s < segments; s++) bodySize += head[pos + 27 + s] & 0xFF;
            if (payloadOffset + bodySize > head.length) return null;

            OggStream parsed = parseOggBos(serial, head, payloadOffset, bodySize);
            if (parsed != null) streams.add(parsed);
            pos = payloadOffset + bodySize;
        }
        return streams;
    }

    private static OggStream parseOggBos(int serial, byte[] buf, int off, int len) {
        if (len >= 19 && matchesAscii(buf, off, "OpusHead")) {
            int preSkip = readUInt16LE(buf, off + 10);
            return new OggStream(serial, 48_000L, preSkip, false, 0, 0, 0, null);
        }
        if (len >= 16 && buf[off] == 0x01 && matchesAscii(buf, off + 1, "vorbis")) {
            long sampleRate = readUInt32LE(buf, off + 12);
            if (sampleRate > 0) return new OggStream(serial, sampleRate, 0, false, 0, 0, 0, null);
        }
        if (len >= 51 && buf[off] == 0x7F && matchesAscii(buf, off + 1, "FLAC")
                && matchesAscii(buf, off + 9, "fLaC")) {
            // Ogg FLAC BOS 封包内嵌 fLaC + 4 字节块头 + 34 字节 STREAMINFO
            long packed = readInt64BE(buf, off + 27);
            long sampleRate = (packed >>> 44) & 0xFFFFFL;
            long totalSamples = packed & 0xFFFFFFFFFL;
            if (sampleRate > 0) {
                Long known = totalSamples > 0 ? scaleToMillis(totalSamples, sampleRate) : null;
                return new OggStream(serial, sampleRate, 0, false, 0, 0, 0, known);
            }
        }
        if (len >= 42 && (buf[off] & 0xFF) == 0x80 && matchesAscii(buf, off + 1, "theora")) {
            long fpsNum = readUInt32BE(buf, off + 22);
            long fpsDen = readUInt32BE(buf, off + 26);
            int shift = ((buf[off + 40] & 0x03) << 3) | ((buf[off + 41] & 0xE0) >>> 5);
            if (fpsNum > 0 && fpsDen > 0 && shift >= 0 && shift <= 31) {
                return new OggStream(serial, 0, 0, true, fpsNum, fpsDen, shift, null);
            }
        }
        return null;
    }

    private static long findLastOggGranule(byte[] tail, int serial) {
        for (int i = tail.length - 27; i >= 0; i--) {
            if (tail[i] == 'O' && tail[i + 1] == 'g' && tail[i + 2] == 'g' && tail[i + 3] == 'S'
                    && tail[i + 4] == 0
                    && readInt32LE(tail, i + 14) == serial) {
                int segments = tail[i + 26] & 0xFF;
                if (i + 27 + segments > tail.length) continue;
                int bodySize = 0;
                for (int s = 0; s < segments; s++) bodySize += tail[i + 27 + s] & 0xFF;
                if (i + 27 + segments + bodySize > tail.length) continue;
                long granule = readInt64LE(tail, i + 6);
                if (granule > 0) return granule;
            }
        }
        return -1;
    }

    private record OggStream(
            int serial, long sampleRate, int preSkip, boolean theora,
            long fpsNumerator, long fpsDenominator, int granuleShift, Long knownDurationMs
    ) { }

    // ---- MP3 (audio/mpeg) ----

    private static Long probeMp3(BoundedByteSource source) throws IOException {
        long audioStart = skipId3v2(source);
        if (audioStart >= source.fileSize) return null;
        // 无大封面 ID3v2 时优先直接复用已读前缀，避免额外 Range 请求
        if (audioStart < source.prefix.length) {
            byte[] slice = Arrays.copyOfRange(source.prefix, (int) audioStart, source.prefix.length);
            Long fromPrefix = parseMp3Window(slice, audioStart, source.fileSize);
            if (fromPrefix != null) return fromPrefix;
            if (source.prefix.length >= source.fileSize) return null;
        }
        int windowLen = (int) Math.min(DEFAULT_WINDOW_BYTES, source.fileSize - audioStart);
        byte[] buf = source.readWindow(audioStart, windowLen);
        if (buf == null || buf.length < 4) return null;
        return parseMp3Window(buf, audioStart, source.fileSize);
    }

    private static Long parseMp3Window(byte[] buf, long audioStart, long fileSize) {
        int searchLimit = Math.min(buf.length - 4, 8192);
        for (int i = 0; i <= searchLimit; i++) {
            MpegFrame first = parseMpegFrame(buf, i);
            if (first == null) continue;

            // 1. 优先解析 Xing / Info / VBRI 头（对 VBR 与 LAME CBR 均 100% 精确）
            Long vbrDuration = parseMp3VbrHeader(buf, i, first);
            if (vbrDuration != null) return vbrDuration;

            // 2. 无 VBR 头时验证后续连续帧头以确认真实帧同步及是否为 CBR
            int nextPos = i + first.frameSize;
            if (audioStart + nextPos == fileSize) {
                return scaleToMillis(first.samplesPerFrame, first.sampleRate);
            }
            if (nextPos + 4 > buf.length) continue;
            MpegFrame second = parseMpegFrame(buf, nextPos);
            if (second == null || second.version != first.version
                    || second.layer != first.layer || second.sampleRate != first.sampleRate) {
                continue;
            }
            boolean constantBitrate = (second.bitrateBps == first.bitrateBps);
            int checkPos = nextPos + second.frameSize;
            for (int verified = 0; constantBitrate && verified < 2 && checkPos + 4 <= buf.length; verified++) {
                MpegFrame probeFrame = parseMpegFrame(buf, checkPos);
                if (probeFrame == null || probeFrame.version != first.version
                        || probeFrame.layer != first.layer || probeFrame.sampleRate != first.sampleRate) {
                    constantBitrate = false;
                    break;
                }
                if (probeFrame.bitrateBps != first.bitrateBps) {
                    constantBitrate = false;
                    break;
                }
                checkPos += probeFrame.frameSize;
            }
            if (!constantBitrate) {
                // 无 Xing/VBRI 头的裸 VBR 无法靠文件头精确估算，返回 null 避免误导
                return null;
            }
            long audioBytes = fileSize - (audioStart + i);
            if (audioBytes <= 0) return null;
            return scaleToMillis(audioBytes * 8L, first.bitrateBps);
        }
        return null;
    }

    private static Long parseMp3VbrHeader(byte[] buf, int frameOffset, MpegFrame frame) {
        int xingOffset = frameOffset + 4 + frame.sideInfoSize;
        if (xingOffset + 12 <= buf.length
                && (matchesAscii(buf, xingOffset, "Xing") || matchesAscii(buf, xingOffset, "Info"))) {
            long flags = readUInt32BE(buf, xingOffset + 4);
            if ((flags & 0x01L) != 0) {
                long totalFrames = readUInt32BE(buf, xingOffset + 8);
                if (totalFrames > 0) {
                    return scaleToMillis(totalFrames * frame.samplesPerFrame, frame.sampleRate);
                }
            }
        }
        int vbriOffset = frameOffset + 36;
        if (vbriOffset + 18 <= buf.length && matchesAscii(buf, vbriOffset, "VBRI")) {
            long totalFrames = readUInt32BE(buf, vbriOffset + 14);
            if (totalFrames > 0) {
                return scaleToMillis(totalFrames * frame.samplesPerFrame, frame.sampleRate);
            }
        }
        return null;
    }

    private static MpegFrame parseMpegFrame(byte[] buf, int off) {
        if (off + 4 > buf.length) return null;
        int b0 = buf[off] & 0xFF;
        int b1 = buf[off + 1] & 0xFF;
        int b2 = buf[off + 2] & 0xFF;
        int b3 = buf[off + 3] & 0xFF;
        if (b0 != 0xFF || (b1 & 0xE0) != 0xE0) return null;
        int version = (b1 >>> 3) & 0x03;
        int layer = (b1 >>> 1) & 0x03;
        int bitrateIdx = (b2 >>> 4) & 0x0F;
        int sampleRateIdx = (b2 >>> 2) & 0x03;
        int padding = (b2 >>> 1) & 0x01;
        int channelMode = (b3 >>> 6) & 0x03;
        if (version == 1 || layer == 0 || bitrateIdx == 0 || bitrateIdx == 15 || sampleRateIdx == 3) {
            return null;
        }
        int sampleRate = MPEG_SAMPLE_RATES[version][sampleRateIdx];
        int bitrateKbps = mpegBitrateKbps(version, layer, bitrateIdx);
        if (sampleRate <= 0 || bitrateKbps <= 0) return null;
        int bitrateBps = bitrateKbps * 1000;
        int samplesPerFrame;
        int frameSize;
        if (layer == 3) { // Layer I
            samplesPerFrame = 384;
            frameSize = (12 * bitrateBps / sampleRate + padding) * 4;
        } else if (layer == 2) { // Layer II
            samplesPerFrame = 1152;
            frameSize = 144 * bitrateBps / sampleRate + padding;
        } else { // Layer III
            samplesPerFrame = (version == 3) ? 1152 : 576;
            frameSize = (samplesPerFrame / 8) * bitrateBps / sampleRate + padding;
        }
        if (frameSize < 24) return null;
        boolean mono = (channelMode == 3);
        int sideInfoSize = (version == 3) ? (mono ? 17 : 32) : (mono ? 9 : 17);
        return new MpegFrame(version, layer, sampleRate, bitrateBps, samplesPerFrame, frameSize, sideInfoSize);
    }

    private static int mpegBitrateKbps(int version, int layer, int idx) {
        if (version == 3) { // MPEG 1
            return switch (layer) {
                case 3 -> MPEG1_L1_BITRATES[idx];
                case 2 -> MPEG1_L2_BITRATES[idx];
                default -> MPEG1_L3_BITRATES[idx];
            };
        }
        return layer == 3 ? MPEG2_L1_BITRATES[idx] : MPEG2_L23_BITRATES[idx];
    }

    private record MpegFrame(
            int version, int layer, int sampleRate, int bitrateBps,
            int samplesPerFrame, int frameSize, int sideInfoSize
    ) { }

    // ---- ADTS AAC (audio/aac) ----

    private static Long probeAac(BoundedByteSource source) throws IOException {
        long audioStart = skipId3v2(source);
        if (audioStart >= source.fileSize) return null;
        int windowLen = (int) Math.min(MAX_SINGLE_RANGE_BYTES, source.fileSize - audioStart);
        byte[] buf = source.readWindow(audioStart, windowLen);
        if (buf == null || buf.length < 7) return null;

        int pos = 0;
        int frames = 0;
        long totalSamples = 0;
        int sampleRate = 0;
        while (pos + 7 <= buf.length) {
            int b0 = buf[pos] & 0xFF;
            int b1 = buf[pos + 1] & 0xFF;
            if (b0 != 0xFF || (b1 & 0xF6) != 0xF0) break;
            int srIdx = (buf[pos + 2] >>> 2) & 0x0F;
            if (srIdx >= AAC_SAMPLE_RATES.length) break;
            int sr = AAC_SAMPLE_RATES[srIdx];
            if (sampleRate == 0) sampleRate = sr;
            else if (sampleRate != sr) break;
            int frameLen = ((buf[pos + 3] & 0x03) << 11)
                    | ((buf[pos + 4] & 0xFF) << 3)
                    | ((buf[pos + 5] & 0xE0) >>> 5);
            if (frameLen < 7) break;
            if (pos + frameLen > buf.length) {
                if (audioStart + pos + frameLen > source.fileSize) return null;
                break;
            }
            int blocks = (buf[pos + 6] & 0x03) + 1;
            totalSamples += blocks * 1024L;
            frames++;
            pos += frameLen;
        }
        if (frames == 0 || sampleRate <= 0) return null;
        if (audioStart + pos == source.fileSize) {
            return scaleToMillis(totalSamples, sampleRate);
        }
        if (frames < 8 || pos <= 0) return null;
        long totalAudioBytes = source.fileSize - audioStart;
        BigInteger num = BigInteger.valueOf(totalAudioBytes)
                .multiply(BigInteger.valueOf(totalSamples))
                .multiply(BigInteger.valueOf(1000L));
        BigInteger den = BigInteger.valueOf(pos).multiply(BigInteger.valueOf(sampleRate));
        BigInteger rounded = num.add(den.divide(BigInteger.TWO)).divide(den);
        if (rounded.signum() <= 0 || rounded.compareTo(MAX_DURATION_BIG) > 0) return null;
        return rounded.longValue();
    }

    private static long skipId3v2(BoundedByteSource source) throws IOException {
        long pos = 0;
        for (int i = 0; i < 4 && pos + 10 <= source.fileSize; i++) {
            byte[] header = source.readExact(pos, 10);
            if (header == null || !matchesAscii(header, 0, "ID3")) break;
            if ((header[6] & 0x80) != 0 || (header[7] & 0x80) != 0
                    || (header[8] & 0x80) != 0 || (header[9] & 0x80) != 0) {
                break;
            }
            long tagSize = ((long) (header[6] & 0x7F) << 21)
                    | ((long) (header[7] & 0x7F) << 14)
                    | ((long) (header[8] & 0x7F) << 7)
                    | (header[9] & 0x7F);
            long footer = (header[5] & 0x10) != 0 ? 10L : 0L;
            long next = pos + 10 + tagSize + footer;
            if (next <= pos || next > source.fileSize) break;
            pos = next;
        }
        return pos;
    }

    // ---- 数值与有界字节源工具 ----

    private static Long scaleToMillis(long numerator, long denominator) {
        if (numerator <= 0 || denominator <= 0) return null;
        BigInteger num = BigInteger.valueOf(numerator).multiply(BigInteger.valueOf(1000L));
        BigInteger den = BigInteger.valueOf(denominator);
        BigInteger rounded = num.add(den.divide(BigInteger.TWO)).divide(den);
        if (rounded.signum() <= 0 || rounded.compareTo(MAX_DURATION_BIG) > 0) return null;
        return rounded.longValue();
    }

    private static boolean matchesAscii(byte[] buf, int off, String text) {
        if (off < 0 || off + text.length() > buf.length) return false;
        for (int i = 0; i < text.length(); i++) {
            if ((buf[off + i] & 0xFF) != text.charAt(i)) return false;
        }
        return true;
    }

    private static int readUInt16LE(byte[] b, int off) {
        return (b[off] & 0xFF) | ((b[off + 1] & 0xFF) << 8);
    }

    private static int readInt32LE(byte[] b, int off) {
        return (b[off] & 0xFF)
                | ((b[off + 1] & 0xFF) << 8)
                | ((b[off + 2] & 0xFF) << 16)
                | ((b[off + 3] & 0xFF) << 24);
    }

    private static long readUInt32LE(byte[] b, int off) {
        return readInt32LE(b, off) & 0xFFFFFFFFL;
    }

    private static long readInt64LE(byte[] b, int off) {
        return (b[off] & 0xFFL)
                | ((b[off + 1] & 0xFFL) << 8)
                | ((b[off + 2] & 0xFFL) << 16)
                | ((b[off + 3] & 0xFFL) << 24)
                | ((b[off + 4] & 0xFFL) << 32)
                | ((b[off + 5] & 0xFFL) << 40)
                | ((b[off + 6] & 0xFFL) << 48)
                | ((b[off + 7] & 0xFFL) << 56);
    }

    private static long readUInt32BE(byte[] b, int off) {
        return ((b[off] & 0xFFL) << 24)
                | ((b[off + 1] & 0xFFL) << 16)
                | ((b[off + 2] & 0xFFL) << 8)
                | (b[off + 3] & 0xFFL);
    }

    private static long readInt64BE(byte[] b, int off) {
        return ((b[off] & 0xFFL) << 56)
                | ((b[off + 1] & 0xFFL) << 48)
                | ((b[off + 2] & 0xFFL) << 40)
                | ((b[off + 3] & 0xFFL) << 32)
                | ((b[off + 4] & 0xFFL) << 24)
                | ((b[off + 5] & 0xFFL) << 16)
                | ((b[off + 6] & 0xFFL) << 8)
                | (b[off + 7] & 0xFFL);
    }

    private static long readUnsignedBE(byte[] b) {
        long v = 0;
        for (byte value : b) v = (v << 8) | (value & 0xFFL);
        return v;
    }

    /** 复用已读前缀并严格限制 Range 请求次数与总字节数的有界随机访问视图。 */
    private static final class BoundedByteSource {
        final long fileSize;
        private final byte[] prefix;
        private final RangeReader rangeReader;
        private int rangeCalls;
        private int totalRangeBytes;
        private long windowOffset = -1;
        private byte[] window;

        BoundedByteSource(long fileSize, byte[] prefix, RangeReader rangeReader) {
            this.fileSize = fileSize;
            this.prefix = prefix;
            this.rangeReader = rangeReader;
        }

        byte[] readExact(long offset, int length) throws IOException {
            if (offset < 0 || length <= 0 || offset >= fileSize || length > fileSize - offset) {
                return null;
            }
            if (offset + length <= prefix.length) {
                return Arrays.copyOfRange(prefix, (int) offset, (int) offset + length);
            }
            byte[] hit = sliceWindow(offset, length);
            if (hit != null) return hit;

            int fetchLen = (int) Math.min(Math.max(length, DEFAULT_WINDOW_BYTES), fileSize - offset);
            fetchLen = Math.min(fetchLen, MAX_SINGLE_RANGE_BYTES);
            if (!fetchWindow(offset, fetchLen, length)) return null;
            return sliceWindow(offset, length);
        }

        byte[] readWindow(long offset, int desiredLength) throws IOException {
            if (offset < 0 || desiredLength <= 0 || offset >= fileSize) return null;
            int clamped = (int) Math.min(Math.min(desiredLength, MAX_SINGLE_RANGE_BYTES), fileSize - offset);
            if (offset + clamped <= prefix.length) {
                return Arrays.copyOfRange(prefix, (int) offset, (int) offset + clamped);
            }
            byte[] hit = sliceWindow(offset, clamped);
            if (hit != null) return hit;
            if (!fetchWindow(offset, clamped, 1)) {
                // Range 不可用时尽量回退到已读前缀（若起点在前缀内）
                if (offset < prefix.length) {
                    return Arrays.copyOfRange(prefix, (int) offset, prefix.length);
                }
                return null;
            }
            return window;
        }

        private byte[] sliceWindow(long offset, int length) {
            if (window == null || offset < windowOffset) return null;
            long rel = offset - windowOffset;
            if (rel + length > window.length) return null;
            return Arrays.copyOfRange(window, (int) rel, (int) rel + length);
        }

        private boolean fetchWindow(long offset, int desired, int minRequired) throws IOException {
            if (rangeReader == null || rangeCalls >= MAX_RANGE_CALLS) return false;
            int remainingBudget = MAX_TOTAL_RANGE_BYTES - totalRangeBytes;
            if (remainingBudget < minRequired) return false;
            int actual = Math.min(desired, remainingBudget);
            if (actual <= 0 || actual > fileSize - offset) return false;
            byte[] data = rangeReader.read(offset, actual);
            rangeCalls++;
            if (data == null || data.length < minRequired) return false;
            totalRangeBytes += data.length;
            windowOffset = offset;
            window = data;
            return true;
        }
    }
}
