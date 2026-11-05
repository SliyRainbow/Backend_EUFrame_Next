package com.eypasoft.euframe.content.application.port.in;

import com.eypasoft.euframe.content.application.query.GeneratedLiteratureFile;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.content.domain.model.LiteratureExportFormat;

public interface ExportLiteratureUseCase {
    GeneratedLiteratureFile export(long articleId, Long viewerId, ContentRating rating, LiteratureExportFormat format);
}
