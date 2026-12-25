package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.api.ManageContentSearchIndexUseCase.SynonymSnapshot;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 面向外部全文检索引擎的批量公开作品投影、同义词词典快照与数据库脏队列（{@code system.search_index_dirty}）读取器。
 *
 * <p>严格复用 {@link ContentVisibilitySql#PUBLIC} 可见性不变量：草稿、待审、隐藏、审核下架、软删除、物理删除或被封禁作者的作品
 * 绝不写入外部索引；一旦增量脏队列中的目标作品不在公开集合内，立即输出该作品全部潜在分块的删除指令。</p>
 */
@Repository
public class JdbcContentSearchIndexLoader {
    private static final int CHUNK_CHAR_LIMIT = 120_000;
    private static final String ARTICLE_SCOPE = "ARTICLE";

    private final NamedParameterJdbcTemplate jdbc;
    private final TagSynonymMemoryCache synonymCache;

    public JdbcContentSearchIndexLoader(NamedParameterJdbcTemplate jdbc) {
        this(jdbc, new TagSynonymMemoryCache());
    }

    @Autowired
    public JdbcContentSearchIndexLoader(NamedParameterJdbcTemplate jdbc, TagSynonymMemoryCache synonymCache) {
        this.jdbc = jdbc;
        this.synonymCache = synonymCache;
    }

    public record DirtyEntry(long targetId, long revisionSeq) {
    }

    public record DirtyArticleBatch(
            List<SearchIndexArticleProjection> upserts,
            List<String> deleteDocIds
    ) {
    }

    public record FullScanBatch(
            List<SearchIndexArticleProjection> documents,
            long lastArticleId
    ) {
    }

    public SynonymSnapshot loadSynonymSnapshot() {
        return synonymCache.snapshot(jdbc);
    }

    public void invalidateSynonymCache() {
        synonymCache.invalidate();
    }

    /**
     * 读取当前脏队列在作品域上的最高修订序号，用于全量蓝绿重建前记录安全清理边界。
     */
    public long currentMaxDirtyRevision() {
        Long max = jdbc.queryForObject("""
                SELECT COALESCE(MAX(revision_seq), 0)
                FROM system.search_index_dirty
                WHERE scope = :scope
                """, new MapSqlParameterSource("scope", ARTICLE_SCOPE), Long.class);
        return max == null ? 0L : max;
    }

    /**
     * 按修订序号升序读取一批待同步的脏作品标识（不提前删除，待外部引擎任务成功后按序号精确确认）。
     */
    public List<DirtyEntry> claimDirtyBatch(int limit) {
        return jdbc.query("""
                SELECT target_id, revision_seq
                FROM system.search_index_dirty
                WHERE scope = :scope
                ORDER BY revision_seq ASC, target_id ASC
                LIMIT :limit
                """, new MapSqlParameterSource("scope", ARTICLE_SCOPE).addValue("limit", limit),
                (rs, rowNum) -> new DirtyEntry(rs.getLong("target_id"), rs.getLong("revision_seq")));
    }

    /**
     * 仅删除修订序号不超过本轮已同步快照的脏记录；若同步期间同一作品再次发生编辑（序号递增），该记录自动保留至下一轮。
     */
    public void acknowledgeDirtyBatch(List<DirtyEntry> processed) {
        if (processed == null || processed.isEmpty()) return;
        MapSqlParameterSource[] batchParams = processed.stream()
                .map(entry -> new MapSqlParameterSource("scope", ARTICLE_SCOPE)
                        .addValue("targetId", entry.targetId())
                        .addValue("revisionSeq", entry.revisionSeq()))
                .toArray(MapSqlParameterSource[]::new);
        jdbc.batchUpdate("""
                DELETE FROM system.search_index_dirty
                WHERE scope = :scope AND target_id = :targetId AND revision_seq <= :revisionSeq
                """, batchParams);
    }

    /**
     * 全量蓝绿切换完成后，清理重建开始前已覆盖的历史脏记录，保留重建期间并发产生的新脏记录。
     */
    public void purgeDirtyUpTo(long maxRevisionSeq) {
        jdbc.update("""
                DELETE FROM system.search_index_dirty
                WHERE scope = :scope AND revision_seq <= :maxSeq
                """, new MapSqlParameterSource("scope", ARTICLE_SCOPE).addValue("maxSeq", maxRevisionSeq));
    }

    /**
     * 当在线查询回填阶段探测到外部索引残留了不可见作品 ID 时，主动登记至脏队列以触发异步自愈清理。
     */
    public void enqueueSelfHealingCleanup(Collection<Long> staleArticleIds) {
        if (staleArticleIds == null || staleArticleIds.isEmpty()) return;
        MapSqlParameterSource[] batchParams = staleArticleIds.stream()
                .map(id -> new MapSqlParameterSource("scope", ARTICLE_SCOPE).addValue("targetId", id))
                .toArray(MapSqlParameterSource[]::new);
        jdbc.batchUpdate("""
                INSERT INTO system.search_index_dirty (scope, target_id, revision_seq)
                VALUES (:scope, :targetId, nextval('system.search_index_dirty_seq'))
                ON CONFLICT (scope, target_id) DO UPDATE
                    SET revision_seq = EXCLUDED.revision_seq
                """, batchParams);
    }

    /**
     * 按主键游标顺序批量扫描公开作品，用于初始引导或全量临时索引构建。
     */
    public FullScanBatch loadPublicBatchAfterId(long afterArticleId, int limit) {
        List<BaseArticleRow> baseRows = jdbc.query("""
                SELECT a.id, a.author_id, a.title, a.summary, a.search_text, a.article_type, a.content_rating,
                       a.published_at, COALESCE(s.like_count, 0) AS like_count
                FROM content.article a
                LEFT JOIN content.article_stat s ON s.article_id = a.id
                WHERE a.id > :afterId AND %s
                ORDER BY a.id ASC
                LIMIT :limit
                """.formatted(ContentVisibilitySql.PUBLIC),
                new MapSqlParameterSource("afterId", afterArticleId).addValue("limit", limit), (rs, rowNum) -> {
                    OffsetDateTime publishedAt = rs.getObject("published_at", OffsetDateTime.class);
                    return new BaseArticleRow(
                            rs.getLong("id"),
                            rs.getLong("author_id"),
                            rs.getString("title"),
                            rs.getString("summary"),
                            rs.getString("search_text"),
                            rs.getString("article_type"),
                            rs.getString("content_rating"),
                            rs.getLong("like_count"),
                            publishedAt == null ? 0L : publishedAt.toInstant().toEpochMilli(),
                            true
                    );
                });
        if (baseRows.isEmpty()) return new FullScanBatch(List.of(), afterArticleId);
        long lastId = baseRows.getLast().id();
        return new FullScanBatch(assembleDocuments(baseRows), lastId);
    }

    /**
     * 按脏队列候选主键批量回查数据库最新状态，同时覆盖公开更新、下架、软删除、作者封禁及物理删除场景。
     */
    public DirtyArticleBatch loadDirtyArticles(List<DirtyEntry> dirtyEntries) {
        if (dirtyEntries == null || dirtyEntries.isEmpty()) {
            return new DirtyArticleBatch(List.of(), List.of());
        }
        List<Long> targetIds = dirtyEntries.stream().map(DirtyEntry::targetId).distinct().toList();
        List<BaseArticleRow> found = jdbc.query("""
                SELECT a.id, a.author_id, a.title, a.summary, a.search_text, a.article_type, a.content_rating,
                       a.published_at, COALESCE(s.like_count, 0) AS like_count,
                       (%s) AS is_public
                FROM content.article a
                LEFT JOIN content.article_stat s ON s.article_id = a.id
                WHERE a.id IN (:articleIds)
                ORDER BY a.id ASC
                """.formatted(ContentVisibilitySql.PUBLIC),
                new MapSqlParameterSource("articleIds", targetIds), (rs, rowNum) -> {
                    OffsetDateTime publishedAt = rs.getObject("published_at", OffsetDateTime.class);
                    return new BaseArticleRow(
                            rs.getLong("id"),
                            rs.getLong("author_id"),
                            rs.getString("title"),
                            rs.getString("summary"),
                            rs.getString("search_text"),
                            rs.getString("article_type"),
                            rs.getString("content_rating"),
                            rs.getLong("like_count"),
                            publishedAt == null ? 0L : publishedAt.toInstant().toEpochMilli(),
                            rs.getBoolean("is_public")
                    );
                });

        Map<Long, BaseArticleRow> foundById = new LinkedHashMap<>(found.size());
        for (BaseArticleRow row : found) {
            foundById.put(row.id(), row);
        }

        List<BaseArticleRow> publicRows = new ArrayList<>();
        LinkedHashSet<String> deletes = new LinkedHashSet<>();
        for (Long targetId : targetIds) {
            BaseArticleRow row = foundById.get(targetId);
            if (row != null && row.isPublic()) {
                publicRows.add(row);
            } else {
                deletes.addAll(SearchIndexArticleProjection.allPossibleDocIds(targetId));
            }
        }

        List<SearchIndexArticleProjection> upserts = assembleDocuments(publicRows);
        Set<String> activeDocIds = new LinkedHashSet<>(upserts.size());
        for (SearchIndexArticleProjection doc : upserts) {
            activeDocIds.add(doc.docId());
        }
        for (BaseArticleRow row : publicRows) {
            for (String candidateId : SearchIndexArticleProjection.allPossibleDocIds(row.id())) {
                if (!activeDocIds.contains(candidateId)) {
                    deletes.add(candidateId);
                }
            }
        }
        return new DirtyArticleBatch(upserts, List.copyOf(deletes));
    }

    private List<SearchIndexArticleProjection> assembleDocuments(List<BaseArticleRow> rows) {
        if (rows.isEmpty()) return List.of();
        List<Long> articleIds = rows.stream().map(BaseArticleRow::id).toList();
        Set<Long> authorIds = new LinkedHashSet<>();
        for (BaseArticleRow row : rows) {
            authorIds.add(row.authorId());
        }

        Map<Long, List<Long>> tagIdsByArticle = new LinkedHashMap<>();
        Map<Long, LinkedHashSet<String>> tagTermsByArticle = new LinkedHashMap<>();
        loadTagsAndAliases(articleIds, tagIdsByArticle, tagTermsByArticle);

        Map<Long, LinkedHashSet<String>> creditsByArticle = loadCreditsAndMetadata(articleIds, authorIds, rows);
        Map<Long, String> chaptersByArticle = loadLiteratureChapters(rows);

        List<SearchIndexArticleProjection> documents = new ArrayList<>(rows.size());
        for (BaseArticleRow row : rows) {
            List<String> tags = tagTermsByArticle.containsKey(row.id())
                    ? List.copyOf(tagTermsByArticle.get(row.id())) : List.of();
            List<Long> tagIds = tagIdsByArticle.getOrDefault(row.id(), List.of());
            List<String> credits = creditsByArticle.containsKey(row.id())
                    ? List.copyOf(creditsByArticle.get(row.id())) : List.of();
            String summary = row.summary() == null ? "" : row.summary();
            String baseText = row.searchText() == null ? "" : row.searchText();
            String chapterText = chaptersByArticle.getOrDefault(row.id(), "");
            String fullBody = chapterText.isEmpty() ? baseText : (baseText + "\n" + chapterText);

            List<String> chunks = sliceIntoChunks(fullBody);
            for (int index = 0; index < chunks.size(); index++) {
                String docId = index == 0 ? "a_" + row.id() : "a_" + row.id() + "_" + index;
                documents.add(new SearchIndexArticleProjection(
                        docId,
                        row.id(),
                        row.title() == null ? "" : row.title(),
                        tags,
                        credits,
                        summary,
                        chunks.get(index),
                        row.articleType(),
                        row.contentRating(),
                        tagIds,
                        row.likeCount(),
                        row.publishedAtEpochMs()
                ));
            }
        }
        return List.copyOf(documents);
    }

    private void loadTagsAndAliases(
            List<Long> articleIds,
            Map<Long, List<Long>> tagIdsByArticle,
            Map<Long, LinkedHashSet<String>> tagTermsByArticle
    ) {
        jdbc.query("""
                SELECT at.article_id, t.id AS tag_id, t.name AS tag_name, alias_tag.name AS alias_name
                FROM content.article_tag at
                JOIN content.tag t ON t.id = at.tag_id
                LEFT JOIN content.tag_alias alias ON alias.canonical_tag_id = t.id
                LEFT JOIN content.tag alias_tag ON alias_tag.id = alias.tag_id
                WHERE at.article_id IN (:articleIds)
                ORDER BY at.article_id, at.position, t.id
                """, new MapSqlParameterSource("articleIds", articleIds), rs -> {
            long articleId = rs.getLong("article_id");
            long tagId = rs.getLong("tag_id");
            List<Long> ids = tagIdsByArticle.computeIfAbsent(articleId, ignored -> new ArrayList<>());
            if (!ids.contains(tagId)) ids.add(tagId);
            LinkedHashSet<String> names = tagTermsByArticle.computeIfAbsent(articleId, ignored -> new LinkedHashSet<>());
            addCleanTerm(names, rs.getString("tag_name"));
            addCleanTerm(names, rs.getString("alias_name"));
        });
    }

    private Map<Long, LinkedHashSet<String>> loadCreditsAndMetadata(
            List<Long> articleIds,
            Set<Long> authorIds,
            List<BaseArticleRow> rows
    ) {
        Map<Long, List<String>> authorNames = new LinkedHashMap<>();
        if (!authorIds.isEmpty()) {
            jdbc.query("""
                    SELECT id, nickname, username
                    FROM identity.user_account
                    WHERE id IN (:authorIds)
                    """, new MapSqlParameterSource("authorIds", authorIds), rs -> {
                List<String> names = new ArrayList<>(2);
                String nickname = rs.getString("nickname");
                String username = rs.getString("username");
                if (nickname != null && !nickname.isBlank()) names.add(nickname.trim());
                if (username != null && !username.isBlank()) names.add(username.trim());
                authorNames.put(rs.getLong("id"), names);
            });
        }

        Map<Long, LinkedHashSet<String>> creditsByArticle = new LinkedHashMap<>();
        List<Long> musicIds = new ArrayList<>();
        List<Long> gameIds = new ArrayList<>();
        for (BaseArticleRow row : rows) {
            List<String> author = authorNames.get(row.authorId());
            if (author != null && !author.isEmpty()) {
                creditsByArticle.computeIfAbsent(row.id(), ignored -> new LinkedHashSet<>()).addAll(author);
            }
            if ("MUSIC".equals(row.articleType())) musicIds.add(row.id());
            else if ("GAME".equals(row.articleType())) gameIds.add(row.id());
        }

        jdbc.query("""
                SELECT article_id, credited_name
                FROM content.article_credit
                WHERE article_id IN (:articleIds)
                """, new MapSqlParameterSource("articleIds", articleIds), rs -> {
            long articleId = rs.getLong("article_id");
            addCleanTerm(creditsByArticle.computeIfAbsent(articleId, ignored -> new LinkedHashSet<>()), rs.getString("credited_name"));
        });

        if (!musicIds.isEmpty()) {
            MapSqlParameterSource musicParams = new MapSqlParameterSource("articleIds", musicIds);
            jdbc.query("""
                    SELECT article_id, album_title, album_artist
                    FROM content.music_article
                    WHERE article_id IN (:articleIds)
                    """, musicParams, rs -> {
                LinkedHashSet<String> terms = creditsByArticle.computeIfAbsent(rs.getLong("article_id"), ignored -> new LinkedHashSet<>());
                addCleanTerm(terms, rs.getString("album_title"));
                addCleanTerm(terms, rs.getString("album_artist"));
            });
            jdbc.query("""
                    SELECT article_id, artist, title
                    FROM content.music_track
                    WHERE article_id IN (:articleIds)
                    """, musicParams, rs -> {
                LinkedHashSet<String> terms = creditsByArticle.computeIfAbsent(rs.getLong("article_id"), ignored -> new LinkedHashSet<>());
                addCleanTerm(terms, rs.getString("artist"));
                addCleanTerm(terms, rs.getString("title"));
            });
        }

        if (!gameIds.isEmpty()) {
            jdbc.query("""
                    SELECT article_id, developer, engine
                    FROM content.game_article
                    WHERE article_id IN (:articleIds)
                    """, new MapSqlParameterSource("articleIds", gameIds), rs -> {
                LinkedHashSet<String> terms = creditsByArticle.computeIfAbsent(rs.getLong("article_id"), ignored -> new LinkedHashSet<>());
                addCleanTerm(terms, rs.getString("developer"));
                addCleanTerm(terms, rs.getString("engine"));
            });
        }
        return creditsByArticle;
    }

    private Map<Long, String> loadLiteratureChapters(List<BaseArticleRow> rows) {
        List<Long> literatureIds = rows.stream()
                .filter(row -> "LITERATURE".equals(row.articleType()))
                .map(BaseArticleRow::id)
                .toList();
        if (literatureIds.isEmpty()) return Map.of();
        Map<Long, StringBuilder> builders = new LinkedHashMap<>();
        int maxCapacity = CHUNK_CHAR_LIMIT * SearchIndexArticleProjection.MAX_CHUNKS_PER_ARTICLE;
        jdbc.query("""
                SELECT article_id, title, search_text
                FROM content.literature_chapter
                WHERE article_id IN (:articleIds)
                ORDER BY article_id, position, id
                """, new MapSqlParameterSource("articleIds", literatureIds), rs -> {
            long articleId = rs.getLong("article_id");
            StringBuilder buffer = builders.computeIfAbsent(articleId, ignored -> new StringBuilder());
            if (buffer.length() >= maxCapacity) return;
            String title = rs.getString("title");
            String text = rs.getString("search_text");
            if (title != null && !title.isBlank()) buffer.append(title.trim()).append('\n');
            if (text != null && !text.isBlank()) {
                int remaining = maxCapacity - buffer.length();
                if (remaining > 0) {
                    buffer.append(text, 0, Math.min(text.length(), remaining)).append('\n');
                }
            }
        });
        Map<Long, String> combined = new LinkedHashMap<>(builders.size());
        builders.forEach((id, sb) -> combined.put(id, sb.toString()));
        return combined;
    }

    private static List<String> sliceIntoChunks(String text) {
        if (text == null || text.length() <= CHUNK_CHAR_LIMIT) {
            return List.of(text == null ? "" : text);
        }
        List<String> chunks = new ArrayList<>();
        int offset = 0;
        while (offset < text.length() && chunks.size() < SearchIndexArticleProjection.MAX_CHUNKS_PER_ARTICLE) {
            int end = Math.min(text.length(), offset + CHUNK_CHAR_LIMIT);
            // 防止截断 UTF-16 高低代理对字符（如 Emoji 或扩展汉字）
            if (end < text.length() && Character.isHighSurrogate(text.charAt(end - 1))) {
                end--;
            }
            chunks.add(text.substring(offset, end));
            offset = end;
        }
        return chunks;
    }

    private static void addCleanTerm(Set<String> target, String value) {
        if (value == null) return;
        String trimmed = value.trim();
        if (!trimmed.isEmpty()) target.add(trimmed);
    }

    private record BaseArticleRow(
            long id,
            long authorId,
            String title,
            String summary,
            String searchText,
            String articleType,
            String contentRating,
            long likeCount,
            long publishedAtEpochMs,
            boolean isPublic
    ) {
    }
}
