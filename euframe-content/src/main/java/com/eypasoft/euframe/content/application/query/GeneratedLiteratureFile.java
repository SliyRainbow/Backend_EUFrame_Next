package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.content.domain.model.LiteratureExportFormat;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** The caller closes this private temporary artifact after delivery, including disconnects. */
public record GeneratedLiteratureFile(Path path, String filename, LiteratureExportFormat format) implements AutoCloseable {
    @Override
    public void close() throws IOException {
        Files.deleteIfExists(path);
        Files.deleteIfExists(path.getParent());
    }
}
