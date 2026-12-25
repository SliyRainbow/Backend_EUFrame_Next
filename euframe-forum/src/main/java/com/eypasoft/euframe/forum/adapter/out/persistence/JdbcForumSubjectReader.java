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

/**
 * 社区跨帖话题（{@code kind = 'TOPIC'}）公开检索与热门聚合读取适配器。
 *
 * <p>可见性契约：未置顶的普通话题必须至少拥有 1 篇对当前访客可见且作者状态正常的已发布帖子方可露出；
 * 后台开启 {@code pinned = true} 的官方置顶推荐话题支持 {@code 0 帖} 冷启动并在热门话题榜与发帖选择器顶部优先展示。</p>
 */
@Repository
public class JdbcForumSubjectReader implements ForumSubjectReader {
    private static final String SELECT = """
            SELECT g.id, g.name, g.pinned, count(t.id) AS post_count
            FROM forum.tag g
            LEFT JOIN (
                forum.topic_tag tt
                JOIN forum.topic t ON t.id = tt.topic_id AND t.status = 'PUBLISHED' AND %s
                JOIN forum.board b ON b.id = t.board_id AND %s
            ) ON tt.tag_id = g.id
            WHERE g.kind = 'TOPIC'
            """.formatted(AccountStandingSql.inGoodStanding("t.author_id"), ForumStreamVisibilitySql.BOARD_ACCESS);

    private static final RowMapper<Subject> MAPPER = (rs, row) -> new Subject(
            rs.getString("id"),
            rs.getString("name"),
            rs.getLong("post_count"),
            rs.getBoolean("pinned")
    );

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcForumSubjectReader(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Subject> discover(String query, int limit, Long viewerId, boolean viewerVip) {
        var params = viewer(viewerId, viewerVip)
                .addValue("limit", limit)
                .addValue("exact", query)
                .addValue("query", "%" + query.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%");
        String match = query.isEmpty() ? "" : " AND g.name ILIKE :query ESCAPE '\\'\n";
        // 精确名称命中优先，其次为官方置顶推荐话题，再按可见帖子聚合热度、帖子数与最近活跃时间稳定排序。
        return jdbc.query(SELECT + match + """
                GROUP BY g.id, g.name, g.pinned
                HAVING g.pinned OR count(t.id) > 0
                ORDER BY CASE WHEN g.name = :exact THEN 0 ELSE 1 END,
                         g.pinned DESC,
                         COALESCE(sum(GREATEST(t.hot_score, 0)), 0) DESC,
                         count(t.id) DESC,
                         max(t.last_reply_at) DESC NULLS LAST,
                         g.id DESC
                LIMIT :limit
                """, params, MAPPER);
    }

    @Override
    public Optional<Subject> find(long id, Long viewerId, boolean viewerVip) {
        return jdbc.query(SELECT + """
                 AND g.id = :id
                GROUP BY g.id, g.name, g.pinned
                HAVING g.pinned OR count(t.id) > 0
                """, viewer(viewerId, viewerVip).addValue("id", id), MAPPER).stream().findFirst();
    }

    private static MapSqlParameterSource viewer(Long id, boolean vip) {
        return new MapSqlParameterSource("viewerId", id).addValue("viewerVip", vip);
    }
}
