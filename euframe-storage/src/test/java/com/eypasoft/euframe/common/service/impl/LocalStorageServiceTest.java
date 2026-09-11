package com.eypasoft.euframe.common.service.impl;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 本地存储的落盘与越界防护。
 *
 * 特别盯住"相对根目录"：app.upload.path 默认是 `./uploads/`，规范化前后不一致的话
 * 越界校验会把每一次正常上传都判成非法（本地开发下所有贴图直接 400）。
 */
class LocalStorageServiceTest {

    @TempDir
    Path temp;

    private LocalStorageService service(String rootPath) {
        LocalStorageService service = new LocalStorageService();
        ReflectionTestUtils.setField(service, "rootPath", rootPath);
        ReflectionTestUtils.setField(service, "urlPrefix", "/api/uploads/");
        return service;
    }

    private static MockMultipartFile png() {
        return new MockMultipartFile("file", "probe.png", "image/png", new byte[] { 1, 2, 3 });
    }

    @Test
    void writesTheFileAndReturnsItsPublicUrl() throws IOException {
        String url = service(temp.toString()).upload(png(), "2026/08/26", "a.png");

        assertEquals("/api/uploads/2026/08/26/a.png", url);
        assertTrue(Files.exists(temp.resolve("2026/08/26/a.png")));
    }

    /** 根路径带 `.` 段（配置默认值就是 `./uploads/`）时同样要能落盘。 */
    @Test
    void acceptsARootPathThatNeedsNormalising() {
        String dotted = temp.resolve(".").resolve("nested").toString();

        String url = service(dotted).upload(png(), "2026/08/26", "a.png");

        assertEquals("/api/uploads/2026/08/26/a.png", url);
        assertTrue(Files.exists(temp.resolve("nested/2026/08/26/a.png")));
    }

    @Test
    void refusesToEscapeTheUploadRoot() {
        LocalStorageService service = service(temp.toString());

        assertThrows(SecurityException.class, () -> service.upload(png(), "../outside", "a.png"));
    }

    /** 文件名里的路径段被剥掉，只留下最后一节，不会写到上层目录。 */
    @Test
    void stripsPathSegmentsFromTheFileName() {
        String url = service(temp.toString()).upload(png(), "2026/08/26", "../../evil.png");

        assertEquals("/api/uploads/2026/08/26/evil.png", url);
        assertTrue(Files.exists(temp.resolve("2026/08/26/evil.png")));
    }
}
