package com.eypasoft.euframe.engagement.collection.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.security.AuthenticatedPrincipals;
import com.eypasoft.euframe.engagement.collection.application.port.in.CollectionFolderUseCase;
import com.eypasoft.euframe.engagement.collection.application.port.out.ArticleCollectionAccessPort;
import com.eypasoft.euframe.engagement.collection.application.port.out.CollectionChangePort;
import com.eypasoft.euframe.engagement.collection.application.port.out.CollectionPersistencePort;
import com.eypasoft.euframe.engagement.collection.domain.CollectionFolder;
import com.eypasoft.euframe.engagement.collection.domain.CollectionVisibility;
import org.springframework.cache.annotation.CacheConfig;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@CacheConfig(cacheResolver = "revisionCacheResolver")
public class CollectionFolderService implements CollectionFolderUseCase {
    private static final int MAX_NAME_LENGTH = 100;
    private static final int MAX_DESCRIPTION_LENGTH = 500;

    private final CollectionPersistencePort persistence;
    private final ArticleCollectionAccessPort access;
    private final CollectionChangePort collectionChanges;

    public CollectionFolderService(
            CollectionPersistencePort persistence,
            ArticleCollectionAccessPort access,
            CollectionChangePort collectionChanges
    ) {
        this.persistence = persistence;
        this.access = access;
        this.collectionChanges = collectionChanges;
    }

    @Override
    public List<CollectionFolder> listMine(long actorId) {
        AuthenticatedPrincipals.requireActorId(actorId);
        List<CollectionFolder> folders = persistence.listFolders(actorId, false);
        if (folders.stream().anyMatch(CollectionFolder::isDefault)) {
            return folders;
        }
        persistence.ensureDefaultCollection(actorId);
        return persistence.listFolders(actorId, false);
    }

    @Override
    @Transactional(readOnly = true)
    public List<CollectionFolder> listByOwner(long ownerId, Long viewerId) {
        if (ownerId <= 0) throw new BusinessException(400, "用户编号无效");
        boolean publicOnly = viewerId == null || viewerId != ownerId;
        return persistence.listFolders(ownerId, publicOnly);
    }

    @Override
    @Transactional
    public CollectionFolder create(long actorId, String name, String description, CollectionVisibility visibility) {
        AuthenticatedPrincipals.requireActorId(actorId);
        String normalizedName = normalizeName(name);
        String normalizedDescription = normalizeDescription(description);
        CollectionVisibility targetVisibility = visibility == null ? CollectionVisibility.PRIVATE : visibility;
        try {
            return persistence.createFolder(actorId, normalizedName, normalizedDescription, targetVisibility);
        } catch (DuplicateKeyException exception) {
            throw new BusinessException(409, "收藏夹名称已存在");
        }
    }

    @Override
    @Transactional
    public CollectionFolder update(long actorId, long collectionId, String name, String description, CollectionVisibility visibility) {
        AuthenticatedPrincipals.requireActorId(actorId);
        if (collectionId <= 0) throw new BusinessException(404, "收藏夹不存在");
        if (name == null && description == null && visibility == null) {
            throw new BusinessException(400, "请至少提供一个需要更新的字段");
        }
        String normalizedName = name == null ? null : normalizeName(name);
        String normalizedDescription = description == null ? null : normalizeDescription(description);
        try {
            return persistence.updateFolder(actorId, collectionId, normalizedName, normalizedDescription, visibility)
                    .orElseThrow(() -> new BusinessException(404, "收藏夹不存在"));
        } catch (DuplicateKeyException exception) {
            throw new BusinessException(409, "收藏夹名称已存在");
        }
    }

    @Override
    @Transactional
    public boolean delete(long actorId, long collectionId) {
        AuthenticatedPrincipals.requireActorId(actorId);
        if (collectionId <= 0) throw new BusinessException(404, "收藏夹不存在");
        CollectionFolder existing = persistence.findOwnedFolder(actorId, collectionId)
                .orElseThrow(() -> new BusinessException(404, "收藏夹不存在"));
        if (existing.isDefault()) {
            throw new BusinessException(400, "默认收藏夹不可删除");
        }
        List<Long> removedArticles = persistence.deleteCustomFolder(actorId, collectionId);
        if (!removedArticles.isEmpty()) {
            collectionChanges.collectionChanged(actorId);
        }
        return true;
    }

    @Override
    @Transactional
    @CacheEvict(cacheNames = "content-article", key = "#articleId")
    public boolean addArticle(long actorId, long collectionId, long articleId) {
        AuthenticatedPrincipals.requireActorId(actorId);
        if (articleId <= 0 || !access.canCollect(articleId, actorId)) {
            throw new BusinessException(404, "文章不存在或不可收藏");
        }
        if (collectionId <= 0 || persistence.findOwnedFolder(actorId, collectionId).isEmpty()) {
            throw new BusinessException(404, "收藏夹不存在");
        }
        if (persistence.addArticleToCollection(collectionId, articleId, actorId)) {
            collectionChanges.collectionChanged(actorId);
        }
        return true;
    }

    @Override
    @Transactional
    @CacheEvict(cacheNames = "content-article", key = "#articleId")
    public boolean removeArticle(long actorId, long collectionId, long articleId) {
        AuthenticatedPrincipals.requireActorId(actorId);
        if (articleId <= 0) {
            throw new BusinessException(404, "文章不存在或不可收藏");
        }
        if (collectionId <= 0 || persistence.findOwnedFolder(actorId, collectionId).isEmpty()) {
            throw new BusinessException(404, "收藏夹不存在");
        }
        if (persistence.removeArticleFromCollection(collectionId, articleId, actorId)) {
            collectionChanges.collectionChanged(actorId);
        }
        return false;
    }

    @Override
    @Transactional(readOnly = true)
    public ArticleMembership getArticleMembership(long actorId, long articleId) {
        AuthenticatedPrincipals.requireActorId(actorId);
        if (articleId <= 0 || !access.canCollect(articleId, actorId)) {
            throw new BusinessException(404, "文章不存在或不可收藏");
        }
        List<Long> collectionIds = persistence.findArticleCollectionIds(actorId, articleId);
        return new ArticleMembership(!collectionIds.isEmpty(), collectionIds);
    }

    private static String normalizeName(String name) {
        if (name == null || name.isBlank()) {
            throw new BusinessException(400, "收藏夹名称不能为空");
        }
        String trimmed = name.trim();
        if (trimmed.length() > MAX_NAME_LENGTH) {
            throw new BusinessException(400, "收藏夹名称不能超过 100 个字符");
        }
        return trimmed;
    }

    private static String normalizeDescription(String description) {
        if (description == null) return null;
        String trimmed = description.trim();
        if (trimmed.length() > MAX_DESCRIPTION_LENGTH) {
            throw new BusinessException(400, "收藏夹简介不能超过 500 个字符");
        }
        return trimmed;
    }
}
