package com.eypasoft.euframe.common.service;

import org.springframework.web.multipart.MultipartFile;

public interface StorageService {
    /**
     * 上传文件
     * @param file 文件对象
     * @param folderPath 相对文件夹路径 (例如: 2026/01/19)
     * @param fileName 文件名 (例如: uuid.jpg)
     * @return 文件的访问 URL
     */
    String upload(MultipartFile file, String folderPath, String fileName);
}
