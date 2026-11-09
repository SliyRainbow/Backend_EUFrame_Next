package com.eypasoft.euframe.content.application.port.out;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.content.application.query.DocumentationView;
import java.util.List;
import java.util.Optional;

/** Persistence boundary for documents, categories, aliases, and image references. */
public interface DocumentationStore {
    List<DocumentationView.Category> categories();
    PageResult<DocumentationView.Summary> list(boolean publishedOnly, String keyword, Long categoryId, PageWindow page);
    Optional<DocumentationView.Detail> find(long id);
    Optional<DocumentationView.Detail> published(String slug);
    Optional<String> resolveRoute(String path);
    long save(Long id, DocumentationView.Write write, String publicText, List<Long> imageIds, long operatorId);
    void delete(long id, long version);
    DocumentationView.Category saveCategory(Long id, DocumentationView.CategoryWrite write);
    void deleteCategory(long id, long version);
}
