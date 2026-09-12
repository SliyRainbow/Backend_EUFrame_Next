package com.eypasoft.euframe.interaction.adapter.out.moderation;

import com.eypasoft.euframe.moderation.application.port.out.ReportTargetResolver;
import com.eypasoft.euframe.moderation.application.query.ReportTargetLinks;
import com.eypasoft.euframe.moderation.domain.ReportTargetType;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Map;

/**
 * interaction 域的举报目标解析：作品评论。
 *
 * 评论没有独立详情页，链接指向其所属作品；作品按类型分路由，
 * 所以这里连 content.article 取 article_type。
 */
@Component
public class CommentReportTargetResolver implements ReportTargetResolver {

    private final NamedParameterJdbcTemplate jdbc;

    public CommentReportTargetResolver(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public ReportTargetType targetType() {
        return ReportTargetType.COMMENT;
    }

    @Override
    public Map<Long, ReportTarget> resolve(Collection<Long> targetIds) {
        if (targetIds.isEmpty()) return Map.of();
        return ReportTargetResolver.index(jdbc.query("""
                SELECT c.id, c.user_id, c.article_id, a.article_type,
                       left(c.content_text, 120) AS excerpt
                FROM interaction.comment c
                LEFT JOIN content.article a ON a.id = c.article_id
                WHERE c.id IN (:ids) AND c.status = 'VISIBLE'
                """, Map.of("ids", targetIds), (rs, row) -> {
            long id = rs.getLong("id");
            return new ReportTarget(
                    id, rs.getLong("user_id"), rs.getString("excerpt"),
                    ReportTargetLinks.article(rs.getString("article_type"), rs.getLong("article_id")));
        }));
    }
}
