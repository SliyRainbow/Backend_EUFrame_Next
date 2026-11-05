package com.eypasoft.euframe.content.domain.model;

public enum LiteratureExportFormat {
    TXT("txt", "text/plain;charset=UTF-8"),
    EPUB("epub", "application/epub+zip"),
    MOBI("mobi", "application/x-mobipocket-ebook");

    private final String extension;
    private final String mimeType;

    LiteratureExportFormat(String extension, String mimeType) {
        this.extension = extension;
        this.mimeType = mimeType;
    }
    public String extension() { return extension; }
    public String mimeType() { return mimeType; }
}
