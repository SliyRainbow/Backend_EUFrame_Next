package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.port.in.DeleteContentArticleUseCase;
import com.eypasoft.euframe.content.application.port.out.ArticleRevisionPort;
import com.eypasoft.euframe.content.application.port.out.UpdateContentArticlePort;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Caching;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.cache.annotation.CacheConfig;

/**
 * 作者删除作品：软删除，作品行与互动记录留在库里（评论、点赞、审核记录的外键都指着它），
 * 对外一律不可见。修订稿没有意义了，一并删掉。
 */
@Service
@CacheConfig(cacheResolver = "revisionCacheResolver")
public class DeleteContentArticleService implements DeleteContentArticleUseCase {

    private final UpdateContentArticlePort articles;
    private final ArticleRevisionPort revisions;

    public DeleteContentArticleService(UpdateContentArticlePort articles, ArticleRevisionPort revisions) {
        this.articles = articles;
        this.revisions = revisions;
    }

    @Override
    @Transactional
    @Caching(evict = {
            @CacheEvict(cacheNames = "content-article", key = "#articleId"),
            @CacheEvict(cacheNames = "content-feed", allEntries = true)
    })
    public void delete(long articleId, long actorId, long expectedVersion) {
        if (articleId <= 0) throw new BusinessException("文章 ID 无效");
        if (actorId <= 0) throw new BusinessException(401, "请先登录");
        UpdateContentArticlePort.ArticleEditState current = articles.findState(articleId)
                .orElseThrow(() -> new BusinessException(404, "文章不存在"));
        if (current.authorId() != actorId) throw new BusinessException(403, "无权删除他人的文章");
        if (!articles.softDelete(articleId, actorId, expectedVersion)) {
            throw new BusinessException(409, "文章已在别处改过，请刷新后再删除");
        }
        revisions.delete(articleId);
    }
}
