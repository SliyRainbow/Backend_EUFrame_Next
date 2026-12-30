package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.api.model.ArticleStatus;
import com.eypasoft.euframe.content.application.port.out.UpdateContentArticlePort;
import org.springframework.cache.annotation.CacheConfig;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Caching;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 创作者单篇作品状态变更：独立事务并失效单篇与信息流缓存，供批量状态接口逐条隔离调用。
 */
@Service
@CacheConfig(cacheResolver = "revisionCacheResolver")
public class TransitionContentArticleStatusService {

    private final UpdateContentArticlePort articles;

    public TransitionContentArticleStatusService(UpdateContentArticlePort articles) {
        this.articles = articles;
    }

    @Transactional
    @Caching(evict = {
            @CacheEvict(cacheNames = "content-article", key = "#articleId"),
            @CacheEvict(cacheNames = "content-feed", allEntries = true)
    })
    public void transitionStatus(long articleId, long actorId, long expectedVersion, ArticleStatus targetStatus) {
        if (articleId <= 0) throw new BusinessException("文章 ID 无效");
        if (actorId <= 0) throw new BusinessException(401, "请先登录");
        if (expectedVersion < 0) throw new BusinessException("expectedVersion 不能为负数");
        validateSupportedTarget(targetStatus);
        UpdateContentArticlePort.ArticleEditState current = articles.findState(articleId)
                .orElseThrow(() -> new BusinessException(404, "文章不存在"));
        if (current.authorId() != actorId) throw new BusinessException(403, "无权操作他人的文章");
        validateTransition(current.status(), targetStatus);
        if (!articles.updateStatus(articleId, actorId, expectedVersion, targetStatus)) {
            throw new BusinessException(409, "文章已在别处改过，请刷新后再操作");
        }
    }

    public static void validateSupportedTarget(ArticleStatus targetStatus) {
        if (targetStatus != ArticleStatus.ARCHIVED && targetStatus != ArticleStatus.DRAFT) {
            throw new BusinessException("批量状态变更仅支持归档（ARCHIVED）或转为草稿（DRAFT）");
        }
    }

    private static void validateTransition(ArticleStatus current, ArticleStatus target) {
        if (current == target) {
            throw new BusinessException(409, "文章已处于目标状态");
        }
        if (target == ArticleStatus.ARCHIVED) {
            if (current == ArticleStatus.IN_REVIEW) {
                throw new BusinessException(409, "审核中的文章不能直接归档，请先撤回草稿");
            }
            return;
        }
        if (target == ArticleStatus.DRAFT && current == ArticleStatus.PUBLISHED) {
            throw new BusinessException(409, "已发布文章不能直接转为草稿，请先归档或提交修订");
        }
    }
}
