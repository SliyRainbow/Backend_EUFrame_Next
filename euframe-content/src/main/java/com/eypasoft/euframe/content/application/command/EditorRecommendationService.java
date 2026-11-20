package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.port.in.ManageEditorRecommendationUseCase;
import com.eypasoft.euframe.content.application.port.out.EditorRecommendationStore;
import com.eypasoft.euframe.content.application.query.EditorRecommendationView;
import org.springframework.cache.annotation.CacheConfig;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Caching;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@CacheConfig(cacheResolver = "revisionCacheResolver")
public class EditorRecommendationService implements ManageEditorRecommendationUseCase {
    private final EditorRecommendationStore store;

    public EditorRecommendationService(EditorRecommendationStore store) { this.store = store; }

    @Override
    @Transactional(readOnly = true)
    public EditorRecommendationView get(long articleId) {
        return store.find(articleId).orElseThrow(() -> new BusinessException(404, "作品不存在或已删除"));
    }

    @Override
    @Transactional
    @Caching(evict = {
            @CacheEvict(cacheNames = "content-article", key = "#articleId"),
            @CacheEvict(cacheNames = "content-feed", allEntries = true)
    })
    public EditorRecommendationView update(long articleId, String text, long expectedVersion, long editorId) {
        if (editorId <= 0) throw new BusinessException(401, "请先登录");
        if (text == null || text.length() > 300) throw new BusinessException("推荐语不能超过 300 字");
        if (expectedVersion < 0) throw new BusinessException("作品版本无效");
        String normalized = text.strip().replaceAll("\\s+", " ");
        get(articleId);
        if (store.update(articleId, normalized, expectedVersion, editorId) != 1) {
            throw new BusinessException(409, "作品已更新，请刷新后重新编辑推荐语");
        }
        return new EditorRecommendationView(Long.toString(articleId), normalized, expectedVersion + 1);
    }
}
