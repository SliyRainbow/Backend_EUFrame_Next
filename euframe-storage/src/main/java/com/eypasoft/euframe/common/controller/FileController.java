package com.eypasoft.euframe.common.controller;

import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.common.service.BusinessClock;
import com.eypasoft.euframe.common.service.StorageService;
import com.eypasoft.euframe.common.utils.ImageMetadataInspector;
import com.eypasoft.euframe.common.utils.RateLimiter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Slf4j
@RestController
@RequestMapping("/api/file")
public class FileController {

    private static final Map<String, Set<String>> ALLOWED_IMAGE_TYPES = Map.of(
            "jpg", Set.of("image/jpeg"),
            "jpeg", Set.of("image/jpeg"),
            "png", Set.of("image/png"),
            "gif", Set.of("image/gif"),
            "webp", Set.of("image/webp")
    );
    private static final long MAX_FILE_SIZE = 5L * 1024 * 1024;
    private static final long MAX_PIXELS = 40_000_000L;
    private static final int MAX_DIMENSION = 12_000;

    private final StorageService storageService;
    /** 上传目录按日期分桶，用业务时区保证与站点其它「按天」口径一致。 */
    private final BusinessClock clock;
    private final RateLimiter rateLimiter;

    public FileController(StorageService storageService, RateLimiter rateLimiter, BusinessClock clock) {
        this.storageService = storageService;
        this.clock = clock;
        this.rateLimiter = rateLimiter;
    }

    @PostMapping("/upload")
    public Result<String> upload(@RequestParam("file") MultipartFile file) {
        Long userId = currentUserId();
        if (userId != null && !rateLimiter.tryAcquire("upload:image:user:" + userId, 20, 60)) {
            return Result.error(429, "上传过于频繁，请稍后再试");
        }
        if (file == null || file.isEmpty()) return Result.error("文件不能为空");
        if (file.getSize() > MAX_FILE_SIZE) return Result.error(413, "图片超过 5MB 限制");

        String extension = extractSafeExtension(file.getOriginalFilename());
        if (extension == null) return Result.error("仅支持 JPG、PNG、GIF、WebP 图片");
        if (!ALLOWED_IMAGE_TYPES.get(extension).contains(file.getContentType())) {
            return Result.error("图片 MIME 类型与扩展名不匹配");
        }

        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException e) {
            log.warn("读取上传图片失败", e);
            return Result.error("无法读取上传图片");
        }
        if (!hasExpectedSignature(bytes, extension)) return Result.error("图片内容格式不正确");

        ImageMetadataInspector.Dimensions dimensions = ImageMetadataInspector.dimensions(bytes, extension);
        if (dimensions == null) return Result.error("无法识别图片尺寸");
        if (dimensions.width() > MAX_DIMENSION
                || dimensions.height() > MAX_DIMENSION
                || dimensions.pixels() > MAX_PIXELS) {
            return Result.error(413, "图片尺寸过大");
        }

        try {
            String folderPath = clock.today().format(DateTimeFormatter.ofPattern("yyyy/MM/dd"));
            String fileName = UUID.randomUUID() + "." + extension;
            String fileUrl = storageService.upload(file, folderPath, fileName);
            log.info("图片上传成功 path={}/{} size={} dimensions={}x{}",
                    folderPath, fileName, file.getSize(), dimensions.width(), dimensions.height());
            return Result.success(fileUrl);
        } catch (Exception e) {
            log.error("图片上传失败 size={} ext={}", file.getSize(), extension, e);
            return Result.error("上传失败，请稍后重试");
        }
    }

    private Long currentUserId() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()) return null;
        return authentication.getPrincipal() instanceof AuthenticatedUser user ? user.getId() : null;
    }

    private String extractSafeExtension(String filename) {
        if (filename == null || filename.isBlank()) return null;
        if (filename.contains("/") || filename.contains("\\") || filename.contains("..")) return null;
        int dot = filename.lastIndexOf('.');
        if (dot < 0 || dot == filename.length() - 1) return null;
        String extension = filename.substring(dot + 1).toLowerCase();
        return ALLOWED_IMAGE_TYPES.containsKey(extension) ? extension : null;
    }

    private boolean hasExpectedSignature(byte[] header, String extension) {
        return switch (extension) {
            case "jpg", "jpeg" -> header.length >= 3
                    && unsigned(header[0]) == 0xFF && unsigned(header[1]) == 0xD8 && unsigned(header[2]) == 0xFF;
            case "png" -> header.length >= 8
                    && unsigned(header[0]) == 0x89 && header[1] == 'P' && header[2] == 'N' && header[3] == 'G'
                    && unsigned(header[4]) == 0x0D && unsigned(header[5]) == 0x0A
                    && unsigned(header[6]) == 0x1A && unsigned(header[7]) == 0x0A;
            case "gif" -> header.length >= 6
                    && header[0] == 'G' && header[1] == 'I' && header[2] == 'F' && header[3] == '8'
                    && (header[4] == '7' || header[4] == '9') && header[5] == 'a';
            case "webp" -> header.length >= 12
                    && header[0] == 'R' && header[1] == 'I' && header[2] == 'F' && header[3] == 'F'
                    && header[8] == 'W' && header[9] == 'E' && header[10] == 'B' && header[11] == 'P';
            default -> false;
        };
    }

    private int unsigned(byte value) {
        return value & 0xFF;
    }
}
