package com.eypasoft.euframe.content.application.port.in;

import com.eypasoft.euframe.content.application.query.EditorRecommendationView;

public interface ManageEditorRecommendationUseCase {
    EditorRecommendationView get(long articleId);
    EditorRecommendationView update(long articleId, String text, long expectedVersion, long editorId);
}
