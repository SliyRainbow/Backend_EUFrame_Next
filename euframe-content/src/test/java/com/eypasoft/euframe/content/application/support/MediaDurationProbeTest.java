package com.eypasoft.euframe.content.application.support;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

class MediaDurationProbeTest {

    @Test
    void fastStartMp4ExtractsDurationFromPrefixWithoutAnyRangeRead() throws Exception {
        byte[] ftyp = isoBox("ftyp", "isom\0\0\2\0isom".getBytes(StandardCharsets.ISO_8859_1));
        byte[] mvhd = mvhdV0(1000, 185_432);
        byte[] moov = isoBox("moov", mvhd);
        byte[] file = concat(ftyp, moov, isoBox("mdat", new byte[128]));

        AtomicInteger calls = new AtomicInteger();
        Long duration = MediaDurationProbe.probe("video/mp4", file.length, file, (off, len) -> {
            calls.incrementAndGet();
            return Arrays.copyOfRange(file, (int) off, (int) off + len);
        });

        assertThat(duration).isEqualTo(185_432L);
        assertThat(calls.get()).isZero();
    }

    @Test
    void fiveGibSlowStartMp4JumpsOverMdatWithSingleSmallRangeRead() throws Exception {
        long fileSize = 5L * 1024 * 1024 * 1024;
        byte[] ftyp = isoBox("ftyp", "isom\0\0\2\0isom".getBytes(StandardCharsets.ISO_8859_1));
        byte[] moov = isoBox("moov", mvhdV1(48_000L, 48_000L * 3600L + 24_000L)); // 3600.5s
        long mdatSize = fileSize - ftyp.length - moov.length;
        long moovOffset = ftyp.length + mdatSize;

        // 构造前 4 KiB 前缀：ftyp + 64-bit largesize mdat 头
        ByteBuffer prefixBuf = ByteBuffer.allocate(4096);
        prefixBuf.put(ftyp);
        prefixBuf.putInt(1);
        prefixBuf.put("mdat".getBytes(StandardCharsets.ISO_8859_1));
        prefixBuf.putLong(mdatSize);
        byte[] prefix = prefixBuf.array();

        AtomicInteger calls = new AtomicInteger();
        AtomicLong totalBytes = new AtomicLong();
        Long duration = MediaDurationProbe.probe("video/mp4", fileSize, prefix, (off, len) -> {
            calls.incrementAndGet();
            totalBytes.addAndGet(len);
            byte[] slice = new byte[len];
            for (int i = 0; i < len; i++) {
                long pos = off + i;
                if (pos >= moovOffset && pos < moovOffset + moov.length) {
                    slice[i] = moov[(int) (pos - moovOffset)];
                }
            }
            return slice;
        });

        assertThat(duration).isEqualTo(3_600_500L);
        assertThat(calls.get()).isEqualTo(1);
        assertThat(totalBytes.get()).isLessThanOrEqualTo(16 * 1024);
    }

    @Test
    void fragmentedMp4FallsBackToMvexMehdDuration() throws Exception {
        byte[] ftyp = isoBox("ftyp", "isom\0\0\2\0isom".getBytes(StandardCharsets.ISO_8859_1));
        byte[] mvhd = mvhdV0(1000, 0);
        byte[] mehdPayload = ByteBuffer.allocate(8).putInt(0).putInt(92_500).array();
        byte[] mvex = isoBox("mvex", isoBox("mehd", mehdPayload));
        byte[] file = concat(ftyp, isoBox("moov", concat(mvhd, mvex)));

        assertThat(MediaDurationProbe.probe("video/mp4", file.length, file, null)).isEqualTo(92_500L);
        assertThat(MediaDurationProbe.probe("audio/mp4", file.length, file, null)).isEqualTo(92_500L);
        assertThat(MediaDurationProbe.probe("video/quicktime", file.length, file, null)).isEqualTo(92_500L);
    }

    @Test
    void webmExtractsDurationWithCustomTimestampScale() throws Exception {
        // TimestampScale = 500_000 ns (0.5 ms), Duration = 240_000.0 -> 120_000 ms
        byte[] tsScale = ebmlElement(0x2AD7B1, new byte[]{0x07, (byte) 0xA1, 0x20}); // 500_000
        byte[] dur = ebmlElement(0x4489, ByteBuffer.allocate(8).putDouble(240_000.0).array());
        byte[] info = ebmlElement(0x1549A966, concat(tsScale, dur));
        byte[] ebmlHeader = ebmlElement(0x1A45DFA3, new byte[]{0x42, (byte) 0x86, (byte) 0x81, 0x01});
        // 放一个 8 KiB 的 Void 元素在 Info 前面，验证跨前缀按需 Range 跳过
        byte[] voidEl = ebmlElement(0xEC, new byte[8192]);
        byte[] segment = ebmlElement(0x18538067, concat(voidEl, info));
        byte[] file = concat(ebmlHeader, segment);
        byte[] prefix = Arrays.copyOf(file, 4096);

        AtomicInteger calls = new AtomicInteger();
        Long duration = MediaDurationProbe.probe("video/webm", file.length, prefix, (off, len) -> {
            calls.incrementAndGet();
            return Arrays.copyOfRange(file, (int) off, (int) off + len);
        });

        assertThat(duration).isEqualTo(120_000L);
        assertThat(calls.get()).isEqualTo(1);
    }

    @Test
    void flacExtractsExactDurationFromFortyTwoBytePrefix() throws Exception {
        // 48 kHz, 9_600_000 samples = 200_000 ms (3m20s)
        byte[] flac = buildFlacHeader(48_000, 9_600_000L);

        AtomicInteger calls = new AtomicInteger();
        Long duration = MediaDurationProbe.probe("audio/flac", 50_000_000L, flac, (off, len) -> {
            calls.incrementAndGet();
            return null;
        });

        assertThat(duration).isEqualTo(200_000L);
        assertThat(calls.get()).isZero();
    }

    @Test
    void wavHandlesLeadingMetadataChunkAndComputesDuration() throws Exception {
        // 44100 Hz, stereo, 16-bit -> byteRate = 176400 B/s; 10s = 1_764_000 bytes
        byte[] fmtPayload = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
                .putShort((short) 1).putShort((short) 2).putInt(44_100).putInt(176_400)
                .putShort((short) 4).putShort((short) 16).array();
        byte[] listChunk = wavChunk("LIST", new byte[6000]);
        byte[] fmtChunk = wavChunk("fmt ", fmtPayload);
        byte[] dataHeader = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                .put("data".getBytes(StandardCharsets.ISO_8859_1)).putInt(1_764_000).array();
        byte[] headerAll = concat(
                "RIFF".getBytes(StandardCharsets.ISO_8859_1),
                ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(4 + listChunk.length + fmtChunk.length + 8 + 1_764_000).array(),
                "WAVE".getBytes(StandardCharsets.ISO_8859_1),
                listChunk, fmtChunk, dataHeader
        );
        long fileSize = headerAll.length + 1_764_000L;
        byte[] prefix = Arrays.copyOf(headerAll, 4096);

        AtomicInteger calls = new AtomicInteger();
        Long duration = MediaDurationProbe.probe("audio/wav", fileSize, prefix, (off, len) -> {
            calls.incrementAndGet();
            byte[] slice = new byte[len];
            for (int i = 0; i < len && off + i < headerAll.length; i++) {
                slice[i] = headerAll[(int) (off + i)];
            }
            return slice;
        });

        assertThat(duration).isEqualTo(10_000L);
        assertThat(calls.get()).isEqualTo(1);
    }

    @Test
    void oggOpusSubtractsPreSkipAndReadsOnlyTailRange() throws Exception {
        // Opus 固定 48 kHz，preSkip = 312，末页 granule = 48_000 * 65 + 312 -> 65_000 ms
        ByteBuffer opusHead = ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN);
        opusHead.put("OpusHead".getBytes(StandardCharsets.ISO_8859_1));
        opusHead.put((byte) 1).put((byte) 2).putShort((short) 312).putInt(48_000);
        byte[] bosPage = oggPage(0x02, 0L, 0x12345678, 0, opusHead.array());
        byte[] eosPage = oggPage(0x04, 48_000L * 65L + 312L, 0x12345678, 99, new byte[20]);

        long fileSize = 2_000_000L;
        byte[] prefix = Arrays.copyOf(bosPage, 4096);
        long eosOffset = fileSize - eosPage.length;

        AtomicInteger calls = new AtomicInteger();
        Long duration = MediaDurationProbe.probe("audio/ogg", fileSize, prefix, (off, len) -> {
            calls.incrementAndGet();
            byte[] slice = new byte[len];
            for (int i = 0; i < len; i++) {
                long pos = off + i;
                if (pos >= eosOffset && pos < fileSize) slice[i] = eosPage[(int) (pos - eosOffset)];
            }
            return slice;
        });

        assertThat(duration).isEqualTo(65_000L);
        assertThat(calls.get()).isEqualTo(1);
    }

    @Test
    void oggVorbisAndTheoraComputeDurationFromBosAndTail() throws Exception {
        ByteBuffer vorbisHead = ByteBuffer.allocate(30).order(ByteOrder.LITTLE_ENDIAN);
        vorbisHead.put((byte) 0x01).put("vorbis".getBytes(StandardCharsets.ISO_8859_1));
        vorbisHead.putInt(0).put((byte) 2).putInt(44_100);
        byte[] bos = oggPage(0x02, 0L, 42, 0, vorbisHead.array());
        byte[] eos = oggPage(0x04, 44_100L * 30L, 42, 10, new byte[12]);
        byte[] vorbisFile = concat(bos, eos);
        assertThat(MediaDurationProbe.probe("audio/ogg", vorbisFile.length, vorbisFile, null)).isEqualTo(30_000L);

        // Theora-only .ogv：30 fps, kfgshift = 6, keyframe = 240, interframe = 60 -> 300 帧 = 10_000 ms
        ByteBuffer theoraHead = ByteBuffer.allocate(42).order(ByteOrder.BIG_ENDIAN);
        theoraHead.put((byte) 0x80).put("theora".getBytes(StandardCharsets.ISO_8859_1));
        theoraHead.position(22);
        theoraHead.putInt(30).putInt(1);
        theoraHead.position(40);
        theoraHead.put((byte) 0x00).put((byte) (6 << 5)); // kfgshift = 6 -> 高 2 位 00，低 3 位 110
        long granule = (240L << 6) | 60L;
        byte[] theoraFile = concat(
                oggPage(0x02, 0L, 77, 0, theoraHead.array()),
                oggPage(0x04, granule, 77, 5, new byte[12])
        );
        assertThat(MediaDurationProbe.probe("video/ogg", theoraFile.length, theoraFile, null)).isEqualTo(10_000L);
    }

    @Test
    void mp3SkipsLargeEmbeddedCoverArtId3v2AndReadsXingHeader() throws Exception {
        // 120 KiB ID3v2（模拟内嵌高清专辑封面）+ MPEG1 Layer3 44.1kHz 128kbps stereo 帧（含 Xing 帧数 3828 -> 100_000 ms）
        int id3BodySize = 120_000;
        byte[] id3Header = new byte[]{
                'I', 'D', '3', 3, 0, 0,
                (byte) ((id3BodySize >>> 21) & 0x7F),
                (byte) ((id3BodySize >>> 14) & 0x7F),
                (byte) ((id3BodySize >>> 7) & 0x7F),
                (byte) (id3BodySize & 0x7F)
        };
        long audioStart = 10L + id3BodySize;
        byte[] xingFrame = new byte[417]; // 144 * 128000 / 44100 = 417
        xingFrame[0] = (byte) 0xFF;
        xingFrame[1] = (byte) 0xFB; // MPEG1 Layer3, no CRC
        xingFrame[2] = (byte) 0x90; // 128kbps (idx=9), 44100Hz (idx=0), no padding
        xingFrame[3] = (byte) 0x00; // stereo (sideInfo = 32 -> Xing at offset 36)
        System.arraycopy("Xing".getBytes(StandardCharsets.ISO_8859_1), 0, xingFrame, 36, 4);
        ByteBuffer.wrap(xingFrame, 40, 8).putInt(1).putInt(3828); // flags=FRAMES, frames=3828

        long fileSize = audioStart + 1_600_000L;
        byte[] prefix = Arrays.copyOf(id3Header, 4096);

        AtomicInteger calls = new AtomicInteger();
        AtomicLong bytesRead = new AtomicLong();
        Long duration = MediaDurationProbe.probe("audio/mpeg", fileSize, prefix, (off, len) -> {
            calls.incrementAndGet();
            bytesRead.addAndGet(len);
            byte[] slice = new byte[len];
            for (int i = 0; i < len; i++) {
                long pos = off + i;
                if (pos >= audioStart && pos < audioStart + xingFrame.length) {
                    slice[i] = xingFrame[(int) (pos - audioStart)];
                }
            }
            return slice;
        });

        // 3828 * 1152 / 44100 = 99.99673... s -> 99_997 ms
        assertThat(duration).isEqualTo(99_997L);
        assertThat(calls.get()).isEqualTo(1);
        assertThat(bytesRead.get()).isLessThanOrEqualTo(16 * 1024);
    }

    @Test
    void mp3CbrWithoutXingComputesDurationAndHeaderlessVbrDegradesToNull() throws Exception {
        // 4 个连续 128 kbps 44.1 kHz 帧（每帧 417 字节），总长 1_600_000 字节 -> 1_600_000 * 8 / 128_000 = 100s
        byte[] cbrPrefix = new byte[4096];
        for (int f = 0; f < 4; f++) {
            int off = f * 417;
            cbrPrefix[off] = (byte) 0xFF;
            cbrPrefix[off + 1] = (byte) 0xFB;
            cbrPrefix[off + 2] = (byte) 0x90; // 128 kbps
            cbrPrefix[off + 3] = 0x00;
        }
        assertThat(MediaDurationProbe.probe("audio/mpeg", 1_600_000L, cbrPrefix, null)).isEqualTo(100_000L);

        // 第 2 帧切换为 192 kbps -> 裸 VBR，返回 null 避免给假时长
        byte[] vbrPrefix = Arrays.copyOf(cbrPrefix, cbrPrefix.length);
        vbrPrefix[417 + 2] = (byte) 0xB0; // 192 kbps
        assertThat(MediaDurationProbe.probe("audio/mpeg", 1_600_000L, vbrPrefix, null)).isNull();
    }

    @Test
    void adtsAacComputesExactDurationForShortClip() throws Exception {
        // 100 个 ADTS 帧（44.1 kHz，每帧 1024 采样，每帧 32 字节）-> 100 * 1024 / 44100 = 2322 ms
        int frameLen = 32;
        byte[] aac = new byte[100 * frameLen];
        for (int f = 0; f < 100; f++) {
            int off = f * frameLen;
            aac[off] = (byte) 0xFF;
            aac[off + 1] = (byte) 0xF1; // MPEG-4 ADTS, no CRC
            aac[off + 2] = (byte) ((1 << 6) | (4 << 2)); // AAC-LC, 44100Hz (idx=4)
            aac[off + 3] = (byte) ((2 << 6) | ((frameLen >>> 11) & 0x03)); // stereo
            aac[off + 4] = (byte) ((frameLen >>> 3) & 0xFF);
            aac[off + 5] = (byte) (((frameLen & 0x07) << 5) | 0x1F);
            aac[off + 6] = (byte) 0xFC; // 1 raw data block
        }
        assertThat(MediaDurationProbe.probe("audio/aac", aac.length, aac, null)).isEqualTo(2_322L);
    }

    @Test
    void adversarialMp4RespectsHardRangeCallAndByteBudgets() throws Exception {
        long fileSize = 5L * 1024 * 1024 * 1024;
        long hop = 50L * 1024 * 1024; // 每个 free box 跳 50 MiB，共 100 个
        byte[] prefix = ByteBuffer.allocate(4096)
                .putInt(16).put("ftypisom\0\0\0\0".getBytes(StandardCharsets.ISO_8859_1))
                .putInt((int) hop).put("free".getBytes(StandardCharsets.ISO_8859_1))
                .array();

        AtomicInteger calls = new AtomicInteger();
        AtomicLong totalBytes = new AtomicLong();
        Long duration = MediaDurationProbe.probe("video/mp4", fileSize, prefix, (off, len) -> {
            calls.incrementAndGet();
            totalBytes.addAndGet(len);
            return ByteBuffer.allocate(len)
                    .putInt((int) hop).put("free".getBytes(StandardCharsets.ISO_8859_1))
                    .array();
        });

        assertThat(duration).isNull();
        assertThat(calls.get()).isLessThanOrEqualTo(MediaDurationProbe.MAX_RANGE_CALLS);
        assertThat(totalBytes.get()).isLessThanOrEqualTo(MediaDurationProbe.MAX_TOTAL_RANGE_BYTES);
    }

    // ---- 测试容器构造辅助 ----

    private static byte[] isoBox(String type, byte[] payload) {
        return ByteBuffer.allocate(8 + payload.length)
                .putInt(8 + payload.length)
                .put(type.getBytes(StandardCharsets.ISO_8859_1))
                .put(payload)
                .array();
    }

    private static byte[] mvhdV0(int timescale, int duration) {
        byte[] payload = ByteBuffer.allocate(20)
                .putInt(0).putInt(0).putInt(0).putInt(timescale).putInt(duration).array();
        return isoBox("mvhd", payload);
    }

    private static byte[] mvhdV1(long timescale, long duration) {
        byte[] payload = ByteBuffer.allocate(32)
                .putInt(0x01000000).putLong(0).putLong(0).putInt((int) timescale).putLong(duration).array();
        return isoBox("mvhd", payload);
    }

    private static byte[] ebmlElement(int id, byte[] payload) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (id > 0xFFFFFF) out.write((id >>> 24) & 0xFF);
        if (id > 0xFFFF) out.write((id >>> 16) & 0xFF);
        if (id > 0xFF) out.write((id >>> 8) & 0xFF);
        out.write(id & 0xFF);
        int size = payload.length;
        if (size < 0x7F) {
            out.write(0x80 | size);
        } else if (size < 0x3FFF) {
            out.write(0x40 | (size >>> 8));
            out.write(size & 0xFF);
        } else {
            out.write(0x20 | (size >>> 16));
            out.write((size >>> 8) & 0xFF);
            out.write(size & 0xFF);
        }
        out.writeBytes(payload);
        return out.toByteArray();
    }

    private static byte[] buildFlacHeader(long sampleRate, long totalSamples) {
        long packed = ((sampleRate & 0xFFFFFL) << 44) | (1L << 41) | (15L << 36) | (totalSamples & 0xFFFFFFFFFL);
        ByteBuffer buf = ByteBuffer.allocate(42);
        buf.put("fLaC".getBytes(StandardCharsets.ISO_8859_1));
        buf.put((byte) 0x80).put((byte) 0).put((byte) 0).put((byte) 34); // last=1, type=0, len=34
        buf.position(18);
        buf.putLong(packed);
        return buf.array();
    }

    private static byte[] wavChunk(String id, byte[] payload) {
        int pad = payload.length & 1;
        return ByteBuffer.allocate(8 + payload.length + pad).order(ByteOrder.LITTLE_ENDIAN)
                .put(id.getBytes(StandardCharsets.ISO_8859_1))
                .putInt(payload.length)
                .put(payload)
                .array();
    }

    private static byte[] oggPage(int headerType, long granule, int serial, int seq, byte[] payload) {
        ByteBuffer buf = ByteBuffer.allocate(28 + payload.length).order(ByteOrder.LITTLE_ENDIAN);
        buf.put("OggS".getBytes(StandardCharsets.ISO_8859_1));
        buf.put((byte) 0).put((byte) headerType).putLong(granule).putInt(serial).putInt(seq).putInt(0);
        buf.put((byte) 1).put((byte) payload.length).put(payload);
        return buf.array();
    }

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] p : parts) out.writeBytes(p);
        return out.toByteArray();
    }
}
