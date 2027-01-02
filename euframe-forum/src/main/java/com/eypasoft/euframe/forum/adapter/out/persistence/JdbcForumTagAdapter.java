package com.eypasoft.euframe.forum.adapter.out.persistence;

import com.eypasoft.euframe.common.utils.SqlLikePatterns;
import com.eypasoft.euframe.forum.application.port.out.ForumTagPersistencePort;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Repository
public class JdbcForumTagAdapter implements ForumTagPersistencePort {
    private static final RowMapper<LockedTagRecord> LOCKED_ROW_MAPPER = (rs, rowNum) -> new LockedTagRecord(
            rs.getLong("id"),
            rs.getString("kind"),
            rs.getString("name"),
            rs.getBoolean("pinned"),
            rs.getLong("usage_count"),
            rs.getTimestamp("created_at").toInstant()
    );

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcForumTagAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional
    public long upsert(String kind, String name, long createdBy) {
        // DO UPDATE 空转是为了让已存在的行也走 RETURNING（DO NOTHING 不返回冲突行）
        Long id = jdbc.queryForObject("""
                INSERT INTO forum.tag (kind, name, created_by)
                VALUES (:kind, :name, :createdBy)
                ON CONFLICT (kind, name) DO UPDATE SET kind = EXCLUDED.kind
                RETURNING id
                """, Map.of("kind", kind, "name", name, "createdBy", createdBy), Long.class);
        return id == null ? 0 : id;
    }

    @Override
    @Transactional
    public List<Long> upsertBatch(List<LabelInput> labels, long createdBy) {
        if (labels == null || labels.isEmpty()) return List.of();
        List<LabelInput> unique = new ArrayList<>(new LinkedHashSet<>(labels));
        Object[] kinds = new Object[unique.size()];
        Object[] names = new Object[unique.size()];
        for (int i = 0; i < unique.size(); i++) {
            kinds[i] = unique.get(i).kind();
            names[i] = unique.get(i).name();
        }
        Map<LabelInput, Long> idsByLabel = new HashMap<>(unique.size());
        // 按 (kind, name) 排序加锁避免并发批量 upsert 死锁，并按调用方去重顺序回填 id
        jdbc.query("""
                INSERT INTO forum.tag (kind, name, created_by)
                SELECT u.kind, u.name, :createdBy
                FROM unnest(:kinds, :names) AS u(kind, name)
                ORDER BY u.kind, u.name
                ON CONFLICT (kind, name) DO UPDATE SET kind = EXCLUDED.kind
                RETURNING id, kind, name
                """, new MapSqlParameterSource()
                .addValue("kinds", new SqlArrayValue("text", kinds))
                .addValue("names", new SqlArrayValue("text", names))
                .addValue("createdBy", createdBy), rs -> {
            idsByLabel.put(new LabelInput(rs.getString("kind"), rs.getString("name")), rs.getLong("id"));
        });
        List<Long> orderedIds = new ArrayList<>(unique.size());
        for (LabelInput label : unique) {
            Long id = idsByLabel.get(label);
            if (id != null) {
                orderedIds.add(id);
            }
        }
        return orderedIds;
    }

    @Override
    @Transactional
    public void bindToTopic(long topicId, Collection<Long> tagIds) {
        if (tagIds == null || tagIds.isEmpty()) return;
        jdbc.update("""
                WITH bound AS (
                    INSERT INTO forum.topic_tag (topic_id, tag_id)
                    SELECT :topicId, id FROM forum.tag WHERE id IN (:tagIds)
                    ON CONFLICT (topic_id, tag_id) DO NOTHING
                    RETURNING tag_id
                )
                UPDATE forum.tag t
                SET usage_count = t.usage_count + 1
                WHERE t.id IN (SELECT tag_id FROM bound)
                """, Map.of("topicId", topicId, "tagIds", tagIds));
    }

    @Override
    @Transactional
    public void unbindAllFromTopic(long topicId) {
        jdbc.update("""
                WITH unbound AS (
                    DELETE FROM forum.topic_tag WHERE topic_id = :topicId
                    RETURNING tag_id
                )
                UPDATE forum.tag t
                SET usage_count = GREATEST(0, t.usage_count - 1)
                WHERE t.id IN (SELECT tag_id FROM unbound)
                """, Map.of("topicId", topicId));
    }

    @Override
    public Map<Long, List<LabelRecord>> listByTopicIds(Collection<Long> topicIds) {
        if (topicIds == null || topicIds.isEmpty()) return Map.of();
        Map<Long, List<LabelRecord>> grouped = new LinkedHashMap<>();
        jdbc.query("""
                SELECT tt.topic_id, g.id, g.kind, g.name
                FROM forum.topic_tag tt
                JOIN forum.tag g ON g.id = tt.tag_id
                WHERE tt.topic_id IN (:topicIds)
                ORDER BY tt.topic_id, CASE g.kind WHEN 'TOPIC' THEN 0 ELSE 1 END, g.id
                """, Map.of("topicIds", topicIds), rs -> {
            grouped.computeIfAbsent(rs.getLong("topic_id"), k -> new ArrayList<>())
                    .add(new LabelRecord(rs.getLong("id"), rs.getString("kind"), rs.getString("name")));
        });
        return grouped;
    }

    @Override
    public long countForAdmin(AdminTagFilter filter, String keyword) {
        MapSqlParameterSource params = new MapSqlParameterSource();
        String where = buildAdminWhereClause(filter, keyword, params);
        Long total = jdbc.queryForObject("SELECT count(*) FROM forum.tag g " + where, params, Long.class);
        return total == null ? 0L : total;
    }

    @Override
    public List<AdminTagRecord> pageForAdmin(AdminTagFilter filter, String keyword, int offset, int limit) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("limit", limit)
                .addValue("offset", offset);
        String where = buildAdminWhereClause(filter, keyword, params);
        List<LockedTagRecord> rows = jdbc.query("""
                SELECT g.id, g.kind, g.name, g.pinned, g.usage_count, g.created_at
                FROM forum.tag g
                """ + where + """
                ORDER BY g.pinned DESC, g.usage_count DESC, g.id DESC
                LIMIT :limit OFFSET :offset
                """, params, LOCKED_ROW_MAPPER);
        return hydratePublishedCounts(rows);
    }

    @Override
    public Optional<AdminTagRecord> findAdminById(long id) {
        List<LockedTagRecord> rows = jdbc.query("""
                SELECT g.id, g.kind, g.name, g.pinned, g.usage_count, g.created_at
                FROM forum.tag g
                WHERE g.id = :id
                """, Map.of("id", id), LOCKED_ROW_MAPPER);
        return hydratePublishedCounts(rows).stream().findFirst();
    }

    @Override
    public Map<Long, LockedTagRecord> lockByIds(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) return Map.of();
        Map<Long, LockedTagRecord> locked = new LinkedHashMap<>();
        jdbc.query("""
                SELECT id, kind, name, pinned, usage_count, created_at
                FROM forum.tag
                WHERE id IN (:ids)
                ORDER BY id
                FOR UPDATE
                """, Map.of("ids", ids), rs -> {
            LockedTagRecord record = LOCKED_ROW_MAPPER.mapRow(rs, 0);
            if (record != null) locked.put(record.id(), record);
        });
        return locked;
    }

    @Override
    public Optional<Long> insertStrict(String kind, String name, boolean pinned, long createdBy) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("kind", kind)
                .addValue("name", name)
                .addValue("pinned", pinned)
                .addValue("createdBy", createdBy);
        List<Long> inserted = jdbc.queryForList("""
                INSERT INTO forum.tag (kind, name, pinned, created_by)
                VALUES (:kind, :name, :pinned, :createdBy)
                ON CONFLICT (kind, name) DO NOTHING
                RETURNING id
                """, params, Long.class);
        return inserted.stream().findFirst();
    }

    @Override
    public boolean existsByKindAndNameExcludingId(String kind, String name, long excludeId) {
        Boolean exists = jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM forum.tag
                    WHERE kind = :kind AND name = :name AND id <> :excludeId
                )
                """, Map.of("kind", kind, "name", name, "excludeId", excludeId), Boolean.class);
        return Boolean.TRUE.equals(exists);
    }

    @Override
    public void updateName(long id, String name) {
        jdbc.update("UPDATE forum.tag SET name = :name WHERE id = :id", Map.of("id", id, "name", name));
    }

    @Override
    public void updatePinned(long id, boolean pinned) {
        jdbc.update("UPDATE forum.tag SET pinned = :pinned WHERE id = :id", Map.of("id", id, "pinned", pinned));
    }

    @Override
    public int mergeInto(long sourceId, long targetId) {
        Map<String, Object> params = Map.of("sourceId", sourceId, "targetId", targetId);
        jdbc.update("""
                INSERT INTO forum.topic_tag (topic_id, tag_id)
                SELECT topic_id, :targetId
                FROM forum.topic_tag
                WHERE tag_id = :sourceId
                ON CONFLICT (topic_id, tag_id) DO NOTHING
                """, params);
        int affected = jdbc.update("DELETE FROM forum.topic_tag WHERE tag_id = :sourceId", params);
        jdbc.update("""
                UPDATE forum.tag
                SET usage_count = (SELECT count(*) FROM forum.topic_tag WHERE tag_id = :targetId)
                WHERE id = :targetId
                """, params);
        jdbc.update("DELETE FROM forum.tag WHERE id = :sourceId", params);
        return affected;
    }

    @Override
    public int deleteWithBindings(long id) {
        Map<String, Object> params = Map.of("id", id);
        int detached = jdbc.update("DELETE FROM forum.topic_tag WHERE tag_id = :id", params);
        jdbc.update("DELETE FROM forum.tag WHERE id = :id", params);
        return detached;
    }

    @Override
    public int purgeUnused() {
        return jdbc.update("""
                DELETE FROM forum.tag g
                WHERE g.pinned = false
                  AND g.usage_count = 0
                  AND NOT EXISTS (SELECT 1 FROM forum.topic_tag tt WHERE tt.tag_id = g.id)
                """, Map.of());
    }

    private List<AdminTagRecord> hydratePublishedCounts(List<LockedTagRecord> rows) {
        if (rows.isEmpty()) return List.of();
        List<Long> nonEmptyIds = rows.stream()
                .filter(row -> row.usageCount() > 0)
                .map(LockedTagRecord::id)
                .toList();
        Map<Long, Long> publishedByTagId = new HashMap<>();
        if (!nonEmptyIds.isEmpty()) {
            jdbc.query("""
                    SELECT tt.tag_id, count(*) AS published_count
                    FROM forum.topic_tag tt
                    JOIN forum.topic t ON t.id = tt.topic_id
                    WHERE tt.tag_id IN (:ids)
                      AND t.status = 'PUBLISHED'
                    GROUP BY tt.tag_id
                    """, Map.of("ids", nonEmptyIds), rs -> {
                publishedByTagId.put(rs.getLong("tag_id"), rs.getLong("published_count"));
            });
        }
        return rows.stream()
                .map(row -> new AdminTagRecord(
                        row.id(),
                        row.kind(),
                        row.name(),
                        row.pinned(),
                        row.usageCount(),
                        publishedByTagId.getOrDefault(row.id(), 0L),
                        row.createdAt()
                ))
                .toList();
    }

    private static String buildAdminWhereClause(AdminTagFilter filter, String keyword, MapSqlParameterSource params) {
        List<String> predicates = new ArrayList<>(3);
        AdminTagFilter effective = filter == null ? AdminTagFilter.TOPIC : filter;
        switch (effective) {
            case TOPIC -> predicates.add("g.kind = 'TOPIC'");
            case TAG -> predicates.add("g.kind = 'TAG'");
            case UNUSED -> {
                predicates.add("g.pinned = false");
                predicates.add("g.usage_count = 0");
                predicates.add("NOT EXISTS (SELECT 1 FROM forum.topic_tag tt WHERE tt.tag_id = g.id)");
            }
        }
        if (keyword != null && !keyword.isBlank()) {
            params.addValue("keyword", "%" + SqlLikePatterns.escape(keyword.trim()) + "%");
            predicates.add("g.name ILIKE :keyword ESCAPE '\\'");
        }
        return "WHERE " + String.join(" AND ", predicates) + "\n";
    }
}
