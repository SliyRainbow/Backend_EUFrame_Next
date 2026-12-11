package com.eypasoft.euframe.common.model;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * 可上传文件的类别，以及每类服务端支持的格式清单。
 *
 * <p>清单里的每种格式，服务端都能按文件头或文本编码核验内容。后台全局格式名单只能在这些格式里勾选——
 * 放行一个服务端核验不了的格式（比如 html、svg 能夹带脚本），等于给存储型 XSS 开门。
 * 要支持新格式，先在上传检查里补上它的内容核验，再加进这里。</p>
 *
 * <p>缺省值是开箱时的规则；上限防止误填出不合理的值——分片上传的会话、每日配额都要按它估算。</p>
 */
public enum UploadCategory {
    /** 所有图片共用的大小规则，包括作品图片、头像与 Banner。 */
    IMAGE("image", megabytes(25), gigabytes(1), List.of(
            format("jpg", "image/jpeg"), format("jpeg", "image/jpeg"), format("png", "image/png"),
            format("gif", "image/gif"), format("webp", "image/webp"))),
    VIDEO("video", gigabytes(5), gigabytes(20), List.of(
            format("mp4", "video/mp4"), format("webm", "video/webm"), format("ogv", "video/ogg"),
            format("mov", "video/quicktime"))),
    AUDIO("audio", gigabytes(1), gigabytes(5), List.of(
            format("mp3", "audio/mpeg"), format("m4a", "audio/mp4"), format("flac", "audio/flac"),
            format("ogg", "audio/ogg"), format("wav", "audio/wav", "audio/x-wav"), format("aac", "audio/aac"))),
    SUBTITLE("subtitle", megabytes(10), megabytes(50), List.of(
            format("vtt", "text/vtt"), format("srt", "application/x-subrip", "text/plain"),
            format("ass", "text/plain", "text/x-ssa"), format("ssa", "text/plain", "text/x-ssa"))),
    LYRICS("lyrics", megabytes(10), megabytes(50), List.of(
            format("lrc", "text/plain"), format("txt", "text/plain"))),
    /** 游戏资源文件 */
    ARCHIVE("archive", gigabytes(2), gigabytes(20), List.of(
            format("zip", "application/zip", "application/x-zip-compressed"),
            format("7z", "application/x-7z-compressed"),
            format("rar", "application/vnd.rar", "application/x-rar-compressed"),
            format("apk", "application/vnd.android.package-archive"))),
    /** 审核台给稿件补的附件（说明文档等） */
    DOCUMENT("document", megabytes(100), gigabytes(1), List.of(
            format("pdf", "application/pdf"), format("txt", "text/plain"))),
    /**
     * 站内小图：头像、横幅、帖子与评论配图、商品评价图、店铺头像、装扮图、主题背景。与作品素材走同一条
     * 分片上传管线（用途 PUBLIC_IMAGE / PRIVATE_IMAGE），复用 IMAGE 的格式与大小规则，完成时另行核对像素尺寸。
     */
    SITE_IMAGE("siteImage", IMAGE.defaultMaxBytes(), IMAGE.ceilingBytes(), IMAGE.formats());

    private static final long MEGABYTE = 1024L * 1024;
    private static final List<String> SUPPORTED_EXTENSIONS = Arrays.stream(values())
            .flatMap(category -> category.defaultExtensions().stream()).distinct().toList();

    private final String key;
    private final long defaultMaxBytes;
    private final long ceilingBytes;
    private final List<Format> formats;

    UploadCategory(String key, long defaultMaxBytes, long ceilingBytes, List<Format> formats) {
        this.key = key;
        this.defaultMaxBytes = defaultMaxBytes;
        this.ceilingBytes = ceilingBytes;
        this.formats = List.copyOf(formats);
    }

    /** 公开设置里的类别键；大小配置为 {@code <key>MaxSizeMb}，SITE_IMAGE 共用 IMAGE 的配置。 */
    public String key() {
        return key;
    }

    public long defaultMaxBytes() {
        return defaultMaxBytes;
    }

    public long ceilingBytes() {
        return ceilingBytes;
    }

    public long ceilingMegabytes() {
        return ceilingBytes / MEGABYTE;
    }

    public List<Format> formats() {
        return formats;
    }

    /** 缺省放行清单里的全部格式 */
    public List<String> defaultExtensions() {
        return formats.stream().map(Format::extension).toList();
    }

    public Optional<Format> format(String extension) {
        if (extension == null) return Optional.empty();
        String normalized = extension.toLowerCase(Locale.ROOT);
        return formats.stream().filter(format -> format.extension().equals(normalized)).findFirst();
    }

    /** 上传检查核出的真实类型是否属于这一类（不看管理员当前放行了哪些，只看清单） */
    public boolean supportsMimeType(String mimeType) {
        return formats.stream().anyMatch(format -> format.mimeTypes().contains(mimeType));
    }

    /**
     * 规范化管理员勾选的扩展名：小写、去重、按清单顺序；有清单外的格式就拒绝。
     *
     * @throws IllegalArgumentException 含清单外的格式
     */
    public List<String> normalizeExtensions(Collection<String> requested) {
        return normalizeExtensions(requested, defaultExtensions());
    }

    /** 全局名单的可选格式，多个类别共用的后缀只出现一次。 */
    public static List<String> supportedExtensions() {
        return SUPPORTED_EXTENSIONS;
    }

    public static List<String> normalizeSupportedExtensions(Collection<String> requested) {
        return normalizeExtensions(requested, SUPPORTED_EXTENSIONS);
    }

    private static List<String> normalizeExtensions(Collection<String> requested, List<String> supported) {
        Set<String> wanted = new LinkedHashSet<>();
        List<String> unknown = new ArrayList<>();
        for (String extension : requested) {
            String normalized = extension == null ? "" : extension.trim().toLowerCase(Locale.ROOT);
            if (normalized.startsWith(".")) normalized = normalized.substring(1);
            if (supported.contains(normalized)) wanted.add(normalized);
            else unknown.add(extension);
        }
        if (!unknown.isEmpty()) throw new IllegalArgumentException(String.join("、", unknown));
        return supported.stream().filter(wanted::contains).toList();
    }

    /**
     * 管理员以 MB 为单位填的上限换成字节。
     *
     * @throws IllegalArgumentException 不在 1 MB 到上限之间
     */
    public long maxBytesFromMegabytes(long megabytes) {
        if (megabytes < 1 || megabytes > ceilingMegabytes()) {
            throw new IllegalArgumentException("1 到 " + ceilingMegabytes() + " MB");
        }
        return megabytes * MEGABYTE;
    }

    public static Optional<UploadCategory> fromKey(String key) {
        for (UploadCategory category : values()) {
            if (category.key.equals(key)) return Optional.of(category);
        }
        return Optional.empty();
    }

    /** 文件名的扩展名（小写）；没有或不像扩展名（超过 10 位、含符号）时返回空串 */
    public static String extensionOf(String filename) {
        if (filename == null) return "";
        int dot = filename.lastIndexOf('.');
        if (dot < 0 || dot == filename.length() - 1) return "";
        String extension = filename.substring(dot + 1).toLowerCase(Locale.ROOT);
        return extension.matches("[a-z0-9]{1,10}") ? extension : "";
    }

    /** 给人看的大小：整 GB 写 GB，其余写 MB */
    public static String sizeLabel(long bytes) {
        long megabytes = Math.max(1, bytes / MEGABYTE);
        return megabytes % 1024 == 0 ? megabytes / 1024 + " GB" : megabytes + " MB";
    }

    private static long megabytes(long value) {
        return value * MEGABYTE;
    }

    private static long gigabytes(long value) {
        return value * 1024 * MEGABYTE;
    }

    private static Format format(String extension, String... mimeTypes) {
        return new Format(extension, List.of(mimeTypes));
    }

    /**
     * @param mimeTypes 服务端认可的类型，第一个是规范类型：上传会话按扩展名记它，不信浏览器报的类型
     *                  （Windows 上 .7z、.lrc 这类文件浏览器常给空串或 application/octet-stream）
     */
    public record Format(String extension, List<String> mimeTypes) {
        public Format {
            mimeTypes = List.copyOf(mimeTypes);
            if (mimeTypes.isEmpty()) throw new IllegalArgumentException("format needs a MIME type");
        }

        public String canonicalMimeType() {
            return mimeTypes.getFirst();
        }
    }
}
