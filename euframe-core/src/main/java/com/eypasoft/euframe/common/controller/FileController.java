package com.eypasoft.euframe.common.controller;

import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.common.service.StorageService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Set;
import java.util.UUID;

/**
 * 文件上传入口。
 *
 * 安全要点：
 * 1. 文件大小：spring.servlet.multipart.max-file-size 在 yml 限制为 1024MB（应用层硬上限）
 * 2. 文件类型白名单：拒绝可执行 / 脚本类后缀
 * 3. 文件名：完全由后端生成 UUID + 安全后缀，不接受原始文件名（防路径穿越 + XSS）
 * 4. 存储路径：按日期分目录，便于运维清理 / 备份
 *
 * 备注：当前所有上传都需要登录（SecurityConfig 里 anyRequest().permitAll() 但
 * 文件 URL 不具有"私有"语义；如果未来要做"仅自己可见的私有文件"，需要单独的鉴权流程）。
 */
@Slf4j
@RestController
@RequestMapping("/api/file")
public class FileController {

    /**
     * 后缀白名单。覆盖图片 / 视频 / 音频 / 文档常见类型。
     * 不在列表里的（jsp / php / exe / sh / bat / html）一律拒绝。
     */
    private static final Set<String> ALLOWED_EXTENSIONS = Set.of(
            // 图片
            "jpg", "jpeg", "png", "gif", "webp", "svg", "bmp", "ico",
            // 视频
            "mp4", "webm", "mov", "mkv", "avi", "flv", "m3u8", "ts",
            // 音频
            "mp3", "wav", "flac", "aac", "ogg", "m4a",
            // 文档
            "pdf", "txt", "md", "doc", "docx", "xls", "xlsx", "ppt", "pptx",
            // 压缩
            "zip", "rar", "7z", "tar", "gz"
    );

    /** 单文件大小上限：100MB（与 yml 的 1024MB 形成应用层二次校验，普通用户场景足够） */
    private static final long MAX_FILE_SIZE = 100L * 1024 * 1024;

    @Autowired
    private StorageService storageService;

    @PostMapping("/upload")
    public Result<String> upload(@RequestParam("file") MultipartFile file) {
        if (file.isEmpty()) {
            return Result.error("文件不能为空");
        }
        if (file.getSize() > MAX_FILE_SIZE) {
            return Result.error("文件超过 100MB 限制");
        }

        // 安全提取后缀：完全脱离原始文件名，防路径穿越 / 双扩展名（a.jpg.php）
        String originalFilename = file.getOriginalFilename();
        String ext = extractSafeExtension(originalFilename);
        if (ext == null) {
            return Result.error("文件类型不被支持");
        }

        try {
            String folderPath = LocalDate.now().format(DateTimeFormatter.ofPattern("yyyy/MM/dd"));
            String fileName = UUID.randomUUID().toString() + "." + ext;

            String fileUrl = storageService.upload(file, folderPath, fileName);
            log.info("文件上传成功 path={}/{} size={}", folderPath, fileName, file.getSize());
            return Result.success(fileUrl);

        } catch (Exception e) {
            log.error("文件上传失败 size={} ext={}", file.getSize(), ext, e);
            // 不把内部异常 message 泄露给前端
            return Result.error("上传失败，请稍后重试");
        }
    }

    /**
     * 提取小写后缀；不在白名单 / 含路径分隔符 / 多重扩展名（取最后一个） / 空值都返回 null。
     */
    private String extractSafeExtension(String filename) {
        if (filename == null || filename.isBlank()) return null;
        // 防路径穿越：原始文件名不应含目录分隔符
        if (filename.contains("/") || filename.contains("\\") || filename.contains("..")) return null;
        int dot = filename.lastIndexOf('.');
        if (dot < 0 || dot == filename.length() - 1) return null;
        String ext = filename.substring(dot + 1).toLowerCase();
        // 后缀本身只允许字母数字
        if (!ext.matches("[a-z0-9]{1,8}")) return null;
        if (!ALLOWED_EXTENSIONS.contains(ext)) return null;
        return ext;
    }
}
