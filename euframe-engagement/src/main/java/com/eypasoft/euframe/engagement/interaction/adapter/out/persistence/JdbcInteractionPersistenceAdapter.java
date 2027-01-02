package com.eypasoft.euframe.engagement.interaction.adapter.out.persistence;

import com.eypasoft.euframe.engagement.interaction.application.port.out.CommentViewerPolicy;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.utils.JdbcValues;
import com.eypasoft.euframe.engagement.interaction.application.port.out.InteractionPersistencePort;
import com.eypasoft.euframe.user.api.AccountStandingSql;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

@Repository
public class JdbcInteractionPersistenceAdapter implements InteractionPersistencePort {
    /** 评论者没被封禁（判定归用户模块）；刚发出的评论不用查——评论者刚通过登录校验 */
    private static final String COMMENTER_IN_GOOD_STANDING = AccountStandingSql.inGoodStanding("c.user_id");
    private static final int CHILD_PREVIEW_LIMIT = 3;

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcInteractionPersistenceAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean isArticleLiked(long articleId, long actorId) {
        Boolean liked = jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM interaction.article_reaction
                    WHERE article_id = :articleId AND user_id = :actorId AND reaction_type = 'LIKE'
                )
                """, Map.of("articleId", articleId, "actorId", actorId), Boolean.class);
        return Boolean.TRUE.equals(liked);
    }

    @Override
    public java.util.Set<Long> findLikedArticleIds(long actorId, java.util.Collection<Long> articleIds) {
        return java.util.Set.copyOf(jdbc.queryForList("""
                SELECT article_id FROM interaction.article_reaction
                WHERE user_id = :actorId AND reaction_type = 'LIKE' AND article_id IN (:articleIds)
                """, new MapSqlParameterSource("actorId", actorId).addValue("articleIds", articleIds), Long.class));
    }

    @Override
    @Transactional
    public boolean addArticleLike(long articleId, long actorId) {
        return jdbc.update("""
                WITH inserted AS (
                    INSERT INTO interaction.article_reaction (article_id, user_id, reaction_type)
                    VALUES (:articleId, :actorId, 'LIKE')
                    ON CONFLICT (article_id, user_id, reaction_type) DO NOTHING
                    RETURNING 1
                )
                INSERT INTO content.article_stat (article_id, like_count)
                SELECT :articleId, 1 FROM inserted
                ON CONFLICT (article_id) DO UPDATE
                SET like_count = content.article_stat.like_count + 1, updated_at = CURRENT_TIMESTAMP
                """, Map.of("articleId", articleId, "actorId", actorId)) > 0;
    }

    @Override
    @Transactional
    public boolean removeArticleLike(long articleId, long actorId) {
        return jdbc.update("""
                WITH deleted AS (
                    DELETE FROM interaction.article_reaction
                    WHERE article_id = :articleId AND user_id = :actorId AND reaction_type = 'LIKE'
                    RETURNING 1
                )
                UPDATE content.article_stat
                SET like_count = GREATEST(0, like_count - 1), updated_at = CURRENT_TIMESTAMP
                WHERE article_id = :articleId AND EXISTS (SELECT 1 FROM deleted)
                """, Map.of("articleId", articleId, "actorId", actorId)) > 0;
    }

    @Override
    @Transactional(readOnly = true)
    public CommentSlice findComments(long articleId, long actorId, Long cursor, int size, boolean hot) {
        return findRoots(articleId, actorId, cursor, size, hot, null, Set.of());
    }

    @Override
    @Transactional(readOnly = true)
    public CommentSlice findComments(
            long articleId, long actorId, Long cursor, int size, boolean hot, Set<Long> excludedAuthorIds
    ) {
        return findRoots(articleId, actorId, cursor, size, hot, null,
                excludedAuthorIds == null ? Set.of() : excludedAuthorIds);
    }

    private CommentSlice findRoots(
            long articleId, long actorId, Long cursor, int size, boolean hot, Long rootId, Set<Long> excludedAuthorIds
    ) {
        boolean filterBlocked = excludedAuthorIds != null && !excludedAuthorIds.isEmpty();
        // 置顶根评论始终排在最前；HOT 用 (pinned, like_count, id)、LATEST 用 (pinned, id) 行值比较做 keyset 翻页
        String cursorClause = cursor == null ? "" : hot
                ? """
                   AND (c.pinned, c.like_count, c.id) < (
                      SELECT c2.pinned, c2.like_count, c2.id FROM interaction.comment c2 WHERE c2.id = :cursor
                  )\s"""
                : """
                   AND (c.pinned, c.id) < (
                      SELECT c2.pinned, c2.id FROM interaction.comment c2 WHERE c2.id = :cursor
                  )\s""";
        if (rootId != null) cursorClause += " AND c.id = :rootId ";
        if (filterBlocked) {
            cursorClause += " AND (c.guest_author_name IS NOT NULL OR c.user_id NOT IN (:excludedAuthorIds)) ";
        }
        String orderClause = hot
                ? " ORDER BY c.pinned DESC, c.like_count DESC, c.id DESC "
                : " ORDER BY c.pinned DESC, c.id DESC ";
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("articleId", articleId)
                .addValue("actorId", actorId)
                .addValue("limit", size + 1);
        if (cursor != null) parameters.addValue("cursor", cursor);
        if (rootId != null) parameters.addValue("rootId", rootId);
        if (filterBlocked) parameters.addValue("excludedAuthorIds", excludedAuthorIds);

        List<CommentRecord> fetched = jdbc.query("""
                SELECT c.id, c.user_id, c.reply_to_user_id, c.content_text, c.content_html, c.created_at, c.like_count, c.mention_user_ids,
                       EXISTS (
                           SELECT 1 FROM interaction.comment_reaction cr
                           WHERE cr.comment_id = c.id AND cr.user_id = :actorId AND cr.reaction_type = 'LIKE'
                       ) AS liked,
                       %s AS author_in_good_standing,
                       c.guest_author_name, c.guest_reply_to_name, c.pinned, c.edited_at
                FROM interaction.comment c
                WHERE c.article_id = :articleId AND c.parent_id IS NULL AND c.status = 'VISIBLE'
                """.formatted(COMMENTER_IN_GOOD_STANDING) + cursorClause + orderClause + """
                LIMIT :limit
                """, parameters, this::mapComment);

        boolean hasMore = fetched.size() > size;
        List<CommentRecord> roots = new ArrayList<>(fetched.subList(0, Math.min(size, fetched.size())));
        if (roots.isEmpty()) return new CommentSlice(List.of(), null, false);

        List<Long> rootIds = roots.stream().map(CommentRecord::id).toList();
        Map<Long, List<CommentRecord>> childrenByRoot = new LinkedHashMap<>();
        String childFilterClause = filterBlocked
                ? " AND (child.guest_author_name IS NOT NULL OR child.user_id NOT IN (:excludedAuthorIds)) "
                : "";
        MapSqlParameterSource childParams = new MapSqlParameterSource()
                .addValue("rootIds", rootIds)
                .addValue("actorId", actorId);
        if (filterBlocked) childParams.addValue("excludedAuthorIds", excludedAuthorIds);
        jdbc.query("""
                SELECT c.parent_id, c.id, c.user_id, c.reply_to_user_id, c.content_text, c.content_html, c.created_at, c.like_count, c.mention_user_ids,
                       EXISTS (
                           SELECT 1 FROM interaction.comment_reaction cr
                           WHERE cr.comment_id = c.id AND cr.user_id = :actorId AND cr.reaction_type = 'LIKE'
                       ) AS liked,
                       %s AS author_in_good_standing,
                       c.guest_author_name, c.guest_reply_to_name, c.pinned, c.edited_at
                FROM unnest(CAST(ARRAY[:rootIds] AS bigint[])) AS root(id)
                CROSS JOIN LATERAL (
                    SELECT child.* FROM interaction.comment child
                    WHERE child.parent_id = root.id AND child.status = 'VISIBLE'
                    %s
                    ORDER BY child.id LIMIT 3
                ) c
                ORDER BY c.parent_id, c.id ASC
                """.formatted(COMMENTER_IN_GOOD_STANDING, childFilterClause), childParams, rs -> {
            while (rs.next()) {
                childrenByRoot.computeIfAbsent(rs.getLong("parent_id"), ignored -> new ArrayList<>())
                        .add(mapComment(rs, 0));
            }
            return null;
        });

        Map<Long, Long> childCounts = new LinkedHashMap<>();
        List<Long> overflowRootIds = new ArrayList<>();
        for (Long id : rootIds) {
            int previewCount = childrenByRoot.getOrDefault(id, List.of()).size();
            if (previewCount < CHILD_PREVIEW_LIMIT) {
                childCounts.put(id, (long) previewCount);
            } else {
                overflowRootIds.add(id);
            }
        }
        if (!overflowRootIds.isEmpty()) {
            String countFilterClause = filterBlocked
                    ? " AND (guest_author_name IS NOT NULL OR user_id NOT IN (:excludedAuthorIds)) "
                    : "";
            MapSqlParameterSource countParams = new MapSqlParameterSource("overflowRootIds", overflowRootIds);
            if (filterBlocked) countParams.addValue("excludedAuthorIds", excludedAuthorIds);
            jdbc.query("""
                    SELECT parent_id, count(*) AS total FROM interaction.comment
                    WHERE parent_id IN (:overflowRootIds) AND status = 'VISIBLE' %s GROUP BY parent_id
                    """.formatted(countFilterClause), countParams, rs -> {
                while (rs.next()) childCounts.put(rs.getLong("parent_id"), rs.getLong("total"));
                return null;
            });
        }
        List<CommentRecord> assembled = roots.stream().map(root -> new CommentRecord(
                root.id(), root.userId(), root.replyToUserId(), root.content(), root.contentHtml(), root.createdAt(),
                root.likeCount(), root.liked(), root.mentionUserIds(),
                childrenByRoot.getOrDefault(root.id(), List.of()), root.authorInGoodStanding(),
                root.guestAuthorName(), root.guestReplyToName(), childCounts.getOrDefault(root.id(), 0L),
                root.pinned(), root.editedAt()
        )).toList();
        Long nextCursor = hasMore ? assembled.getLast().id() : null;
        return new CommentSlice(assembled, nextCursor, hasMore);
    }

    @Override
    @Transactional(readOnly = true)
    public CommentSlice findChildren(long articleId, long rootId, long actorId, Long cursor, int size) {
        return findChildren(articleId, rootId, actorId, cursor, size, Set.of());
    }

    @Override
    @Transactional(readOnly = true)
    public CommentSlice findChildren(
            long articleId, long rootId, long actorId, Long cursor, int size, Set<Long> excludedAuthorIds
    ) {
        boolean filterBlocked = excludedAuthorIds != null && !excludedAuthorIds.isEmpty();
        var parameters = new MapSqlParameterSource().addValue("articleId", articleId).addValue("rootId", rootId)
                .addValue("actorId", actorId).addValue("cursor", cursor == null ? 0L : cursor).addValue("limit", size + 1);
        if (filterBlocked) parameters.addValue("excludedAuthorIds", excludedAuthorIds);
        String blockedClause = filterBlocked
                ? " AND (c.guest_author_name IS NOT NULL OR c.user_id NOT IN (:excludedAuthorIds)) "
                : "";
        var rows = jdbc.query("""
                SELECT c.id, c.user_id, c.reply_to_user_id, c.content_text, c.content_html, c.created_at,
                       c.like_count, c.mention_user_ids, c.guest_author_name, c.guest_reply_to_name,
                       c.pinned, c.edited_at,
                       EXISTS (SELECT 1 FROM interaction.comment_reaction reaction
                               WHERE reaction.comment_id = c.id AND reaction.user_id = :actorId
                                 AND reaction.reaction_type = 'LIKE') AS liked,
                       %s AS author_in_good_standing
                FROM interaction.comment c JOIN interaction.comment root ON root.id = c.parent_id
                WHERE c.article_id = :articleId AND c.parent_id = :rootId AND c.status = 'VISIBLE'
                  AND root.status = 'VISIBLE' AND c.id > :cursor %s
                ORDER BY c.id LIMIT :limit
                """.formatted(COMMENTER_IN_GOOD_STANDING, blockedClause), parameters, this::mapComment);
        boolean hasMore = rows.size() > size;
        var page = List.copyOf(rows.subList(0, Math.min(size, rows.size())));
        return new CommentSlice(page, hasMore ? page.getLast().id() : null, hasMore);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<CommentRecord> findThreadContaining(long articleId, long commentId, long actorId) {
        return findThreadContaining(articleId, commentId, actorId, Set.of());
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<CommentRecord> findThreadContaining(
            long articleId, long commentId, long actorId, Set<Long> excludedAuthorIds
    ) {
        Set<Long> blocked = excludedAuthorIds == null ? Set.of() : excludedAuthorIds;
        var target = findVisibleComment(articleId, commentId);
        if (target.isEmpty()) return Optional.empty();
        if (!blocked.isEmpty()
                && (target.get().guestAuthorName() == null || target.get().guestAuthorName().isBlank())
                && blocked.contains(target.get().userId())) {
            return Optional.empty();
        }
        long rootId = target.get().parentId() == null ? commentId : target.get().parentId();
        var roots = findRoots(articleId, actorId, null, 1, false, rootId, blocked).roots();
        if (roots.isEmpty()) return Optional.empty();
        var root = roots.getFirst();
        if (commentId == rootId || root.children().stream().anyMatch(child -> child.id() == commentId)) return Optional.of(root);
        var children = new ArrayList<>(root.children());
        findChildren(articleId, rootId, actorId, commentId - 1, 1, blocked).roots().stream()
                .filter(child -> child.id() == commentId).findFirst().ifPresent(children::add);
        return Optional.of(new CommentRecord(root.id(), root.userId(), root.replyToUserId(), root.content(), root.contentHtml(),
                root.createdAt(), root.likeCount(), root.liked(), root.mentionUserIds(), children,
                root.authorInGoodStanding(), root.guestAuthorName(), root.guestReplyToName(), root.childCount(),
                root.pinned(), root.editedAt()));
    }

    @Override
    public Optional<CommentTarget> findVisibleComment(long articleId, long commentId) {
        return jdbc.query("""
                SELECT c.id, c.user_id, c.parent_id, c.guest_author_name, c.content_text, %s AS author_in_good_standing
                FROM interaction.comment c
                WHERE c.id = :commentId AND c.article_id = :articleId AND c.status = 'VISIBLE'
                """.formatted(COMMENTER_IN_GOOD_STANDING), Map.of("articleId", articleId, "commentId", commentId), (rs, rowNumber) -> new CommentTarget(
                rs.getLong("id"), rs.getLong("user_id"), JdbcValues.nullableLong(rs, "parent_id"),
                rs.getBoolean("author_in_good_standing"), rs.getString("guest_author_name"), rs.getString("content_text")
        )).stream().findFirst();
    }

    @Override
    public boolean isUserInThread(long articleId, long rootCommentId, long userId) {
        Boolean present = jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM interaction.comment
                    WHERE article_id = :articleId AND status = 'VISIBLE' AND user_id = :userId
                      AND (id = :rootId OR parent_id = :rootId)
                )
                """, Map.of("articleId", articleId, "rootId", rootCommentId, "userId", userId), Boolean.class);
        return Boolean.TRUE.equals(present);
    }

    @Override
    @Transactional
    public CommentRecord createComment(
            long articleId, long actorId, Long rootCommentId, Long replyToUserId,
            String contentText, String contentHtml, List<Long> mentionUserIds, boolean pending
    ) {
        return createComment(articleId, actorId, rootCommentId, replyToUserId,
                contentText, contentHtml, mentionUserIds, pending, null);
    }

    @Override
    @Transactional
    public CommentRecord createComment(
            long articleId, long actorId, Long rootCommentId, Long replyToUserId,
            String contentText, String contentHtml, List<Long> mentionUserIds, boolean pending,
            String guestReplyToName
    ) {
        if (rootCommentId != null) CommentThreadLocks.requireVisibleRoot(jdbc, articleId, rootCommentId);
        String initialStatus = pending ? "PENDING" : "VISIBLE";
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("articleId", articleId)
                .addValue("actorId", actorId)
                .addValue("rootId", rootCommentId)
                .addValue("replyToUserId", replyToUserId)
                .addValue("guestReplyToName", guestReplyToName)
                .addValue("content", contentText)
                .addValue("contentHtml", contentHtml)
                .addValue("status", initialStatus)
                .addValue("mentions", toBigintArrayLiteral(mentionUserIds));
        GeneratedKeyHolder keyHolder = new GeneratedKeyHolder();
        int inserted = jdbc.update("""
                INSERT INTO interaction.comment (
                    article_id, user_id, parent_id, reply_to_user_id, guest_reply_to_name,
                    content_text, content_html, status, mention_user_ids
                ) VALUES (
                    :articleId, :actorId, :rootId, :replyToUserId, :guestReplyToName,
                    :content, :contentHtml, :status, CAST(:mentions AS bigint[])
                )
                """, parameters, keyHolder, new String[]{"id"});
        if (inserted != 1 || keyHolder.getKey() == null) {
            throw new BusinessException(500, "评论保存失败");
        }
        long commentId = keyHolder.getKey().longValue();
        if (!pending) {
            jdbc.update("""
                    INSERT INTO content.article_stat (article_id, comment_count)
                    VALUES (:articleId, 1)
                    ON CONFLICT (article_id) DO UPDATE
                    SET comment_count = content.article_stat.comment_count + 1,
                        updated_at = CURRENT_TIMESTAMP
                    """, Map.of("articleId", articleId));
        }
        return jdbc.query("""
                SELECT id, user_id, reply_to_user_id, content_text, content_html, created_at, like_count, mention_user_ids, FALSE AS liked,
                       TRUE AS author_in_good_standing,
                       guest_author_name, guest_reply_to_name, pinned, edited_at
                FROM interaction.comment WHERE id = :commentId
                """, Map.of("commentId", commentId), this::mapComment).stream().findFirst()
                .orElseThrow(() -> new BusinessException(500, "评论保存后读取失败"));
    }

    @Override
    @Transactional
    public boolean addCommentLike(long articleId, long commentId, long actorId) {
        return jdbc.update("""
                WITH inserted AS (
                    INSERT INTO interaction.comment_reaction (comment_id, user_id, reaction_type)
                    SELECT id, :actorId, 'LIKE' FROM interaction.comment
                    WHERE id = :commentId AND article_id = :articleId AND status = 'VISIBLE'
                    ON CONFLICT (comment_id, user_id, reaction_type) DO NOTHING
                    RETURNING 1
                )
                UPDATE interaction.comment
                SET like_count = like_count + 1, updated_at = CURRENT_TIMESTAMP, version = version + 1
                WHERE id = :commentId AND EXISTS (SELECT 1 FROM inserted)
                """, Map.of("articleId", articleId, "commentId", commentId, "actorId", actorId)) > 0;
    }

    @Override
    @Transactional
    public boolean removeCommentLike(long articleId, long commentId, long actorId) {
        return jdbc.update("""
                WITH deleted AS (
                    DELETE FROM interaction.comment_reaction cr
                    USING interaction.comment c
                    WHERE cr.comment_id = c.id AND c.id = :commentId AND c.article_id = :articleId
                      AND cr.user_id = :actorId AND cr.reaction_type = 'LIKE'
                    RETURNING 1
                )
                UPDATE interaction.comment
                SET like_count = GREATEST(0, like_count - 1), updated_at = CURRENT_TIMESTAMP, version = version + 1
                WHERE id = :commentId AND EXISTS (SELECT 1 FROM deleted)
                """, Map.of("articleId", articleId, "commentId", commentId, "actorId", actorId)) > 0;
    }

    @Override
    @Transactional(readOnly = true)
    public UserCommentSlice findUserComments(long userId, int offset, int size,
                                             CommentViewerPolicy.Audience audience) {
        if (audience.ratings().isEmpty() || audience.articleTypes().isEmpty()) return new UserCommentSlice(List.of(), 0);
        Map<String, Object> parameters = Map.of("userId", userId, "offset", offset, "limit", size,
                "ratings", audience.ratings(), "articleTypes", audience.articleTypes());
        // 封禁账号的评论不再列在他的主页上；评在了封禁作者的作品下（作品已打不开）的也不列
        String predicate = """
                c.user_id = :userId
                AND c.status = 'VISIBLE'
                AND a.status = 'PUBLISHED'
                AND a.visibility = 'PUBLIC'
                AND a.content_rating IN (:ratings) AND a.article_type IN (:articleTypes)
                AND (c.parent_id IS NULL OR EXISTS (
                    SELECT 1 FROM interaction.comment root WHERE root.id = c.parent_id AND root.status = 'VISIBLE'
                ))
                AND a.deleted_at IS NULL
                """ + " AND " + COMMENTER_IN_GOOD_STANDING + " AND " + AccountStandingSql.inGoodStanding("a.author_id") + " ";
        List<UserCommentRecord> items = jdbc.query("""
                WITH selected AS MATERIALIZED (
                    SELECT c.id, c.created_at, a.id AS article_id, a.title AS article_title, a.article_type
                    FROM interaction.comment c
                    JOIN content.article a ON a.id = c.article_id
                    WHERE """ + " " + predicate + """
                    ORDER BY c.created_at DESC, c.id DESC
                    LIMIT :limit OFFSET :offset
                )
                SELECT c.id, c.content_text, c.created_at, c.like_count,
                       CASE WHEN c.parent_id IS NOT NULL THEN COALESCE(c.reply_to_user_id, root.user_id) ELSE NULL END AS effective_reply_to_user_id,
                       CASE
                           WHEN c.parent_id IS NULL THEN NULL
                           WHEN c.guest_reply_to_name IS NOT NULL THEN c.guest_reply_to_name
                           WHEN c.reply_to_user_id IS NULL AND root.guest_author_name IS NOT NULL THEN root.guest_author_name
                           ELSE NULL
                       END AS effective_guest_reply_to_name,
                       CASE
                           WHEN root.id IS NOT NULL
                                AND (c.reply_to_user_id IS NULL OR c.reply_to_user_id = root.user_id)
                                AND %s
                           THEN LEFT(root.content_text, 120)
                           ELSE NULL
                       END AS reply_excerpt,
                       selected.article_id, selected.article_title, selected.article_type
                FROM selected
                JOIN interaction.comment c ON c.id = selected.id
                LEFT JOIN interaction.comment root ON root.id = c.parent_id AND root.status = 'VISIBLE'
                ORDER BY selected.created_at DESC, selected.id DESC
                """.formatted(AccountStandingSql.inGoodStanding("root.user_id")), parameters, (rs, rowNumber) -> new UserCommentRecord(
                rs.getLong("id"), rs.getString("content_text"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                rs.getLong("article_id"), rs.getString("article_title"), rs.getString("article_type"),
                rs.getLong("like_count"),
                JdbcValues.nullableLong(rs, "effective_reply_to_user_id"),
                rs.getString("effective_guest_reply_to_name"),
                rs.getString("reply_excerpt")
        ));
        if (offset == 0 && items.size() < size) {
            return new UserCommentSlice(items, items.size());
        }
        Long total = jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM interaction.comment c
                JOIN content.article a ON a.id = c.article_id
                WHERE """ + " " + predicate, parameters, Long.class);
        return new UserCommentSlice(items, total == null ? 0L : total);
    }

    @Override
    public Optional<ArticleSummary> findArticleSummary(long articleId) {
        return jdbc.query("""
                SELECT id, author_id, title, article_type
                FROM content.article
                WHERE id = :articleId AND deleted_at IS NULL
                """, Map.of("articleId", articleId), (rs, rowNumber) -> new ArticleSummary(
                rs.getLong("id"), rs.getLong("author_id"), rs.getString("title"), rs.getString("article_type")
        )).stream().findFirst();
    }

    @Override
    @Transactional
    public int deleteOwnComment(long articleId, long commentId, long actorId) {
        record OwnTarget(long id, long userId, String status, String guestAuthorName) { }
        OwnTarget target = jdbc.query("""
                SELECT id, user_id, status, guest_author_name
                FROM interaction.comment
                WHERE id = :commentId AND article_id = :articleId
                """, Map.of("commentId", commentId, "articleId", articleId), (rs, rowNum) -> new OwnTarget(
                rs.getLong("id"), rs.getLong("user_id"), rs.getString("status"), rs.getString("guest_author_name")
        )).stream().findFirst().orElseThrow(() -> new BusinessException(404, "评论不存在"));

        if (target.guestAuthorName() != null || target.userId() != actorId) {
            throw new BusinessException(403, "无权删除他人的评论");
        }
        if ("DELETED".equals(target.status())) {
            return 0;
        }
        CommentThreadLocks.lockRootOf(jdbc, commentId);
        Integer visibleRemoved = jdbc.queryForObject("""
                WITH doomed AS (
                    SELECT c.id, c.article_id, c.status
                    FROM interaction.comment c
                    WHERE c.article_id = :articleId
                      AND (c.id = :commentId OR c.parent_id = :commentId)
                      AND c.status <> 'DELETED'
                    FOR UPDATE
                ), removed AS (
                    UPDATE interaction.comment c
                    SET status = 'DELETED', pinned = false, pinned_at = NULL,
                        deleted_by = :actorId, deleted_at = CURRENT_TIMESTAMP,
                        delete_reason = '作者自行删除', updated_at = CURRENT_TIMESTAMP, version = c.version + 1
                    FROM doomed d
                    WHERE c.id = d.id
                    RETURNING d.article_id, d.status AS previous_status
                ), visible AS (
                    SELECT article_id, count(*)::integer AS n FROM removed WHERE previous_status = 'VISIBLE' GROUP BY article_id
                ), counted AS (
                    UPDATE content.article_stat s
                    SET comment_count = GREATEST(0, s.comment_count - v.n), updated_at = CURRENT_TIMESTAMP
                    FROM visible v
                    WHERE s.article_id = v.article_id
                    RETURNING s.article_id
                )
                SELECT COALESCE((SELECT sum(n)::integer FROM visible), 0)
                """, new MapSqlParameterSource()
                .addValue("articleId", articleId)
                .addValue("commentId", commentId)
                .addValue("actorId", actorId), Integer.class);
        return visibleRemoved == null ? 0 : visibleRemoved;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<CommentState> findCommentState(long articleId, long commentId) {
        return jdbc.query("""
                SELECT c.user_id, c.parent_id, c.status, c.guest_author_name,
                       %s AS author_in_good_standing
                FROM interaction.comment c
                WHERE c.id = :commentId AND c.article_id = :articleId
                """.formatted(COMMENTER_IN_GOOD_STANDING),
                Map.of("articleId", articleId, "commentId", commentId),
                (rs, rowNum) -> new CommentState(
                        rs.getLong("user_id"), JdbcValues.nullableLong(rs, "parent_id"),
                        rs.getString("status"), rs.getBoolean("author_in_good_standing"),
                        rs.getString("guest_author_name")
                )).stream().findFirst();
    }

    @Override
    @Transactional
    public Optional<CommentRecord> updateOwnComment(
            long articleId, long commentId, long actorId, String contentText, String contentHtml
    ) {
        var updatedParentIds = jdbc.query("""
                UPDATE interaction.comment
                SET content_text = :contentText,
                    content_html = :contentHtml,
                    edited_at = CURRENT_TIMESTAMP,
                    updated_at = CURRENT_TIMESTAMP,
                    version = version + 1
                WHERE id = :commentId AND article_id = :articleId AND user_id = :actorId
                  AND status = 'VISIBLE' AND guest_author_name IS NULL
                RETURNING parent_id
                """, new MapSqlParameterSource()
                .addValue("articleId", articleId)
                .addValue("commentId", commentId)
                .addValue("actorId", actorId)
                .addValue("contentText", contentText)
                .addValue("contentHtml", contentHtml),
                (rs, rowNum) -> JdbcValues.nullableLong(rs, "parent_id"));
        if (updatedParentIds.isEmpty()) return Optional.empty();
        if (updatedParentIds.getFirst() == null) {
            return findRoots(articleId, actorId, null, 1, false, commentId, Set.of()).roots().stream().findFirst();
        }
        return findSingleVisibleComment(articleId, commentId, actorId);
    }

    @Override
    @Transactional
    public Optional<CommentRecord> pinComment(long articleId, long commentId, long actorId) {
        // 按作品行加锁串行化同作品置顶切换，避免并发置顶触发 uk_comment_pinned_root_per_article 冲突
        jdbc.query("SELECT id FROM content.article WHERE id = :articleId FOR UPDATE",
                Map.of("articleId", articleId), (rs, rowNum) -> rs.getLong("id"));
        jdbc.update("""
                UPDATE interaction.comment
                SET pinned = false, pinned_at = NULL, updated_at = CURRENT_TIMESTAMP, version = version + 1
                WHERE article_id = :articleId AND pinned = true AND id <> :commentId
                """, Map.of("articleId", articleId, "commentId", commentId));
        int updated = jdbc.update("""
                UPDATE interaction.comment
                SET pinned = true, pinned_at = CURRENT_TIMESTAMP, updated_at = CURRENT_TIMESTAMP, version = version + 1
                WHERE id = :commentId AND article_id = :articleId AND parent_id IS NULL AND status = 'VISIBLE'
                """, Map.of("articleId", articleId, "commentId", commentId));
        if (updated == 0) return Optional.empty();
        return findRoots(articleId, actorId, null, 1, false, commentId, Set.of()).roots().stream().findFirst();
    }

    @Override
    @Transactional
    public Optional<CommentRecord> unpinComment(long articleId, long commentId, long actorId) {
        jdbc.query("SELECT id FROM content.article WHERE id = :articleId FOR UPDATE",
                Map.of("articleId", articleId), (rs, rowNum) -> rs.getLong("id"));
        jdbc.update("""
                UPDATE interaction.comment
                SET pinned = false, pinned_at = NULL, updated_at = CURRENT_TIMESTAMP, version = version + 1
                WHERE id = :commentId AND article_id = :articleId AND pinned = true
                """, Map.of("articleId", articleId, "commentId", commentId));
        return findRoots(articleId, actorId, null, 1, false, commentId, Set.of()).roots().stream().findFirst();
    }

    private Optional<CommentRecord> findSingleVisibleComment(long articleId, long commentId, long actorId) {
        return jdbc.query("""
                SELECT c.id, c.user_id, c.reply_to_user_id, c.content_text, c.content_html, c.created_at,
                       c.like_count, c.mention_user_ids, c.guest_author_name, c.guest_reply_to_name,
                       c.pinned, c.edited_at,
                       EXISTS (
                           SELECT 1 FROM interaction.comment_reaction cr
                           WHERE cr.comment_id = c.id AND cr.user_id = :actorId AND cr.reaction_type = 'LIKE'
                       ) AS liked,
                       %s AS author_in_good_standing
                FROM interaction.comment c
                WHERE c.id = :commentId AND c.article_id = :articleId AND c.status = 'VISIBLE'
                """.formatted(COMMENTER_IN_GOOD_STANDING),
                Map.of("articleId", articleId, "commentId", commentId, "actorId", actorId),
                this::mapComment).stream().findFirst();
    }

    private CommentRecord mapComment(ResultSet rs, int rowNumber) throws SQLException {
        OffsetDateTime editedAt = rs.getObject("edited_at", OffsetDateTime.class);
        return new CommentRecord(
                rs.getLong("id"), rs.getLong("user_id"), JdbcValues.nullableLong(rs, "reply_to_user_id"),
                rs.getString("content_text"), rs.getString("content_html"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                rs.getLong("like_count"), rs.getBoolean("liked"), mentionIds(rs), List.of(),
                rs.getBoolean("author_in_good_standing"),
                rs.getString("guest_author_name"), rs.getString("guest_reply_to_name"),
                0L, rs.getBoolean("pinned"), editedAt == null ? null : editedAt.toInstant()
        );
    }

    /** List<Long> → Postgres 数组字面量（如 "{1,2}"）。元素已是 Long，不存在注入面。 */
    private static String toBigintArrayLiteral(List<Long> values) {
        if (values.isEmpty()) return "{}";
        StringBuilder literal = new StringBuilder("{");
        for (int index = 0; index < values.size(); index++) {
            if (index > 0) literal.append(',');
            literal.append(values.get(index).longValue());
        }
        return literal.append('}').toString();
    }

    /** bigint[] → List<Long>；列缺省为 '{}'，历史行不会是 null，但保持防御。 */
    private static List<Long> mentionIds(ResultSet rs) throws SQLException {
        Array array = rs.getArray("mention_user_ids");
        if (array == null) return List.of();
        try {
            Object raw = array.getArray();
            if (!(raw instanceof Long[] values)) return List.of();
            return Arrays.stream(values).filter(Objects::nonNull).toList();
        } finally {
            array.free();
        }
    }
}
