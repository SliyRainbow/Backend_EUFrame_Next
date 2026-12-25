package com.eypasoft.euframe.engagement.collection.adapter.out.persistence;

import com.eypasoft.euframe.engagement.api.CollectedArticleQuery.CollectedArticle;
import com.eypasoft.euframe.engagement.collection.application.port.out.CollectionPersistencePort;
import com.eypasoft.euframe.engagement.collection.domain.CollectionVisibility;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

@Repository
public class JdbcCollectionPersistenceAdapter implements CollectionPersistencePort {
    private final NamedParameterJdbcTemplate jdbc;

    public JdbcCollectionPersistenceAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public CollectionVisibility defaultVisibility(long ownerId) {
        return jdbc.query("""
                SELECT visibility FROM collection.user_collection
                WHERE owner_id = :ownerId AND is_default
                """, Map.of("ownerId", ownerId),
                (rs, rowNumber) -> "PUBLIC".equals(rs.getString("visibility"))
                        ? CollectionVisibility.PUBLIC : CollectionVisibility.PRIVATE)
                .stream().findFirst().orElse(CollectionVisibility.PRIVATE);
    }

    @Override
    public void setDefaultVisibility(long ownerId, CollectionVisibility visibility) {
        jdbc.update("""
                INSERT INTO collection.user_collection (owner_id, name, description, visibility, is_default)
                VALUES (:ownerId,
                    CASE WHEN EXISTS (
                        SELECT 1 FROM collection.user_collection
                        WHERE owner_id = :ownerId AND lower(name) = lower('默认收藏夹')
                    ) THEN '默认收藏夹 #' || :ownerId ELSE '默认收藏夹' END,
                    '系统默认收藏夹', :visibility, TRUE)
                ON CONFLICT (owner_id) WHERE is_default
                DO UPDATE SET visibility = EXCLUDED.visibility, updated_at = CURRENT_TIMESTAMP,
                              version = collection.user_collection.version + 1
                """, Map.of("ownerId", ownerId, "visibility", visibility.name()));
    }

    @Override
    public boolean isInDefaultCollection(long articleId, long actorId) {
        Boolean collected = jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1
                    FROM collection.user_collection c
                    JOIN collection.collection_article ca ON ca.collection_id = c.id
                    WHERE c.owner_id = :actorId AND c.is_default AND ca.article_id = :articleId
                )
                """, Map.of("articleId", articleId, "actorId", actorId), Boolean.class);
        return Boolean.TRUE.equals(collected);
    }

    @Override
    @Transactional
    public boolean addToDefaultCollection(long articleId, long actorId) {
        return jdbc.update("""
                WITH default_collection AS (
                    INSERT INTO collection.user_collection (
                        owner_id, name, description, visibility, is_default
                    ) VALUES (
                        :actorId,
                        CASE WHEN EXISTS (
                            SELECT 1 FROM collection.user_collection
                            WHERE owner_id = :actorId AND lower(name) = lower('默认收藏夹')
                        ) THEN '默认收藏夹 #' || :actorId ELSE '默认收藏夹' END,
                        '系统默认收藏夹', 'PRIVATE', TRUE
                    )
                    ON CONFLICT (owner_id) WHERE is_default
                    DO UPDATE SET owner_id = EXCLUDED.owner_id
                    RETURNING id
                ), inserted AS (
                    INSERT INTO collection.collection_article (collection_id, article_id, added_by)
                    SELECT id, :articleId, :actorId FROM default_collection
                    ON CONFLICT (collection_id, article_id) DO NOTHING
                    RETURNING 1
                )
                INSERT INTO content.article_stat (article_id, favorite_count)
                SELECT :articleId, 1 FROM inserted
                ON CONFLICT (article_id) DO UPDATE
                SET favorite_count = content.article_stat.favorite_count + 1, updated_at = CURRENT_TIMESTAMP
                """, Map.of("articleId", articleId, "actorId", actorId)) > 0;
    }

    @Override
    @Transactional
    public boolean removeFromDefaultCollection(long articleId, long actorId) {
        return jdbc.update("""
                WITH deleted AS (
                    DELETE FROM collection.collection_article ca
                    USING collection.user_collection c
                    WHERE ca.collection_id = c.id
                      AND c.owner_id = :actorId AND c.is_default
                      AND ca.article_id = :articleId
                    RETURNING 1
                )
                UPDATE content.article_stat
                SET favorite_count = GREATEST(0, favorite_count - 1), updated_at = CURRENT_TIMESTAMP
                WHERE article_id = :articleId AND EXISTS (SELECT 1 FROM deleted)
                """, Map.of("articleId", articleId, "actorId", actorId)) > 0;
    }

    /** 收藏夹按 owner_id 走 uk_user_collection_name 的前缀，夹内作品走主键前缀；一个人的收藏量级不需要额外索引。 */
    @Override
    public List<CollectedArticle> findRecentlyCollected(long ownerId, int limit) {
        return jdbc.query("""
                SELECT ca.article_id, max(ca.created_at) AS collected_at
                FROM collection.user_collection c
                JOIN collection.collection_article ca ON ca.collection_id = c.id
                WHERE c.owner_id = :ownerId
                GROUP BY ca.article_id
                ORDER BY collected_at DESC, ca.article_id DESC
                LIMIT :limit
                """, Map.of("ownerId", ownerId, "limit", limit),
                (rs, rowNumber) -> new CollectedArticle(
                        rs.getLong("article_id"), rs.getObject("collected_at", OffsetDateTime.class).toInstant()));
    }
}
