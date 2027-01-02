package com.eypasoft.euframe.engagement.collection.adapter.out.persistence;

import com.eypasoft.euframe.engagement.api.CollectedArticleQuery.CollectedArticle;
import com.eypasoft.euframe.engagement.collection.application.port.out.CollectionPersistencePort;
import com.eypasoft.euframe.engagement.collection.domain.CollectionFolder;
import com.eypasoft.euframe.engagement.collection.domain.CollectionVisibility;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Repository
public class JdbcCollectionPersistenceAdapter implements CollectionPersistencePort {
    private static final String FOLDER_SELECT = """
            SELECT c.id, c.name, c.description, c.visibility, c.is_default,
                   COUNT(ca.article_id) AS item_count,
                   c.created_at, c.updated_at
            FROM collection.user_collection c
            LEFT JOIN collection.collection_article ca ON ca.collection_id = c.id
            """;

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
                (rs, rowNumber) -> parseVisibility(rs.getString("visibility")))
                .stream().findFirst().orElse(CollectionVisibility.PRIVATE);
    }

    @Override
    @Transactional
    public void setDefaultVisibility(long ownerId, CollectionVisibility visibility) {
        lockDefaultCollection(ownerId);
        int updated = updateDefaultVisibility(ownerId, visibility);
        if (updated > 0) {
            return;
        }
        int inserted = jdbc.update("""
                INSERT INTO collection.user_collection (owner_id, name, description, visibility, is_default)
                VALUES (:ownerId,
                    CASE WHEN EXISTS (
                        SELECT 1 FROM collection.user_collection
                        WHERE owner_id = :ownerId AND lower(name) = lower('默认收藏夹')
                    ) THEN '默认收藏夹 #' || :ownerId ELSE '默认收藏夹' END,
                    '系统默认收藏夹', :visibility, TRUE)
                ON CONFLICT DO NOTHING
                """, Map.of("ownerId", ownerId, "visibility", visibility.name()));
        if (inserted > 0) {
            return;
        }
        if (updateDefaultVisibility(ownerId, visibility) == 0) {
            ensureDefaultCollection(ownerId);
            updateDefaultVisibility(ownerId, visibility);
        }
    }

    @Override
    @Transactional
    public long ensureDefaultCollection(long ownerId) {
        lockDefaultCollection(ownerId);
        Optional<Long> existing = findDefaultCollectionId(ownerId);
        if (existing.isPresent()) {
            return existing.get();
        }
        List<Long> inserted = jdbc.queryForList("""
                INSERT INTO collection.user_collection (
                    owner_id, name, description, visibility, is_default
                ) VALUES (
                    :ownerId,
                    CASE WHEN EXISTS (
                        SELECT 1 FROM collection.user_collection
                        WHERE owner_id = :ownerId AND lower(name) = lower('默认收藏夹')
                    ) THEN '默认收藏夹 #' || :ownerId ELSE '默认收藏夹' END,
                    '系统默认收藏夹', 'PRIVATE', TRUE
                )
                ON CONFLICT DO NOTHING
                RETURNING id
                """, Map.of("ownerId", ownerId), Long.class);
        if (!inserted.isEmpty()) {
            return inserted.getFirst();
        }
        return findDefaultCollectionId(ownerId)
                .orElseGet(() -> insertFallbackDefaultCollection(ownerId));
    }

    @Override
    public List<CollectionFolder> listFolders(long ownerId, boolean publicOnly) {
        String visibilityFilter = publicOnly ? " AND c.visibility = 'PUBLIC'" : "";
        return jdbc.query(FOLDER_SELECT
                + "WHERE c.owner_id = :ownerId" + visibilityFilter + "\n"
                + """
                GROUP BY c.id
                ORDER BY c.is_default DESC, c.created_at ASC, c.id ASC
                """, Map.of("ownerId", ownerId), this::mapFolder);
    }

    @Override
    public Optional<CollectionFolder> findOwnedFolder(long ownerId, long collectionId) {
        return jdbc.query(FOLDER_SELECT + """
                WHERE c.owner_id = :ownerId AND c.id = :collectionId
                GROUP BY c.id
                """, Map.of("ownerId", ownerId, "collectionId", collectionId), this::mapFolder)
                .stream().findFirst();
    }

    @Override
    @Transactional
    public CollectionFolder createFolder(long ownerId, String name, String description, CollectionVisibility visibility) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("ownerId", ownerId)
                .addValue("name", name)
                .addValue("description", description)
                .addValue("visibility", visibility.name());
        return jdbc.queryForObject("""
                INSERT INTO collection.user_collection (owner_id, name, description, visibility, is_default)
                VALUES (:ownerId, :name, :description, :visibility, FALSE)
                RETURNING id, name, description, visibility, is_default,
                          0::bigint AS item_count, created_at, updated_at
                """, params, this::mapFolder);
    }

    @Override
    @Transactional
    public Optional<CollectionFolder> updateFolder(
            long ownerId,
            long collectionId,
            String name,
            String description,
            CollectionVisibility visibility
    ) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("ownerId", ownerId)
                .addValue("collectionId", collectionId)
                .addValue("hasName", name != null)
                .addValue("name", name)
                .addValue("hasDescription", description != null)
                .addValue("description", description)
                .addValue("hasVisibility", visibility != null)
                .addValue("visibility", visibility == null ? null : visibility.name());
        int updated = jdbc.update("""
                UPDATE collection.user_collection
                SET name = CASE WHEN :hasName THEN :name ELSE name END,
                    description = CASE WHEN :hasDescription THEN :description ELSE description END,
                    visibility = CASE WHEN :hasVisibility THEN :visibility ELSE visibility END,
                    updated_at = CURRENT_TIMESTAMP,
                    version = version + 1
                WHERE owner_id = :ownerId AND id = :collectionId
                """, params);
        if (updated == 0) return Optional.empty();
        return findOwnedFolder(ownerId, collectionId);
    }

    @Override
    @Transactional
    public List<Long> deleteCustomFolder(long ownerId, long collectionId) {
        lockOwnerCollections(ownerId);
        return jdbc.queryForList("""
                WITH removed_articles AS (
                    SELECT ca.article_id
                    FROM collection.collection_article ca
                    WHERE ca.collection_id = :collectionId
                ), orphaned_articles AS (
                    SELECT ra.article_id
                    FROM removed_articles ra
                    WHERE NOT EXISTS (
                        SELECT 1
                        FROM collection.collection_article other_ca
                        JOIN collection.user_collection other_c ON other_c.id = other_ca.collection_id
                        WHERE other_c.owner_id = :ownerId
                          AND other_c.id <> :collectionId
                          AND other_ca.article_id = ra.article_id
                    )
                ), deleted_collection AS (
                    DELETE FROM collection.user_collection
                    WHERE id = :collectionId AND owner_id = :ownerId AND NOT is_default
                    RETURNING id
                ), decremented AS (
                    UPDATE content.article_stat s
                    SET favorite_count = GREATEST(0, s.favorite_count - 1), updated_at = CURRENT_TIMESTAMP
                    FROM orphaned_articles oa
                    WHERE s.article_id = oa.article_id
                      AND EXISTS (SELECT 1 FROM deleted_collection)
                    RETURNING s.article_id
                )
                SELECT ra.article_id
                FROM removed_articles ra
                WHERE EXISTS (SELECT 1 FROM deleted_collection)
                """, Map.of("ownerId", ownerId, "collectionId", collectionId), Long.class);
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
        long defaultCollectionId = ensureDefaultCollection(actorId);
        return addArticleToCollection(defaultCollectionId, articleId, actorId);
    }

    @Override
    @Transactional
    public boolean removeFromDefaultCollection(long articleId, long actorId) {
        List<Long> ids = jdbc.queryForList("""
                SELECT id FROM collection.user_collection
                WHERE owner_id = :actorId AND is_default
                """, Map.of("actorId", actorId), Long.class);
        if (ids.isEmpty()) return false;
        return removeArticleFromCollection(ids.getFirst(), articleId, actorId);
    }

    @Override
    @Transactional
    public boolean addArticleToCollection(long collectionId, long articleId, long actorId) {
        lockOwnerCollections(actorId);
        Boolean inserted = jdbc.queryForObject("""
                WITH already_collected AS (
                    SELECT EXISTS (
                        SELECT 1
                        FROM collection.collection_article ca
                        JOIN collection.user_collection c ON c.id = ca.collection_id
                        WHERE c.owner_id = :actorId AND ca.article_id = :articleId
                    ) AS existed
                ), inserted AS (
                    INSERT INTO collection.collection_article (collection_id, article_id, added_by)
                    SELECT c.id, :articleId, :actorId
                    FROM collection.user_collection c
                    WHERE c.id = :collectionId AND c.owner_id = :actorId
                    ON CONFLICT (collection_id, article_id) DO NOTHING
                    RETURNING 1
                ), updated_stat AS (
                    INSERT INTO content.article_stat (article_id, favorite_count)
                    SELECT :articleId, 1
                    FROM inserted, already_collected
                    WHERE NOT already_collected.existed
                    ON CONFLICT (article_id) DO UPDATE
                    SET favorite_count = content.article_stat.favorite_count + 1, updated_at = CURRENT_TIMESTAMP
                    RETURNING 1
                )
                SELECT EXISTS (SELECT 1 FROM inserted)
                """, Map.of("collectionId", collectionId, "articleId", articleId, "actorId", actorId), Boolean.class);
        return Boolean.TRUE.equals(inserted);
    }

    @Override
    @Transactional
    public boolean removeArticleFromCollection(long collectionId, long articleId, long actorId) {
        lockOwnerCollections(actorId);
        Boolean deleted = jdbc.queryForObject("""
                WITH deleted AS (
                    DELETE FROM collection.collection_article ca
                    USING collection.user_collection c
                    WHERE ca.collection_id = c.id
                      AND c.id = :collectionId
                      AND c.owner_id = :actorId
                      AND ca.article_id = :articleId
                    RETURNING ca.collection_id
                ), still_collected AS (
                    SELECT EXISTS (
                        SELECT 1
                        FROM collection.collection_article ca
                        JOIN collection.user_collection c ON c.id = ca.collection_id
                        WHERE c.owner_id = :actorId
                          AND ca.article_id = :articleId
                          AND ca.collection_id <> :collectionId
                    ) AS exists_elsewhere
                ), updated_stat AS (
                    UPDATE content.article_stat
                    SET favorite_count = GREATEST(0, favorite_count - 1), updated_at = CURRENT_TIMESTAMP
                    WHERE article_id = :articleId
                      AND EXISTS (SELECT 1 FROM deleted)
                      AND NOT (SELECT exists_elsewhere FROM still_collected)
                    RETURNING 1
                )
                SELECT EXISTS (SELECT 1 FROM deleted)
                """, Map.of("collectionId", collectionId, "articleId", articleId, "actorId", actorId), Boolean.class);
        return Boolean.TRUE.equals(deleted);
    }

    @Override
    public List<Long> findArticleCollectionIds(long ownerId, long articleId) {
        return jdbc.queryForList("""
                SELECT c.id
                FROM collection.user_collection c
                JOIN collection.collection_article ca ON ca.collection_id = c.id
                WHERE c.owner_id = :ownerId AND ca.article_id = :articleId
                ORDER BY c.is_default DESC, c.created_at ASC, c.id ASC
                """, Map.of("ownerId", ownerId, "articleId", articleId), Long.class);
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

    private void lockDefaultCollection(long ownerId) {
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(CAST(:lockKey AS text), 0))",
                Map.of("lockKey", "collection:default:" + ownerId), resultSet -> null);
    }

    private Optional<Long> findDefaultCollectionId(long ownerId) {
        return jdbc.queryForList("""
                SELECT id FROM collection.user_collection
                WHERE owner_id = :ownerId AND is_default
                """, Map.of("ownerId", ownerId), Long.class).stream().findFirst();
    }

    private long insertFallbackDefaultCollection(long ownerId) {
        List<Long> inserted = jdbc.queryForList("""
                INSERT INTO collection.user_collection (
                    owner_id, name, description, visibility, is_default
                ) VALUES (
                    :ownerId, '默认收藏夹 #' || :ownerId, '系统默认收藏夹', 'PRIVATE', TRUE
                )
                ON CONFLICT DO NOTHING
                RETURNING id
                """, Map.of("ownerId", ownerId), Long.class);
        if (!inserted.isEmpty()) {
            return inserted.getFirst();
        }
        return findDefaultCollectionId(ownerId).orElse(0L);
    }

    private int updateDefaultVisibility(long ownerId, CollectionVisibility visibility) {
        return jdbc.update("""
                UPDATE collection.user_collection
                SET visibility = :visibility, updated_at = CURRENT_TIMESTAMP, version = version + 1
                WHERE owner_id = :ownerId AND is_default
                """, Map.of("ownerId", ownerId, "visibility", visibility.name()));
    }

    private void lockOwnerCollections(long ownerId) {
        jdbc.queryForList("""
                SELECT id FROM collection.user_collection
                WHERE owner_id = :ownerId
                ORDER BY id
                FOR UPDATE
                """, Map.of("ownerId", ownerId), Long.class);
    }

    private CollectionFolder mapFolder(ResultSet rs, int rowNumber) throws SQLException {
        return new CollectionFolder(
                rs.getLong("id"),
                rs.getString("name"),
                rs.getString("description"),
                parseVisibility(rs.getString("visibility")),
                rs.getBoolean("is_default"),
                rs.getLong("item_count"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                rs.getObject("updated_at", OffsetDateTime.class).toInstant()
        );
    }

    private static CollectionVisibility parseVisibility(String raw) {
        return "PUBLIC".equals(raw) ? CollectionVisibility.PUBLIC : CollectionVisibility.PRIVATE;
    }
}
