package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.application.port.out.ArticleViewPersistencePort;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.Map;

/**
 * 文章浏览计数的持久化适配器。
 *
 * <p>去重标记与计数自增在一条 CTE 里原子完成：先去重表按 (article, viewer, 天)
 * 尝试落标记，只有真正插入了新标记才给 article_stat.view_count +1——
 * 并发刷新、重试、当天重复访问都不会重复计数。标记插入带文章存在性守卫，
 * 详情读到文章到计数之间的删除竞态不会触发外键违例。</p>
 */
@Repository
public class JdbcArticleViewAdapter implements ArticleViewPersistencePort {

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcArticleViewAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean recordViewIfNew(long articleId, String viewerKey, LocalDate day) {
        return jdbc.update("""
                WITH marked AS (
                    INSERT INTO content.article_view_dedup (article_id, viewer_key, viewed_on)
                    SELECT :articleId, :viewerKey, :day
                    WHERE EXISTS (SELECT 1 FROM content.article WHERE id = :articleId)
                    ON CONFLICT DO NOTHING
                    RETURNING 1
                ), daily AS (
                    INSERT INTO content.article_view_daily AS daily (article_id, viewed_on, view_count)
                    SELECT :articleId, :day, 1 WHERE EXISTS (SELECT 1 FROM marked)
                    ON CONFLICT (viewed_on, article_id) DO UPDATE
                    SET view_count = daily.view_count + 1
                )
                INSERT INTO content.article_stat (article_id, view_count)
                SELECT :articleId, 1 WHERE EXISTS (SELECT 1 FROM marked)
                ON CONFLICT (article_id) DO UPDATE
                SET view_count = content.article_stat.view_count + 1,
                    updated_at = CURRENT_TIMESTAMP
                """, Map.of("articleId", articleId, "viewerKey", viewerKey, "day", day)) > 0;
    }

    @Override
    public int purgeViewMarksBefore(LocalDate day) {
        return jdbc.update("""
                WITH batch AS (
                    SELECT ctid FROM content.article_view_dedup WHERE viewed_on < :day
                    ORDER BY viewed_on LIMIT 5000 FOR UPDATE SKIP LOCKED
                )
                DELETE FROM content.article_view_dedup WHERE ctid IN (SELECT ctid FROM batch)
                """, Map.of("day", day));
    }

    @Override
    public int purgeDailyViewsBefore(LocalDate day) {
        return jdbc.update("""
                WITH expired AS (
                    SELECT viewed_on, article_id FROM content.article_view_daily
                    WHERE viewed_on < :day ORDER BY viewed_on, article_id LIMIT 5000 FOR UPDATE SKIP LOCKED
                ) DELETE FROM content.article_view_daily daily USING expired
                WHERE daily.viewed_on = expired.viewed_on AND daily.article_id = expired.article_id
                """, Map.of("day", day));
    }
}
