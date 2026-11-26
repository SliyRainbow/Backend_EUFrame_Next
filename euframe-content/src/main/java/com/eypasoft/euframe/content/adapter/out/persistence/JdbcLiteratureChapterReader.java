package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.application.port.out.LiteratureChapterReader;
import com.eypasoft.euframe.content.application.query.LiteratureChapterView;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 读取已发布作品的章节，读者权限由应用层统一判定；上一章、下一章按 (article_id, position) 索引定位。
 */
@Repository
public class JdbcLiteratureChapterReader implements LiteratureChapterReader {

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcLiteratureChapterReader(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<ReadableChapterRow> findReadable(long articleId, long chapterId) {
        return jdbc.query("""
                SELECT chapter.id, chapter.article_id, chapter.position, chapter.title, chapter.body_html,
                       chapter.word_count, chapter.published_at, chapter.updated_at, a.author_id, a.content_rating,
                       (SELECT previous.id FROM content.literature_chapter previous
                        WHERE previous.article_id = chapter.article_id AND previous.position < chapter.position
                        ORDER BY previous.position DESC LIMIT 1) AS previous_id,
                       (SELECT following.id FROM content.literature_chapter following
                        WHERE following.article_id = chapter.article_id AND following.position > chapter.position
                        ORDER BY following.position LIMIT 1) AS next_id
                FROM content.literature_chapter chapter
                JOIN content.article a ON a.id = chapter.article_id
                WHERE chapter.id = :chapterId AND chapter.article_id = :articleId AND %s
                """.formatted(ContentVisibilitySql.PUBLISHED), Map.of("articleId", articleId, "chapterId", chapterId),
                this::mapReadable).stream().findFirst();
    }

    @Override
    public Optional<ChapterBodyRow> findBody(long articleId, long chapterId) {
        return jdbc.query("""
                SELECT chapter.id, chapter.title, chapter.body_html, chapter.word_count, a.author_id
                FROM content.literature_chapter chapter
                JOIN content.article a ON a.id = chapter.article_id
                WHERE chapter.id = :chapterId AND chapter.article_id = :articleId AND a.deleted_at IS NULL
                """, Map.of("articleId", articleId, "chapterId", chapterId), (rs, rowNumber) -> new ChapterBodyRow(
                new LiteratureChapterView.ChapterBody(
                        Long.toString(rs.getLong("id")), rs.getString("title"), rs.getString("body_html"),
                        rs.getInt("word_count")
                ), rs.getLong("author_id"))).stream().findFirst();
    }

    @Override
    public List<LiteratureChapterView.ChapterBody> findBodies(long articleId, Collection<Long> chapterIds) {
        if (chapterIds == null || chapterIds.isEmpty()) return List.of();
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("articleId", articleId)
                .addValue("chapterIds", chapterIds);
        return jdbc.query("""
                SELECT chapter.id, chapter.title, chapter.body_html, chapter.word_count
                FROM content.literature_chapter chapter
                JOIN content.article a ON a.id = chapter.article_id
                WHERE chapter.article_id = :articleId
                  AND chapter.id IN (:chapterIds)
                  AND a.deleted_at IS NULL
                ORDER BY chapter.position
                """, parameters, (rs, rowNumber) -> new LiteratureChapterView.ChapterBody(
                Long.toString(rs.getLong("id")),
                rs.getString("title"),
                rs.getString("body_html"),
                rs.getInt("word_count")
        ));
    }

    private ReadableChapterRow mapReadable(ResultSet rs, int rowNumber) throws SQLException {
        return new ReadableChapterRow(new LiteratureChapterView.ReadableChapter(
                Long.toString(rs.getLong("id")), Long.toString(rs.getLong("article_id")), rs.getInt("position"),
                rs.getString("title"), rs.getString("body_html"), rs.getInt("word_count"),
                // 作品发布时已有的章节都记了首次发布时间；缺了（绕过应用写入的数据）就不显示日期
                optionalInstant(rs, "published_at"), rs.getObject("updated_at", OffsetDateTime.class).toInstant(),
                optionalId(rs, "previous_id"), optionalId(rs, "next_id")
        ), rs.getLong("author_id"), ContentRating.valueOf(rs.getString("content_rating")));
    }

    private static java.time.Instant optionalInstant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static String optionalId(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : Long.toString(value);
    }
}
