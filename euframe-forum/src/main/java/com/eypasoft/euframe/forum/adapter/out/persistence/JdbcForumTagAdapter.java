package com.eypasoft.euframe.forum.adapter.out.persistence;

import com.eypasoft.euframe.forum.application.port.out.ForumTagPersistencePort;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Repository
public class JdbcForumTagAdapter implements ForumTagPersistencePort {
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
            grouped.computeIfAbsent(rs.getLong("topic_id"), k -> new java.util.ArrayList<>())
                    .add(new LabelRecord(rs.getLong("id"), rs.getString("kind"), rs.getString("name")));
        });
        return grouped;
    }
}
