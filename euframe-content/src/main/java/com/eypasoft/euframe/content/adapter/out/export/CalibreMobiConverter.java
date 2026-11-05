package com.eypasoft.euframe.content.adapter.out.export;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

/** Calibre runs against a local, sanitized EPUB; no shell or user-supplied command arguments. */
@Component
public class CalibreMobiConverter {
    private final String executable;

    public CalibreMobiConverter(@Value("${app.content.literature-export.converter:${EUFRAME_EBOOK_CONVERTER:ebook-convert}}") String executable) {
        this.executable = executable;
    }

    public void convert(Path epub, Path mobi) throws IOException {
        Process process = new ProcessBuilder(executable, epub.toString(), mobi.toString(), "--mobi-file-type", "both")
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        try {
            if (!process.waitFor(60, TimeUnit.SECONDS)) throw new IOException("MOBI conversion timed out");
            if (process.exitValue() != 0) throw new IOException("MOBI conversion failed: " + process.exitValue());
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new IOException("MOBI conversion interrupted", error);
        } finally {
            if (process.isAlive()) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
                try { process.waitFor(5, TimeUnit.SECONDS); }
                catch (InterruptedException error) { Thread.currentThread().interrupt(); }
            }
        }
    }
}
