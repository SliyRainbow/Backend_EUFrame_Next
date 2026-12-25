package com.eypasoft.euframe.forum.application;

import com.eypasoft.euframe.common.model.AuthorSummary;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageSizePolicy;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.forum.api.SearchForumUseCase;
import com.eypasoft.euframe.forum.application.port.out.ForumAuthorDirectoryPort;
import com.eypasoft.euframe.forum.application.port.out.ForumContentSanitizerPort;
import com.eypasoft.euframe.forum.application.port.out.ForumSearchPort;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.TopicRecord;
import com.eypasoft.euframe.forum.application.query.ForumSearchView;
import com.eypasoft.euframe.forum.application.query.ForumSearchViewer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * 论坛搜索投影应用服务（{@code euframe-search} 经契约模块调用）。
 *
 * <p>入口方法不开启长数据库事务，避免第一阶段访问外部搜索引擎网络期间占用数据库连接池。</p>
 */
@Service
public class ForumSearchQueryService implements SearchForumUseCase {
    private static final int EXCERPT_LENGTH = 160;

    private final ForumTopicPersistencePort topics;
    private final ForumAuthorDirectoryPort authors;
    private final ForumContentSanitizerPort sanitizer;
    private final ForumSearchPort searchPort;

    public ForumSearchQueryService(
            ForumTopicPersistencePort topics,
            ForumAuthorDirectoryPort authors,
            ForumContentSanitizerPort sanitizer
    ) {
        this(topics, authors, sanitizer, Optional.empty());
    }

    @Autowired
    public ForumSearchQueryService(
            ForumTopicPersistencePort topics,
            ForumAuthorDirectoryPort authors,
            ForumContentSanitizerPort sanitizer,
            Optional<ForumSearchPort> searchPort
    ) {
        this.topics = topics;
        this.authors = authors;
        this.sanitizer = sanitizer;
        this.searchPort = searchPort.orElse(null);
    }

    @Override
    public PageResult<ForumSearchView.Item> search(String keyword, int page, int size, ForumSearchViewer viewer) {
        PageWindow window = PageSizePolicy.PUBLIC.fromOneBased(page, size);
        if (keyword == null || keyword.isBlank()) {
            return PageResult.empty(window.number(), window.size());
        }
        String trimmed = keyword.trim();
        final List<TopicRecord> rows;
        final long total;
        if (searchPort != null) {
            ForumSearchPort.SearchSlice slice = searchPort.search(trimmed, window, viewer);
            rows = slice.items();
            total = slice.totalElements();
        } else {
            long offset = window.offset();
            total = topics.countPublishedByKeyword(trimmed, viewer);
            rows = topics.searchPublished(trimmed, offset, window.size(), viewer);
        }
        Map<Long, AuthorSummary> authorMap = authors.findByIds(
                rows.stream().map(TopicRecord::authorId).collect(Collectors.toSet()));
        List<ForumSearchView.Item> items = rows.stream()
                .map(topic -> toItem(topic, authorMap.get(topic.authorId())))
                .toList();
        return PageResult.of(items, window, total);
    }

    private ForumSearchView.Item toItem(TopicRecord topic, AuthorSummary author) {
        return new ForumSearchView.Item(
                topic.id(),
                topic.boardSlug(),
                topic.boardName(),
                topic.title(),
                sanitizer.toExcerpt(sanitizer.stripHiddenBlocks(topic.contentHtml()), EXCERPT_LENGTH),
                topic.authorId(),
                author == null ? "用户" + topic.authorId() : author.displayName(),
                author == null ? "" : author.avatarUrl(),
                topic.viewCount(),
                topic.replyCount(),
                topic.lastReplyAt(),
                topic.createdAt());
    }
}
