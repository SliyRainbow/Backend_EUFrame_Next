package com.eypasoft.euframe.recommendation.feedback.adapter.out.persistence;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.recommendation.feedback.application.port.out.RecommendationFeedbackPort;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;

/**
 * 不感兴趣的三张表。都按人读：作品沿 idx_dismissed_article_user_recent，作者、标签沿主键前缀
 * （每人至多几百行，按时间排序在内存里做，不值得再建一条索引）。
 */
@Repository
public class JdbcRecommendationFeedbackAdapter implements RecommendationFeedbackPort {
    private static final RowMapper<Entry> ARTICLE = (rs, rowNumber) ->
            new Entry(rs.getLong("article_id"), rs.getObject("dismissed_at", OffsetDateTime.class).toInstant());
    private static final RowMapper<Entry> AUTHOR = (rs, rowNumber) ->
            new Entry(rs.getLong("author_id"), rs.getObject("muted_at", OffsetDateTime.class).toInstant());
    private static final RowMapper<Entry> TAG = (rs, rowNumber) ->
            new Entry(rs.getLong("tag_id"), rs.getObject("muted_at", OffsetDateTime.class).toInstant());

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcRecommendationFeedbackAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void dismissArticle(long userId, long articleId, Instant at) {
        jdbc.update("""
                INSERT INTO recommendation.dismissed_article (user_id, article_id, dismissed_at)
                VALUES (:userId, :articleId, :at)
                ON CONFLICT (user_id, article_id) DO UPDATE SET dismissed_at = EXCLUDED.dismissed_at
                """, user(userId).addValue("articleId", articleId).addValue("at", utc(at)));
    }

    /** 沿索引数到第 keep 部，更早的删掉；没超出时 OFFSET 之后什么也没有，删 0 行。 */
    @Override
    public void trimDismissedArticles(long userId, int keep) {
        jdbc.update("""
                DELETE FROM recommendation.dismissed_article dismissed
                USING (
                    SELECT article_id
                    FROM recommendation.dismissed_article
                    WHERE user_id = :userId
                    ORDER BY dismissed_at DESC, article_id DESC
                    OFFSET :keep
                ) expired
                WHERE dismissed.user_id = :userId AND dismissed.article_id = expired.article_id
                """, user(userId).addValue("keep", keep));
    }

    @Override
    public void restoreArticle(long userId, long articleId) {
        jdbc.update("DELETE FROM recommendation.dismissed_article WHERE user_id = :userId AND article_id = :articleId",
                user(userId).addValue("articleId", articleId));
    }

    @Override
    public int restoreAllArticles(long userId) {
        return jdbc.update("DELETE FROM recommendation.dismissed_article WHERE user_id = :userId", user(userId));
    }

    @Override
    public PageResult<Entry> findDismissedArticles(long userId, PageWindow page) {
        List<Entry> rows = jdbc.query("""
                SELECT article_id, dismissed_at
                FROM recommendation.dismissed_article
                WHERE user_id = :userId
                ORDER BY dismissed_at DESC, article_id DESC
                LIMIT :limit OFFSET :offset
                """, user(userId).addValue("limit", page.size()).addValue("offset", page.offset()), ARTICLE);
        Long total = jdbc.queryForObject("SELECT count(*) FROM recommendation.dismissed_article WHERE user_id = :userId",
                user(userId), Long.class);
        return PageResult.of(rows, page, total == null ? 0 : total);
    }

    @Override
    public List<Long> recentDismissedArticleIds(long userId, int limit) {
        return jdbc.queryForList("""
                SELECT article_id
                FROM recommendation.dismissed_article
                WHERE user_id = :userId
                ORDER BY dismissed_at DESC, article_id DESC
                LIMIT :limit
                """, user(userId).addValue("limit", limit), Long.class);
    }

    @Override
    public void muteAuthor(long userId, long authorId, Instant at) {
        jdbc.update("""
                INSERT INTO recommendation.muted_author (user_id, author_id, muted_at)
                VALUES (:userId, :authorId, :at)
                ON CONFLICT (user_id, author_id) DO UPDATE SET muted_at = EXCLUDED.muted_at
                """, user(userId).addValue("authorId", authorId).addValue("at", utc(at)));
    }

    @Override
    public void unmuteAuthor(long userId, long authorId) {
        jdbc.update("DELETE FROM recommendation.muted_author WHERE user_id = :userId AND author_id = :authorId",
                user(userId).addValue("authorId", authorId));
    }

    @Override
    public boolean isAuthorMuted(long userId, long authorId) {
        return !jdbc.queryForList("""
                SELECT 1 FROM recommendation.muted_author WHERE user_id = :userId AND author_id = :authorId
                """, user(userId).addValue("authorId", authorId), Integer.class).isEmpty();
    }

    @Override
    public List<Entry> findMutedAuthors(long userId) {
        return jdbc.query("""
                SELECT author_id, muted_at FROM recommendation.muted_author
                WHERE user_id = :userId
                ORDER BY muted_at DESC, author_id DESC
                """, user(userId), AUTHOR);
    }

    @Override
    public void muteTag(long userId, long tagId, Instant at) {
        jdbc.update("""
                INSERT INTO recommendation.muted_tag (user_id, tag_id, muted_at)
                VALUES (:userId, :tagId, :at)
                ON CONFLICT (user_id, tag_id) DO UPDATE SET muted_at = EXCLUDED.muted_at
                """, user(userId).addValue("tagId", tagId).addValue("at", utc(at)));
    }

    @Override
    public void unmuteTags(long userId, Collection<Long> tagIds) {
        if (tagIds.isEmpty()) return;
        jdbc.update("DELETE FROM recommendation.muted_tag WHERE user_id = :userId AND tag_id IN (:tagIds)",
                user(userId).addValue("tagIds", tagIds));
    }

    @Override
    public List<Entry> findMutedTags(long userId) {
        return jdbc.query("""
                SELECT tag_id, muted_at FROM recommendation.muted_tag
                WHERE user_id = :userId
                ORDER BY muted_at DESC, tag_id DESC
                """, user(userId), TAG);
    }

    private static MapSqlParameterSource user(long userId) {
        return new MapSqlParameterSource("userId", userId);
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
