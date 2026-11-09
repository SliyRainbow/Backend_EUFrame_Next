package com.eypasoft.euframe.content.application.port.in;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.content.application.query.DocumentationView;

public interface ManageDocumentationUseCase {
    PageResult<DocumentationView.Summary> list(String keyword, Long categoryId, int page, int size);
    DocumentationView.Detail edit(long id);
    DocumentationView.Detail save(Long id, DocumentationView.Write write, long operatorId);
    void delete(long id, long version);
    DocumentationView.Category saveCategory(Long id, DocumentationView.CategoryWrite write);
    void deleteCategory(long id, long version);
}
