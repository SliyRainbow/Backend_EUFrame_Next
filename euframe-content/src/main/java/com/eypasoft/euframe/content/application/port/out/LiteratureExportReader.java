package com.eypasoft.euframe.content.application.port.out;

import com.eypasoft.euframe.content.application.query.LiteratureExportBook;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import java.util.Optional;

public interface LiteratureExportReader {
    Optional<LiteratureExportBook> read(long articleId, Long viewerId, ContentRating rating, long maxBodyBytes);
}
