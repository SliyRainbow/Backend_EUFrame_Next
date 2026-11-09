package com.eypasoft.euframe.content.application.port.in;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.content.application.query.DocumentationView;
import java.util.List;
import java.util.Optional;

public interface ReadDocumentationUseCase {
    List<DocumentationView.Category> categories();
    PageResult<DocumentationView.Summary> published(String keyword, Long categoryId, int page, int size);
    DocumentationView.Detail read(String slug);
    Optional<String> resolveRoute(String path);
}
