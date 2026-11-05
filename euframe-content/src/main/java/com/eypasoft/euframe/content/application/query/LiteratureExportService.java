package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.port.in.ExportLiteratureUseCase;
import com.eypasoft.euframe.content.application.port.out.ArticleAuthorPort;
import com.eypasoft.euframe.content.application.port.out.LiteratureExportReader;
import com.eypasoft.euframe.content.application.port.out.LiteratureFileWriter;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.content.domain.model.LiteratureExportFormat;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import java.io.IOException;
import java.util.Set;
import java.util.concurrent.Semaphore;

@Service
public class LiteratureExportService implements ExportLiteratureUseCase {
    private static final Logger log = LoggerFactory.getLogger(LiteratureExportService.class);
    private static final long MAX_BODY_BYTES = 32L * 1024 * 1024;
    private final Semaphore capacity = new Semaphore(2);
    private final LiteratureExportReader books;
    private final LiteratureFileWriter writer;
    private final ArticleAuthorPort authors;

    public LiteratureExportService(LiteratureExportReader books, LiteratureFileWriter writer, ArticleAuthorPort authors) {
        this.books = books;
        this.writer = writer;
        this.authors = authors;
    }

    @Override
    public GeneratedLiteratureFile export(long articleId, Long viewerId, ContentRating rating, LiteratureExportFormat format) {
        if (!capacity.tryAcquire()) throw new BusinessException(429, "电子书导出繁忙，请稍后再试");
        try {
            var book = books.read(articleId, viewerId, rating, MAX_BODY_BYTES)
                    .orElseThrow(() -> new BusinessException(404, "作品不存在或不可访问"));
            var author = authors.findByIds(Set.of(book.authorId())).get(book.authorId());
            return writer.write(book, author == null || author.displayName() == null ? "" : author.displayName(), format);
        } catch (IOException error) {
            log.warn("Literature export failed articleId={} format={} exceptionType={}", articleId, format, error.getClass().getSimpleName());
            throw new BusinessException(503, "电子书生成失败，请稍后重试");
        } finally {
            capacity.release();
        }
    }
}
