package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.content.application.port.out.ContentTagPort;
import com.eypasoft.euframe.content.application.query.ContentTagView;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 标签与别名。后台列表按用量排序：用量是对 content.article_tag 的聚合，沿 idx_article_tag_tag_article 只扫索引，
 * 开发库（1.9 万条作品标签）上毫秒级；只有后台在用，不缓存。
 */
@Repository
public class JdbcContentTagAdapter implements ContentTagPort {

    /** %s 是可选的关键词条件。 */
    private static final String FIND = """
            WITH usage AS (
                SELECT tag_id, count(*) AS usage_count FROM content.article_tag GROUP BY tag_id
            ),
            alias_count AS (
                SELECT canonical_tag_id AS tag_id, count(*) AS aliases FROM content.tag_alias GROUP BY canonical_tag_id
            )
            SELECT t.id, t.name, COALESCE(u.usage_count, 0) AS usage_count,
                   alias.canonical_tag_id, canonical.name AS canonical_name,
                   COALESCE(ac.aliases, 0) AS alias_count
            FROM content.tag t
            LEFT JOIN usage u ON u.tag_id = t.id
            LEFT JOIN content.tag_alias alias ON alias.tag_id = t.id
            LEFT JOIN content.tag canonical ON canonical.id = alias.canonical_tag_id
            LEFT JOIN alias_count ac ON ac.tag_id = t.id
            %s
            ORDER BY usage_count DESC, t.id
            LIMIT :limit OFFSET :offset
            """;

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcContentTagAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public PageResult<ContentTagView.TagSummary> find(String keyword, PageWindow page) {
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("limit", page.size())
                .addValue("offset", page.offset());
        String predicate = "";
        if (keyword != null && !keyword.isBlank()) {
            predicate = "WHERE t.name ILIKE :keyword ESCAPE '\\'";
            parameters.addValue("keyword", "%" + escapeLike(keyword) + "%");
        }
        List<ContentTagView.TagSummary> items = jdbc.query(FIND.formatted(predicate), parameters, (rs, rowNumber) -> {
            long canonicalId = rs.getLong("canonical_tag_id");
            ContentTagView.TagRef canonical = rs.wasNull() ? null
                    : new ContentTagView.TagRef(canonicalId, rs.getString("canonical_name"));
            return new ContentTagView.TagSummary(rs.getLong("id"), rs.getString("name"),
                    rs.getInt("usage_count"), canonical, rs.getInt("alias_count"));
        });
        Long total = jdbc.queryForObject("SELECT count(*) FROM content.tag t " + predicate, parameters, Long.class);
        return PageResult.of(items, page, total == null ? 0 : total);
    }

    @Override
    public Map<Long, ContentTagView.TagRef> canonicalTags(Collection<Long> tagIds) {
        Map<Long, ContentTagView.TagRef> canonical = new HashMap<>();
        jdbc.query("""
                SELECT t.id AS requested_id, target.id, target.name
                FROM content.tag t
                LEFT JOIN content.tag_alias alias ON alias.tag_id = t.id
                JOIN content.tag target ON target.id = COALESCE(alias.canonical_tag_id, t.id)
                WHERE t.id IN (:tagIds)
                """, new MapSqlParameterSource("tagIds", tagIds), rs -> {
            canonical.put(rs.getLong("requested_id"), new ContentTagView.TagRef(rs.getLong("id"), rs.getString("name")));
        });
        return canonical;
    }

    @Override
    public List<ContentTagView.TagRef> aliasesOf(long canonicalTagId) {
        return jdbc.query("""
                SELECT t.id, t.name
                FROM content.tag_alias alias
                JOIN content.tag t ON t.id = alias.tag_id
                WHERE alias.canonical_tag_id = :canonicalTagId
                ORDER BY t.name, t.id
                """, new MapSqlParameterSource("canonicalTagId", canonicalTagId),
                (rs, rowNumber) -> new ContentTagView.TagRef(rs.getLong("id"), rs.getString("name")));
    }

    @Override
    public Map<Long, ContentTagView.TagRef> lock(Collection<Long> tagIds) {
        Map<Long, ContentTagView.TagRef> locked = new LinkedHashMap<>();
        jdbc.query("SELECT id, name FROM content.tag WHERE id IN (:tagIds) ORDER BY id FOR UPDATE",
                new MapSqlParameterSource("tagIds", tagIds),
                rs -> { locked.put(rs.getLong("id"), new ContentTagView.TagRef(rs.getLong("id"), rs.getString("name"))); });
        return locked;
    }

    @Override
    public Optional<Long> aliasTargetOf(long tagId) {
        return jdbc.queryForList("SELECT canonical_tag_id FROM content.tag_alias WHERE tag_id = :tagId",
                new MapSqlParameterSource("tagId", tagId), Long.class).stream().findFirst();
    }

    /** 删和插在一条语句里：插入读的是删掉的那些行，两个都挂着的作品保留它原来挂规范标签的位置。 */
    @Override
    public int moveArticles(long fromTagId, long toTagId) {
        Integer moved = jdbc.queryForObject("""
                WITH moved AS (
                    DELETE FROM content.article_tag WHERE tag_id = :fromTagId
                    RETURNING article_id, position
                ),
                attached AS (
                    INSERT INTO content.article_tag (article_id, tag_id, position)
                    SELECT article_id, :toTagId, position FROM moved
                    ON CONFLICT (article_id, tag_id) DO NOTHING
                )
                SELECT count(*) FROM moved
                """, new MapSqlParameterSource("fromTagId", fromTagId).addValue("toTagId", toTagId), Integer.class);
        return moved == null ? 0 : moved;
    }

    @Override
    public void repointAliases(long fromCanonicalId, long toCanonicalId) {
        jdbc.update("""
                UPDATE content.tag_alias SET canonical_tag_id = :toCanonicalId
                WHERE canonical_tag_id = :fromCanonicalId AND tag_id <> :toCanonicalId
                """, new MapSqlParameterSource("fromCanonicalId", fromCanonicalId).addValue("toCanonicalId", toCanonicalId));
    }

    @Override
    public void saveAlias(long aliasTagId, long canonicalTagId, long operatorId) {
        jdbc.update("""
                INSERT INTO content.tag_alias (tag_id, canonical_tag_id, created_by)
                VALUES (:aliasTagId, :canonicalTagId, :operatorId)
                ON CONFLICT (tag_id) DO UPDATE
                SET canonical_tag_id = EXCLUDED.canonical_tag_id,
                    created_by = EXCLUDED.created_by,
                    created_at = CURRENT_TIMESTAMP
                """, new MapSqlParameterSource("aliasTagId", aliasTagId)
                .addValue("canonicalTagId", canonicalTagId)
                .addValue("operatorId", operatorId));
    }

    @Override
    public void deleteAlias(long aliasTagId) {
        jdbc.update("DELETE FROM content.tag_alias WHERE tag_id = :aliasTagId",
                new MapSqlParameterSource("aliasTagId", aliasTagId));
    }

    /** 关键词里的 % 和 _ 是普通字符，不当通配符。 */
    private static String escapeLike(String keyword) {
        return keyword.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
