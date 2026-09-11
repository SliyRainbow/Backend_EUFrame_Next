package com.eypasoft.euframe.common.service.impl;

import com.eypasoft.euframe.common.service.StorageService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;

@Service
@ConditionalOnProperty(name = "app.storage.type", havingValue = "local", matchIfMissing = true)
public class LocalStorageService implements StorageService {

    @Value("${app.upload.path}")
    private String rootPath;

    @Value("${app.upload.url-prefix}")
    private String urlPrefix;

    @Override
    public String upload(MultipartFile file, String folderPath, String fileName) {
        try {
            // baseDir 必须先 normalize：app.upload.path 默认是 "./uploads/"，getAbsoluteFile()
            // 保留那个 "." 段，而下面的 safeDir 是规范化过的，startsWith 永远为假——
            // 结果是本地存储下任何上传都抛"非法的上传目录"。
            Path baseDir = new File(rootPath).getAbsoluteFile().toPath().normalize();
            // 把 baseDir + folderPath 拼好后做 normalize，再校验仍在 baseDir 之下。
            // 之前直接 new File(baseDir, folderPath) 没有规范化，调用方若传入 "../../etc"
            // 这类路径，文件会被写到上传根目录之外。即便目前 folderPath 由后端按 yyyy/MM/dd
            // 生成，也补上这道防线——上传是高危场景，宁可多检查不能漏。
            Path safeDir = baseDir.resolve(folderPath).normalize();
            if (!safeDir.startsWith(baseDir)) {
                throw new SecurityException("非法的上传目录: " + folderPath);
            }

            // 文件名同样规范化：剥掉路径分隔符，避免 "../foo.png" 写到上层目录
            String safeFileName = sanitizeFileName(fileName);

            File targetDir = safeDir.toFile();
            if (!targetDir.exists()) {
                targetDir.mkdirs();
            }

            File dest = new File(targetDir, safeFileName);
            // 二次确认：dest 必须仍在 baseDir 之下
            if (!dest.toPath().normalize().startsWith(baseDir)) {
                throw new SecurityException("非法的目标路径: " + safeFileName);
            }
            file.transferTo(dest);

            // 返回访问 URL (注意处理路径分隔符)
            String urlPath = folderPath.replace("\\", "/") + "/" + safeFileName;
            return urlPrefix + (urlPrefix.endsWith("/") ? "" : "/") + urlPath;

        } catch (IOException e) {
            throw new RuntimeException("本地文件上传失败", e);
        }
    }

    /**
     * 把不安全的文件名字符剥掉：
     *   - 路径分隔符 / \\
     *   - 路径穿越段 ..
     *   - null / 空名兜底为 "file"
     */
    private String sanitizeFileName(String fileName) {
        if (fileName == null || fileName.isBlank()) return "file";
        String n = Paths.get(fileName).getFileName().toString();
        if (n.contains("..") || n.isBlank()) return "file";
        return n;
    }
}
