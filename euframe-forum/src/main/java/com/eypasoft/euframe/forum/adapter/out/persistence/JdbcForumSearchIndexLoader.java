package com.eypasoft.euframe.forum.adapter.out.persistence;

import com.eypasoft.euframe.common.utils.SqlLikePatterns;
import com.eypasoft.euframe.forum.application.query.ForumSearchViewer;
import com.eypasoft.euframe.user.api.AccountStandingSql;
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

/**
 * 面向外部全文检索引擎的论坛帖子投影、脏队列（{@code system.search_index_dirty}）与特权受限正文匹配核查读取器。
 *
 * <p>安全边界：帖子自身设置了受限阅读门槛（如回复可见、VIP 可见、登录可见）时，其正文文本绝不写入外部索引的
 * {@code boardBodyText}；已登录查看者检索时通过轻量级 {@link #hasPrivilegedOrRestrictedBodyMatch} 探测是否存在
 * 当前身份可访问的受限正文或版主特权版块命中，命中时自动合并走数据库精确检索。</p>
 */
@Repository
public class JdbcForumSearchIndexLoader {
    private static final String TOPIC_SCOPE = "FORUM_TOPIC";
    private static final String AUTHOR_STANDING = AccountStandingSql.inGoodStanding("t.author_id");

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcForumSearchIndexLoader(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record SearchIndexForumTopicProjection(
            long id,
            String title,
            List<String> tags,
            String boardName,
            String boardAccess,
            String boardBodyText,
            long lastReplyAtEpochMs
    ) {
    }

    public record DirtyEntry(long targetId, long revisionSeq) {
    }

    public record DirtyTopicBatch(
            List<SearchIndexForumTopicProjection> upserts,
            List<String> deleteDocIds
    ) {
    }

    public long currentMaxDirtyRevision() {
        Long max = jdbc.queryForObject("""
                SELECT COALESCE(MAX(revision_seq), 0)
                FROM system.search_index_dirty
                WHERE scope = :scope
                """, new MapSqlParameterSource("scope", TOPIC_SCOPE), Long.class);
        return max == null ? 0L : max;
    }

    public List<DirtyEntry> claimDirtyBatch(int limit) {
        return jdbc.query("""
                SELECT target_id, revision_seq
                FROM system.search_index_dirty
                WHERE scope = :scope
                ORDER BY revision_seq ASC, target_id ASC
                LIMIT :limit
                """, new MapSqlParameterSource("scope", TOPIC_SCOPE).addValue("limit", limit),
                (rs, rowNum) -> new DirtyEntry(rs.getLong("target_id"), rs.getLong("revision_seq")));
    }

    public void acknowledgeDirtyBatch(List<DirtyEntry> processed) {
        if (processed == null || processed.isEmpty()) return;
        MapSqlParameterSource[] batchParams = processed.stream()
                .map(entry -> new MapSqlParameterSource("scope", TOPIC_SCOPE)
                        .addValue("targetId", entry.targetId())
                        .addValue("revisionSeq", entry.revisionSeq()))
                .toArray(MapSqlParameterSource[]::new);
        jdbc.batchUpdate("""
                DELETE FROM system.search_index_dirty
                WHERE scope = :scope AND target_id = :targetId AND revision_seq <= :revisionSeq
                """, batchParams);
    }

    public void purgeDirtyUpTo(long maxRevisionSeq) {
        jdbc.update("""
                DELETE FROM system.search_index_dirty
                WHERE scope = :scope AND revision_seq <= :maxSeq
                """, new MapSqlParameterSource("scope", TOPIC_SCOPE).addValue("maxSeq", maxRevisionSeq));
    }

    public void enqueueSelfHealingCleanup(Collection<Long> staleTopicIds) {
        if (staleTopicIds == null || staleTopicIds.isEmpty()) return;
        MapSqlParameterSource[] batchParams = staleTopicIds.stream()
                .map(id -> new MapSqlParameterSource("scope", TOPIC_SCOPE).addValue("targetId", id))
                .toArray(MapSqlParameterSource[]::new);
        jdbc.batchUpdate("""
                INSERT INTO system.search_index_dirty (scope, target_id, revision_seq)
                VALUES (:scope, :targetId, nextval('system.search_index_dirty_seq'))
                ON CONFLICT (scope, target_id) DO UPDATE
                    SET revision_seq = EXCLUDED.revision_seq
                """, batchParams);
    }

    public List<SearchIndexForumTopicProjection> loadPublicTopicsAfterId(long afterId, int limit) {
        List<RawTopicRow> rows = jdbc.query("""
                SELECT t.id, t.title, b.name AS board_name, b.view_access AS board_access,
                       t.view_access AS topic_access, t.search_text, t.last_reply_at
                FROM forum.topic t
                JOIN forum.board b ON b.id = t.board_id
                WHERE t.id > :afterId AND t.status = 'PUBLISHED' AND b.status = 'ACTIVE' AND %s
                ORDER BY t.id ASC
                LIMIT :limit
                """.formatted(AUTHOR_STANDING),
                new MapSqlParameterSource("afterId", afterId).addValue("limit", limit), (rs, rowNum) -> {
                    OffsetDateTime lastReply = rs.getObject("last_reply_at", OffsetDateTime.class);
                    return new RawTopicRow(
                            rs.getLong("id"),
                            rs.getString("title"),
                            rs.getString("board_name"),
                            rs.getString("board_access"),
                            rs.getString("topic_access"),
                            rs.getString("search_text"),
                            lastReply == null ? 0L : lastReply.toInstant().toEpochMilli(),
                            true
                    );
                });
        return enrichTopicDocuments(rows);
    }

    public DirtyTopicBatch loadDirtyTopics(List<DirtyEntry> dirtyEntries) {
        if (dirtyEntries == null || dirtyEntries.isEmpty()) {
            return new DirtyTopicBatch(List.of(), List.of());
        }
        List<Long> targetIds = dirtyEntries.stream().map(DirtyEntry::targetId).distinct().toList();
        List<RawTopicRow> found = jdbc.query("""
                SELECT t.id, t.title, b.name AS board_name, b.view_access AS board_access,
                       t.view_access AS topic_access, t.search_text, t.last_reply_at,
                       (t.status = 'PUBLISHED' AND b.status = 'ACTIVE' AND %s) AS is_listed
                FROM forum.topic t
                JOIN forum.board b ON b.id = t.board_id
                WHERE t.id IN (:topicIds)
                ORDER BY t.id ASC
                """.formatted(AUTHOR_STANDING),
                new MapSqlParameterSource("topicIds", targetIds), (rs, rowNum) -> {
                    OffsetDateTime lastReply = rs.getObject("last_reply_at", OffsetDateTime.class);
                    return new RawTopicRow(
                            rs.getLong("id"),
                            rs.getString("title"),
                            rs.getString("board_name"),
                            rs.getString("board_access"),
                            rs.getString("topic_access"),
                            rs.getString("search_text"),
                            lastReply == null ? 0L : lastReply.toInstant().toEpochMilli(),
                            rs.getBoolean("is_listed")
                    );
                });

        Map<Long, RawTopicRow> foundById = new LinkedHashMap<>(found.size());
        for (RawTopicRow row : found) {
            foundById.put(row.id(), row);
        }

        List<RawTopicRow> listed = new ArrayList<>();
        List<String> deleteIds = new ArrayList<>();
        for (Long targetId : targetIds) {
            RawTopicRow row = foundById.get(targetId);
            if (row != null && row.listed()) {
                listed.add(row);
            } else {
                deleteIds.add(Long.toString(targetId));
            }
        }
        return new DirtyTopicBatch(enrichTopicDocuments(listed), List.copyOf(deleteIds));
    }

    /**
     * 探测当前已登录用户是否存在外部公开索引未覆盖但其在关系库中有权检索到的特权或受限正文帖子。
     *
     * <p>包含两类场景：</p>
     * <ol>
     *   <li>帖子自身开启了受限阅读门槛（{@code t.view_access <> 'PUBLIC'}，如登录/VIP/已回复解锁正文），且关键词命中其正文；</li>
     *   <li>查看者作为帖子作者或版块版主，拥有超出普通版块层级过滤条件的特权可见帖子。</li>
     * </ol>
     */
    public boolean hasPrivilegedOrRestrictedBodyMatch(String keyword, ForumSearchViewer viewer) {
        if (viewer == null || viewer.userId() == null || viewer.userId() <= 0) return false;
        List<String> tokens = splitTokens(keyword);
        if (tokens.isEmpty()) return false;
        if (viewer.moderator()) return true;

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("viewerId", viewer.userId())
                .addValue("vip", viewer.vip());

        List<String> tokenClauses = new ArrayList<>(tokens.size());
        for (int index = 0; index < tokens.size(); index++) {
            String token = tokens.get(index);
            String param = "pkw_" + index;
            params.addValue(param, "%" + SqlLikePatterns.escape(token) + "%");
            if (isTrigramIndexable(token)) {
                tokenClauses.add("t.id IN ("
                        + "SELECT matched.id FROM forum.topic matched"
                        + " WHERE matched.status = 'PUBLISHED'"
                        + " AND (matched.title ILIKE :" + param + " ESCAPE '\\'"
                        + " OR matched.search_text ILIKE :" + param + " ESCAPE '\\')"
                        + " UNION "
                        + "SELECT tt.topic_id FROM forum.topic_tag tt"
                        + " JOIN forum.tag tg ON tg.id = tt.tag_id"
                        + " WHERE tg.name ILIKE :" + param + " ESCAPE '\\')");
            } else {
                tokenClauses.add("(t.title ILIKE :" + param + " ESCAPE '\\'"
                        + " OR t.search_text ILIKE :" + param + " ESCAPE '\\'"
                        + " OR EXISTS (SELECT 1 FROM forum.topic_tag tt JOIN forum.tag tg ON tg.id = tt.tag_id"
                        + " WHERE tt.topic_id = t.id AND tg.name ILIKE :" + param + " ESCAPE '\\'))");
            }
        }
        String tokenWhere = String.join(" AND ", tokenClauses);

        return hasRestrictedBodyMatch(params, tokenWhere)
                || hasAuthorTopicMatch(params, tokenWhere)
                || hasBoardModeratorTopicMatch(params, tokenWhere);
    }

    private boolean hasRestrictedBodyMatch(MapSqlParameterSource params, String tokenWhere) {
        Boolean exists = jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1
                    FROM forum.topic t
                    JOIN forum.board b ON b.id = t.board_id
                    WHERE t.status = 'PUBLISHED'
                      AND t.view_access <> 'PUBLIC'
                      AND %s
                      AND b.status = 'ACTIVE'
                      AND (b.view_access = 'PUBLIC' OR b.view_access = 'SIGNIN' OR (b.view_access = 'VIP' AND :vip))
                      AND (t.view_access = 'SIGNIN'
                           OR (t.view_access = 'VIP' AND :vip)
                           OR (t.view_access = 'REPLY' AND EXISTS (
                               SELECT 1 FROM forum.reply r
                               WHERE r.topic_id = t.id AND r.author_id = :viewerId AND r.status = 'PUBLISHED')))
                      AND %s
                )
                """.formatted(AUTHOR_STANDING, tokenWhere), params, Boolean.class);
        return Boolean.TRUE.equals(exists);
    }

    private boolean hasAuthorTopicMatch(MapSqlParameterSource params, String tokenWhere) {
        Boolean exists = jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1
                    FROM forum.topic t
                    WHERE t.status = 'PUBLISHED'
                      AND t.author_id = :viewerId
                      AND %s
                      AND %s
                )
                """.formatted(AUTHOR_STANDING, tokenWhere), params, Boolean.class);
        return Boolean.TRUE.equals(exists);
    }

    private boolean hasBoardModeratorTopicMatch(MapSqlParameterSource params, String tokenWhere) {
        List<Long> moderatedBoardIds = jdbc.queryForList("""
                SELECT bm.board_id
                FROM forum.board_moderator bm
                WHERE bm.user_id = :viewerId
                """, params, Long.class);
        if (moderatedBoardIds.isEmpty()) return false;
        MapSqlParameterSource boardParams = new MapSqlParameterSource(params.getValues())
                .addValue("moderatedBoardIds", moderatedBoardIds);
        Boolean exists = jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1
                    FROM forum.topic t
                    WHERE t.board_id IN (:moderatedBoardIds)
                      AND t.status = 'PUBLISHED'
                      AND %s
                      AND %s
                )
                """.formatted(AUTHOR_STANDING, tokenWhere), boardParams, Boolean.class);
        return Boolean.TRUE.equals(exists);
    }

    private List<SearchIndexForumTopicProjection> enrichTopicDocuments(List<RawTopicRow> rows) {
        if (rows.isEmpty()) return List.of();
        List<Long> ids = rows.stream().map(RawTopicRow::id).toList();
        Map<Long, List<String>> tagsByTopic = new LinkedHashMap<>();
        jdbc.query("""
                SELECT tt.topic_id, tg.name
                FROM forum.topic_tag tt
                JOIN forum.tag tg ON tg.id = tt.tag_id
                WHERE tt.topic_id IN (:topicIds)
                ORDER BY tt.topic_id, tg.id
                """, new MapSqlParameterSource("topicIds", ids), rs -> {
            tagsByTopic.computeIfAbsent(rs.getLong("topic_id"), ignored -> new ArrayList<>())
                    .add(rs.getString("name"));
        });
        List<SearchIndexForumTopicProjection> docs = new ArrayList<>(rows.size());
        for (RawTopicRow row : rows) {
            // 仅帖子自身未设特殊正文门槛（topic_access = 'PUBLIC'）时才收录正文；版块门槛由 boardAccess 过滤器与回填复核双重保护
            boolean topicBodyPublic = "PUBLIC".equals(row.topicAccess());
            String indexedBody = topicBodyPublic && row.searchText() != null ? row.searchText() : "";
            docs.add(new SearchIndexForumTopicProjection(
                    row.id(),
                    row.title() == null ? "" : row.title(),
                    List.copyOf(tagsByTopic.getOrDefault(row.id(), List.of())),
                    row.boardName() == null ? "" : row.boardName(),
                    row.boardAccess() == null ? "PUBLIC" : row.boardAccess(),
                    indexedBody,
                    row.lastReplyAtEpochMs()
            ));
        }
        return List.copyOf(docs);
    }

    private static boolean isTrigramIndexable(String token) {
        int run = 0;
        for (int i = 0; i < token.length(); ) {
            int cp = token.codePointAt(i);
            i += Character.charCount(cp);
            if (Character.isLetterOrDigit(cp)) {
                run++;
                if (run >= 3) {
                    return true;
                }
            } else {
                run = 0;
            }
        }
        return false;
    }

    private static List<String> splitTokens(String keyword) {
        if (keyword == null || keyword.isBlank()) return List.of();
        String[] parts = keyword.trim().split("\\s+");
        LinkedHashSet<String> unique = new LinkedHashSet<>();
        for (String part : parts) {
            if (!part.isBlank()) {
                unique.add(part.trim());
                if (unique.size() >= 6) break;
            }
        }
        return List.copyOf(unique);
    }

    private record RawTopicRow(
            long id,
            String title,
            String boardName,
            String boardAccess,
            String topicAccess,
            String searchText,
            long lastReplyAtEpochMs,
            boolean listed
    ) {
    }
}
