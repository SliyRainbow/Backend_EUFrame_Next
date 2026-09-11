package com.eypasoft.euframe.content.adapter.out.moderation;

import com.eypasoft.euframe.moderation.application.port.out.ReportTargetResolver;
import com.eypasoft.euframe.moderation.domain.ReportTargetType;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

/** content 域的举报目标解析：作品（视频/音乐/图集/游戏/文学）。 */
@Component
public class ArticleReportTargetResolver implements ReportTargetResolver {

    /** 作品详情页按类型分路由，管理端跳转需要按 article_type 还原。 */
    private static final Map<String, String> ROUTE_BY_TYPE = Map.of(
            "VIDEO", "/video/",
            "MUSIC", "/music/",
            "GALLERY", "/gallery/",
            "GAME", "/games/",
            "LITERATURE", "/literature/");

    private final NamedParameterJdbcTemplate jdbc;

    public ArticleReportTargetResolver(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public ReportTargetType targetType() {
        return ReportTargetType.ARTICLE;
    }

    @Override
    public Map<Long, ReportTarget> resolve(Collection<Long> targetIds) {
        if (targetIds.isEmpty()) return Map.of();
        Map<Long, ReportTarget> result = new HashMap<>();
        jdbc.query("""
                SELECT id, author_id, article_type, left(title, 120) AS excerpt
                FROM content.article
                WHERE id IN (:ids) AND deleted_at IS NULL
                """, Map.of("ids", targetIds), rs -> {
            long id = rs.getLong("id");
            String route = ROUTE_BY_TYPE.getOrDefault(rs.getString("article_type"), "");
            result.put(id, new ReportTarget(
                    id, rs.getLong("author_id"), rs.getString("excerpt"),
                    route.isEmpty() ? "" : route + id));
        });
        return result;
    }
}
