package com.eypasoft.euframe.forum.adapter.out.moderation;

import com.eypasoft.euframe.moderation.application.port.out.ReportTargetResolver;
import com.eypasoft.euframe.moderation.application.query.ReportTargetLinks;
import com.eypasoft.euframe.moderation.domain.ReportTargetType;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.util.Collection;
import java.util.Map;

/**
 * 论坛侧的举报目标解析（主题帖与回复各一个 Bean，见下方两个子类）。
 *
 * 直接读库而不是走本模块的 Service：这里只要 (作者, 摘要, 链接) 三个字段，
 * 借道应用层会把可见性、点赞态、投票等一整套装配逻辑拖进来，没必要。
 */
abstract class ForumReportTargetResolver implements ReportTargetResolver {

    protected final NamedParameterJdbcTemplate jdbc;

    protected ForumReportTargetResolver(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    protected Map<Long, ReportTarget> query(String sql, Collection<Long> targetIds) {
        if (targetIds.isEmpty()) return Map.of();
        return ReportTargetResolver.index(jdbc.query(sql, Map.of("ids", targetIds), (rs, row) -> {
            long id = rs.getLong("id");
            return new ReportTarget(
                    id, rs.getLong("author_id"), rs.getString("excerpt"),
                    ReportTargetLinks.topic(rs.getLong("topic_id")));
        }));
    }

    @org.springframework.stereotype.Component
    static class Topics extends ForumReportTargetResolver {
        Topics(NamedParameterJdbcTemplate jdbc) {
            super(jdbc);
        }

        @Override
        public ReportTargetType targetType() {
            return ReportTargetType.TOPIC;
        }

        @Override
        public Map<Long, ReportTarget> resolve(Collection<Long> targetIds) {
            return query("""
                    SELECT id, id AS topic_id, author_id, left(title, 120) AS excerpt
                    FROM forum.topic
                    WHERE id IN (:ids) AND status <> 'DELETED'
                    """, targetIds);
        }
    }

    @org.springframework.stereotype.Component
    static class Replies extends ForumReportTargetResolver {
        Replies(NamedParameterJdbcTemplate jdbc) {
            super(jdbc);
        }

        @Override
        public ReportTargetType targetType() {
            return ReportTargetType.REPLY;
        }

        @Override
        public Map<Long, ReportTarget> resolve(Collection<Long> targetIds) {
            // 回复正文是净化后的 HTML，去标签后再截断，避免管理端列表里出现半截标签
            return query("""
                    SELECT id, topic_id, author_id,
                           left(regexp_replace(content_html, '<[^>]*>', '', 'g'), 120) AS excerpt
                    FROM forum.reply
                    WHERE id IN (:ids) AND status <> 'DELETED'
                    """, targetIds);
        }
    }
}
