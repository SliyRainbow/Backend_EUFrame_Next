package com.eypasoft.euframe.content.application.port.out;

import com.eypasoft.euframe.content.application.query.GeneratedLiteratureFile;
import com.eypasoft.euframe.content.application.query.LiteratureExportBook;
import com.eypasoft.euframe.content.domain.model.LiteratureExportFormat;
import java.io.IOException;

public interface LiteratureFileWriter {
    GeneratedLiteratureFile write(LiteratureExportBook book, String author, LiteratureExportFormat format) throws IOException;
}
