package com.eypasoft.euframe.forum.adapter.out.persistence;

import com.eypasoft.euframe.forum.application.port.in.ForumHighlightsUseCase.Highlight;
import com.eypasoft.euframe.forum.application.port.in.ForumHighlightsUseCase.Slot;
import com.eypasoft.euframe.forum.application.port.in.ForumHighlightsUseCase.WriteSlot;
import com.eypasoft.euframe.forum.application.port.out.ForumHighlightStore;
import com.eypasoft.euframe.user.api.AccountStandingSql;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Repository
public class JdbcForumHighlightStore implements ForumHighlightStore {
    private static final String AVAILABLE = "t.status = 'PUBLISHED' AND t.view_access = 'PUBLIC'"
            + " AND b.status = 'ACTIVE' AND b.view_access = 'PUBLIC' AND " + AccountStandingSql.inGoodStanding("t.author_id");
    private final NamedParameterJdbcTemplate jdbc;

    public JdbcForumHighlightStore(NamedParameterJdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override
    public List<Highlight> listPublic() {
        return jdbc.query("""
                SELECT t.id, t.title, t.cover_image, b.name AS board_name, h.recommendation
                FROM forum.home_highlight h
                JOIN forum.topic t ON t.id = h.topic_id
                JOIN forum.board b ON b.id = t.board_id
                WHERE h.enabled AND (h.starts_at IS NULL OR h.starts_at <= CURRENT_TIMESTAMP)
                  AND (h.ends_at IS NULL OR h.ends_at > CURRENT_TIMESTAMP) AND %s
                ORDER BY h.position LIMIT 5
                """.formatted(AVAILABLE), Map.of(), (rs, row) -> new Highlight(rs.getString("id"), rs.getString("title"),
                rs.getString("cover_image"), rs.getString("board_name"), rs.getString("recommendation")));
    }

    @Override
    public List<Slot> listSlots(boolean forUpdate) {
        return jdbc.query("""
                SELECT h.*, t.title, t.cover_image, COALESCE((%s), false) AS available
                FROM forum.home_highlight h
                LEFT JOIN forum.topic t ON t.id = h.topic_id
                LEFT JOIN forum.board b ON b.id = t.board_id
                ORDER BY h.position
                """.formatted(AVAILABLE) + (forUpdate ? " FOR UPDATE OF h" : ""), Map.of(), (rs, row) -> {
                    Timestamp starts = rs.getTimestamp("starts_at");
                    Timestamp ends = rs.getTimestamp("ends_at");
                    return new Slot(rs.getInt("position"), rs.getString("topic_id"), rs.getString("title"),
                            rs.getString("cover_image"), rs.getBoolean("available"), rs.getString("recommendation"),
                            rs.getBoolean("enabled"), starts == null ? null : starts.toInstant(),
                            ends == null ? null : ends.toInstant(), rs.getLong("version"));
                });
    }

    @Override
    public Set<Long> availableTopics(Collection<Long> ids) {
        if (ids.isEmpty()) return Set.of();
        return new HashSet<>(jdbc.queryForList("SELECT t.id FROM forum.topic t JOIN forum.board b ON b.id = t.board_id"
                + " WHERE t.id IN (:ids) AND " + AVAILABLE, Map.of("ids", ids), Long.class));
    }

    @Override
    public void update(WriteSlot slot, long editorId) {
        jdbc.update("""
                UPDATE forum.home_highlight
                SET topic_id = :topic, recommendation = :recommendation, enabled = :enabled,
                    starts_at = :starts, ends_at = :ends, version = version + 1,
                    updated_by = :editor, updated_at = CURRENT_TIMESTAMP
                WHERE position = :position
                """, new MapSqlParameterSource("position", slot.position()).addValue("topic", slot.topicId())
                .addValue("recommendation", slot.recommendation()).addValue("enabled", slot.enabled())
                .addValue("starts", slot.startsAt() == null ? null : Timestamp.from(slot.startsAt()))
                .addValue("ends", slot.endsAt() == null ? null : Timestamp.from(slot.endsAt())).addValue("editor", editorId));
    }
}
