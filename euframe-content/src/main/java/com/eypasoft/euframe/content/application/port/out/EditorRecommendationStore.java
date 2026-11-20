package com.eypasoft.euframe.content.application.port.out;

import com.eypasoft.euframe.content.application.query.EditorRecommendationView;
import java.util.Optional;

public interface EditorRecommendationStore {
    Optional<EditorRecommendationView> find(long articleId);
    int update(long articleId, String text, long expectedVersion, long editorId);
}
