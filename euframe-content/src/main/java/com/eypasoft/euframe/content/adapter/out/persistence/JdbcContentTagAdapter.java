package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.utils.SqlLikePatterns;
import com.eypasoft.euframe.content.api.ManageContentTagsUseCase.TagFilter;
import com.eypasoft.euframe.content.application.port.out.ContentTagPort;
import com.eypasoft.euframe.content.api.query.ContentTagView;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 标签、同义词映射与候选排除记录的 JDBC 持久化适配器。
 *
 * <p>查询优化：关键词筛选时先定位候选标签子集再局部统计作品用量与同义词数，避免全表聚合；
 * 共现候选挖掘在 SQL 层前置过滤单语泛标签对与人工已排除对，避免高频泛标签挤占双语同义词召回窗口。</p>
 */
@Repository
public class JdbcContentTagAdapter implements ContentTagPort {

    private static final String FIND_ALL = """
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
            ORDER BY usage_count DESC, t.id
            LIMIT :limit OFFSET :offset
            """;

    private static final String FIND_BY_KEYWORD = """
            WITH matched_tags AS MATERIALIZED (
                SELECT t.id, t.name
                FROM content.tag t
                WHERE t.name ILIKE :keyword ESCAPE '\\'
                   OR EXISTS (
                       SELECT 1 FROM content.tag_alias sub_alias
                       JOIN content.tag sub_tag ON sub_tag.id = sub_alias.tag_id
                       WHERE sub_alias.canonical_tag_id = t.id
                         AND sub_tag.name ILIKE :keyword ESCAPE '\\'
                   )
            ),
            usage AS (
                SELECT at.tag_id, count(*) AS usage_count
                FROM content.article_tag at
                JOIN matched_tags mt ON mt.id = at.tag_id
                GROUP BY at.tag_id
            ),
            alias_count AS (
                SELECT ta.canonical_tag_id AS tag_id, count(*) AS aliases
                FROM content.tag_alias ta
                JOIN matched_tags mt ON mt.id = ta.canonical_tag_id
                GROUP BY ta.canonical_tag_id
            )
            SELECT t.id, t.name, COALESCE(u.usage_count, 0) AS usage_count,
                   alias.canonical_tag_id, canonical.name AS canonical_name,
                   COALESCE(ac.aliases, 0) AS alias_count
            FROM matched_tags t
            LEFT JOIN usage u ON u.tag_id = t.id
            LEFT JOIN content.tag_alias alias ON alias.tag_id = t.id
            LEFT JOIN content.tag canonical ON canonical.id = alias.canonical_tag_id
            LEFT JOIN alias_count ac ON ac.tag_id = t.id
            ORDER BY usage_count DESC, t.id
            LIMIT :limit OFFSET :offset
            """;

    private final NamedParameterJdbcTemplate jdbc;
    private final TagSynonymMemoryCache synonymCache;

    public JdbcContentTagAdapter(NamedParameterJdbcTemplate jdbc) {
        this(jdbc, new TagSynonymMemoryCache());
    }

    @Autowired
    public JdbcContentTagAdapter(NamedParameterJdbcTemplate jdbc, TagSynonymMemoryCache synonymCache) {
        this.jdbc = jdbc;
        this.synonymCache = synonymCache;
    }

    @Override
    public PageResult<ContentTagView.TagSummary> find(
            String keyword, TagFilter filter, Collection<Long> onlyTagIds, PageWindow page
    ) {
        if (onlyTagIds != null && onlyTagIds.isEmpty()) {
            return PageResult.of(List.of(), page, 0);
        }
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("limit", page.size())
                .addValue("offset", page.offset());
        List<String> predicates = new ArrayList<>(3);
        if (keyword != null && !keyword.isBlank()) {
            parameters.addValue("keyword", "%" + SqlLikePatterns.escape(keyword) + "%");
            predicates.add("""
                    (t.name ILIKE :keyword ESCAPE '\\'
                       OR EXISTS (
                           SELECT 1 FROM content.tag_alias sub_alias
                           JOIN content.tag sub_tag ON sub_tag.id = sub_alias.tag_id
                           WHERE sub_alias.canonical_tag_id = t.id
                             AND sub_tag.name ILIKE :keyword ESCAPE '\\'
                       ))
                    """);
        }
        if (filter == TagFilter.WITH_ALIASES) {
            predicates.add("EXISTS (SELECT 1 FROM content.tag_alias ha WHERE ha.canonical_tag_id = t.id)");
        } else if (filter == TagFilter.ALIASED) {
            predicates.add("EXISTS (SELECT 1 FROM content.tag_alias ia WHERE ia.tag_id = t.id)");
        }
        if (onlyTagIds != null) {
            parameters.addValue("onlyTagIds", onlyTagIds);
            predicates.add("t.id IN (:onlyTagIds)");
        }

        String whereClause = predicates.isEmpty() ? "" : " WHERE " + String.join(" AND ", predicates);
        String listSql = predicates.isEmpty() ? FIND_ALL : """
                WITH matched_tags AS MATERIALIZED (
                    SELECT t.id, t.name
                    FROM content.tag t
                """ + whereClause + """
                ),
                usage AS (
                    SELECT at.tag_id, count(*) AS usage_count
                    FROM content.article_tag at
                    JOIN matched_tags mt ON mt.id = at.tag_id
                    GROUP BY at.tag_id
                ),
                alias_count AS (
                    SELECT ta.canonical_tag_id AS tag_id, count(*) AS aliases
                    FROM content.tag_alias ta
                    JOIN matched_tags mt ON mt.id = ta.canonical_tag_id
                    GROUP BY ta.canonical_tag_id
                )
                SELECT t.id, t.name, COALESCE(u.usage_count, 0) AS usage_count,
                       alias.canonical_tag_id, canonical.name AS canonical_name,
                       COALESCE(ac.aliases, 0) AS alias_count
                FROM matched_tags t
                LEFT JOIN usage u ON u.tag_id = t.id
                LEFT JOIN content.tag_alias alias ON alias.tag_id = t.id
                LEFT JOIN content.tag canonical ON canonical.id = alias.canonical_tag_id
                LEFT JOIN alias_count ac ON ac.tag_id = t.id
                ORDER BY usage_count DESC, t.id
                LIMIT :limit OFFSET :offset
                """;
        String countSql = "SELECT count(*) FROM content.tag t" + whereClause;
        List<ContentTagView.TagSummary> items = jdbc.query(listSql, parameters, (rs, rowNumber) -> {
            long canonicalId = rs.getLong("canonical_tag_id");
            ContentTagView.TagRef canonical = rs.wasNull() ? null
                    : new ContentTagView.TagRef(canonicalId, rs.getString("canonical_name"));
            return new ContentTagView.TagSummary(rs.getLong("id"), rs.getString("name"),
                    rs.getInt("usage_count"), canonical, rs.getInt("alias_count"));
        });
        Long total = jdbc.queryForObject(countSql, parameters, Long.class);
        return PageResult.of(items, page, total == null ? 0 : total);
    }

    @Override
    public Map<Long, ContentTagView.TagRef> canonicalTags(Collection<Long> tagIds) {
        if (tagIds == null || tagIds.isEmpty()) return Map.of();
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
        if (tagIds == null || tagIds.isEmpty()) return Map.of();
        Map<Long, ContentTagView.TagRef> locked = new LinkedHashMap<>();
        jdbc.query("SELECT id, name FROM content.tag WHERE id IN (:tagIds) ORDER BY id FOR UPDATE",
                new MapSqlParameterSource("tagIds", tagIds),
                rs -> {
                    locked.put(rs.getLong("id"), new ContentTagView.TagRef(rs.getLong("id"), rs.getString("name")));
                });
        return locked;
    }

    @Override
    public long ensureTagByName(String name) {
        String trimmed = name.trim();
        String normalized = trimmed.toLowerCase(Locale.ROOT);
        Long id = jdbc.queryForObject("""
                INSERT INTO content.tag (name, normalized_name)
                VALUES (:name, :normalized)
                ON CONFLICT (normalized_name) DO UPDATE SET name = content.tag.name
                RETURNING id
                """, new MapSqlParameterSource("name", trimmed).addValue("normalized", normalized), Long.class);
        if (id == null) throw new IllegalStateException("Failed to upsert content.tag for " + trimmed);
        return id;
    }

    @Override
    public Optional<Long> aliasTargetOf(long tagId) {
        return jdbc.queryForList("SELECT canonical_tag_id FROM content.tag_alias WHERE tag_id = :tagId",
                new MapSqlParameterSource("tagId", tagId), Long.class).stream().findFirst();
    }

    /** 通过单条 CTE 原子迁移作品标签关联；已同时挂载目标规范标签的作品保留原排序位置并忽略主键冲突。 */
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
        synonymCache.invalidate();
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
        synonymCache.invalidate();
    }

    @Override
    public void deleteAlias(long aliasTagId) {
        jdbc.update("DELETE FROM content.tag_alias WHERE tag_id = :aliasTagId",
                new MapSqlParameterSource("aliasTagId", aliasTagId));
        synonymCache.invalidate();
    }

    @Override
    public void purgeExclusionsOf(long tagId) {
        jdbc.update("""
                DELETE FROM content.tag_alias_exclusion
                WHERE tag_low_id = :tagId OR tag_high_id = :tagId
                """, new MapSqlParameterSource("tagId", tagId));
    }

    @Override
    public List<ContentTagView.TagSummary> loadCandidatePool(int limit) {
        return jdbc.query("""
                WITH usage AS (
                    SELECT tag_id, count(*) AS usage_count FROM content.article_tag GROUP BY tag_id
                ),
                alias_count AS (
                    SELECT canonical_tag_id AS tag_id, count(*) AS aliases FROM content.tag_alias GROUP BY canonical_tag_id
                )
                SELECT t.id, t.name, COALESCE(u.usage_count, 0) AS usage_count,
                       COALESCE(ac.aliases, 0) AS alias_count
                FROM content.tag t
                LEFT JOIN content.tag_alias alias ON alias.tag_id = t.id
                LEFT JOIN usage u ON u.tag_id = t.id
                LEFT JOIN alias_count ac ON ac.tag_id = t.id
                WHERE alias.tag_id IS NULL
                ORDER BY usage_count DESC, t.id ASC
                LIMIT :limit
                """, new MapSqlParameterSource("limit", limit), (rs, rowNum) -> new ContentTagView.TagSummary(
                rs.getLong("id"),
                rs.getString("name"),
                rs.getInt("usage_count"),
                null,
                rs.getInt("alias_count")
        ));
    }

    @Override
    public List<TagCoOccurrence> loadCoOccurrences(int minSharedArticles, int limit) {
        return jdbc.query("""
                SELECT a.tag_id AS low_id, b.tag_id AS high_id, count(*) AS shared_count
                FROM content.article_tag a
                JOIN content.article_tag b ON a.article_id = b.article_id AND a.tag_id < b.tag_id
                JOIN content.tag ta ON ta.id = a.tag_id
                JOIN content.tag tb ON tb.id = b.tag_id
                LEFT JOIN content.tag_alias alias_a ON alias_a.tag_id = a.tag_id
                LEFT JOIN content.tag_alias alias_b ON alias_b.tag_id = b.tag_id
                WHERE alias_a.tag_id IS NULL
                  AND alias_b.tag_id IS NULL
                  AND NOT EXISTS (
                      SELECT 1 FROM content.tag_alias_exclusion ex
                      WHERE ex.tag_low_id = a.tag_id AND ex.tag_high_id = b.tag_id
                  )
                  AND (
                      (ta.name ~ '[\\u4e00-\\u9fff]' AND ta.name !~ '[A-Za-z]' AND tb.name ~ '[A-Za-z]' AND tb.name !~ '[\\u4e00-\\u9fff]')
                      OR
                      (tb.name ~ '[\\u4e00-\\u9fff]' AND tb.name !~ '[A-Za-z]' AND ta.name ~ '[A-Za-z]' AND ta.name !~ '[\\u4e00-\\u9fff]')
                  )
                GROUP BY a.tag_id, b.tag_id
                HAVING count(*) >= :minShared
                ORDER BY shared_count DESC, a.tag_id ASC, b.tag_id ASC
                LIMIT :limit
                """, new MapSqlParameterSource("minShared", minSharedArticles).addValue("limit", limit),
                (rs, rowNum) -> new TagCoOccurrence(
                        rs.getLong("low_id"),
                        rs.getLong("high_id"),
                        rs.getInt("shared_count")
                ));
    }

    @Override
    public Set<TagPairKey> loadExcludedPairs() {
        Set<TagPairKey> pairs = new LinkedHashSet<>();
        jdbc.query("""
                SELECT tag_low_id, tag_high_id
                FROM content.tag_alias_exclusion
                ORDER BY tag_low_id ASC, tag_high_id ASC
                LIMIT 10000
                """, new MapSqlParameterSource(), rs -> {
            pairs.add(new TagPairKey(rs.getLong("tag_low_id"), rs.getLong("tag_high_id")));
        });
        return Set.copyOf(pairs);
    }

    @Override
    public void saveExcludedPair(TagPairKey pair, long operatorId) {
        jdbc.update("""
                INSERT INTO content.tag_alias_exclusion (tag_low_id, tag_high_id, created_by)
                VALUES (:lowId, :highId, :operatorId)
                ON CONFLICT (tag_low_id, tag_high_id) DO UPDATE
                SET created_by = EXCLUDED.created_by,
                    created_at = CURRENT_TIMESTAMP
                """, new MapSqlParameterSource("lowId", pair.lowId())
                .addValue("highId", pair.highId())
                .addValue("operatorId", operatorId));
    }
}
