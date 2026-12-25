package com.eypasoft.euframe.content.domain.model;

/**
 * 文学作品纯 Java 离线导出格式枚举（仅保留标准 UTF-8 文本与 EPUB 3 电子书，不依赖外部转换进程）。
 */
public enum LiteratureExportFormat {
    TXT("txt", "text/plain;charset=UTF-8"),
    EPUB("epub", "application/epub+zip");

    private final String extension;
    private final String mimeType;

    LiteratureExportFormat(String extension, String mimeType) {
        this.extension = extension;
        this.mimeType = mimeType;
    }

    public String extension() {
        return extension;
    }

    public String mimeType() {
        return mimeType;
    }
}
