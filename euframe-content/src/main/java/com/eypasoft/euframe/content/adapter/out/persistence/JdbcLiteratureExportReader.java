package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.port.out.LiteratureExportReader;
import com.eypasoft.euframe.content.application.query.LiteratureExportBook;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import java.util.Map;
import java.util.Optional;

@Repository
public class JdbcLiteratureExportReader implements LiteratureExportReader {
    private final NamedParameterJdbcTemplate jdbc;
    public JdbcLiteratureExportReader(NamedParameterJdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Optional<LiteratureExportBook> read(long articleId, Long viewerId, ContentRating rating, long maxBodyBytes) {
        var params = Map.of("id", articleId, "viewerId", viewerId == null ? 0L : viewerId);
        var header = jdbc.query("""
                SELECT a.id, a.author_id, a.title, a.summary, a.content_rating
                FROM content.article a WHERE a.id = :id AND a.article_type = 'LITERATURE' AND %s
                """.formatted(ContentVisibilitySql.READABLE_BY_MEMBER), params, (rs, row) -> new Header(
                rs.getLong("author_id"), rs.getString("title"), rs.getString("summary"),
                ContentRating.valueOf(rs.getString("content_rating")))).stream().findFirst();
        if (header.isEmpty()) return Optional.empty();
        Header book = header.get();
        if ((viewerId == null || viewerId != book.authorId())
                && !(rating == null ? ContentRating.GENERAL : rating).allows(book.rating())) {
            throw new BusinessException(403, "该内容受内容分级限制");
        }
        // Check before materializing bodies. The same snapshot protects this bound against concurrent edits.
        Long bytes = jdbc.queryForObject("""
                SELECT COALESCE(sum(octet_length(body_html) + octet_length(title)), 0)
                FROM content.literature_chapter WHERE article_id = :id
                """, params, Long.class);
        if (bytes != null && bytes > maxBodyBytes) throw new BusinessException(413, "作品内容过大，暂无法导出");
        var chapters = jdbc.query("""
                SELECT id, title, body_html FROM content.literature_chapter
                WHERE article_id = :id ORDER BY position, id
                """, params, (rs, row) -> new LiteratureExportBook.Chapter(rs.getLong("id"),
                rs.getString("title"), rs.getString("body_html")));
        if (chapters.isEmpty()) throw new BusinessException(409, "作品暂无可下载的章节");
        return Optional.of(new LiteratureExportBook(articleId, book.authorId(), book.title(), book.summary(), chapters));
    }

    private record Header(long authorId, String title, String summary, ContentRating rating) { }
}
