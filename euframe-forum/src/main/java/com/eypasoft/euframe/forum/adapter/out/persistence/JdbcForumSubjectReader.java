package com.eypasoft.euframe.forum.adapter.out.persistence;

import com.eypasoft.euframe.forum.application.port.in.ForumSubjectUseCase.Subject;
import com.eypasoft.euframe.forum.application.port.out.ForumSubjectReader;
import com.eypasoft.euframe.user.api.AccountStandingSql;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public class JdbcForumSubjectReader implements ForumSubjectReader {
    /** 关联计数包含草稿与隐藏帖，不能作为对外展示数量或热度来源。 */
    private static final String SELECT = """
            SELECT g.id, g.name, count(*) AS post_count
            FROM forum.tag g
            JOIN forum.topic_tag tt ON tt.tag_id = g.id
            JOIN forum.topic t ON t.id = tt.topic_id
            JOIN forum.board b ON b.id = t.board_id
            WHERE g.kind = 'TOPIC' AND t.status = 'PUBLISHED' AND %s AND %s
            """.formatted(AccountStandingSql.inGoodStanding("t.author_id"), ForumStreamVisibilitySql.BOARD_ACCESS);
    private static final RowMapper<Subject> MAPPER = (rs, row) -> new Subject(rs.getString("id"), rs.getString("name"), rs.getLong("post_count"));
    private final NamedParameterJdbcTemplate jdbc;

    public JdbcForumSubjectReader(NamedParameterJdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override
    public List<Subject> discover(String query, int limit, Long viewerId, boolean viewerVip) {
        var params = viewer(viewerId, viewerVip).addValue("limit", limit).addValue("exact", query)
                .addValue("query", "%" + query.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%");
        String match = query.isEmpty() ? "" : " AND g.name ILIKE :query ESCAPE '\\'\n";
        // 聚合已有的帖子热度；相同热度时以可见帖子数和最后活动时间稳定排序。
        return jdbc.query(SELECT + match + """
                GROUP BY g.id, g.name
                ORDER BY CASE WHEN g.name = :exact THEN 0 ELSE 1 END,
                         sum(GREATEST(t.hot_score, 0)) DESC, count(*) DESC, max(t.last_reply_at) DESC, g.id DESC
                LIMIT :limit
                """, params, MAPPER);
    }

    @Override
    public Optional<Subject> find(long id, Long viewerId, boolean viewerVip) {
        return jdbc.query(SELECT + " AND g.id = :id GROUP BY g.id, g.name",
                viewer(viewerId, viewerVip).addValue("id", id), MAPPER).stream().findFirst();
    }

    private static MapSqlParameterSource viewer(Long id, boolean vip) {
        return new MapSqlParameterSource("viewerId", id).addValue("viewerVip", vip);
    }
}
