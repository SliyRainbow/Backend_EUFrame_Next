package com.eypasoft.euframe.forum.application;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.forum.application.port.in.SearchForumUseCase;
import com.eypasoft.euframe.forum.application.port.out.ForumAuthorDirectoryPort;
import com.eypasoft.euframe.forum.application.port.out.ForumAuthorDirectoryPort.AuthorSummary;
import com.eypasoft.euframe.forum.application.port.out.ForumContentSanitizerPort;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.TopicRecord;
import com.eypasoft.euframe.forum.application.query.ForumSearchView;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** 论坛搜索投影实现（euframe-search 经 contract 调用）。 */
@Service
public class ForumSearchQueryService implements SearchForumUseCase {
    private static final int DEFAULT_SIZE = 20;
    private static final int MAX_SIZE = 50;
    private static final int EXCERPT_LENGTH = 160;

    private final ForumTopicPersistencePort topics;
    private final ForumAuthorDirectoryPort authors;
    private final ForumContentSanitizerPort sanitizer;

    public ForumSearchQueryService(ForumTopicPersistencePort topics,
                                   ForumAuthorDirectoryPort authors,
                                   ForumContentSanitizerPort sanitizer) {
        this.topics = topics;
        this.authors = authors;
        this.sanitizer = sanitizer;
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<ForumSearchView.Item> search(String keyword, int page, int size) {
        int pageSize = size < 1 ? DEFAULT_SIZE : Math.min(size, MAX_SIZE);
        int pageIndex = Math.max(0, page - 1);
        if (keyword == null || keyword.isBlank()) {
            return PageResult.empty(pageIndex, pageSize);
        }
        String trimmed = keyword.trim();
        long total = topics.countPublishedByKeyword(trimmed);
        List<TopicRecord> rows = topics.searchPublished(trimmed, pageIndex * pageSize, pageSize);
        Map<Long, AuthorSummary> authorMap = authors.findByIds(
                rows.stream().map(TopicRecord::authorId).collect(Collectors.toSet()));
        List<ForumSearchView.Item> items = rows.stream()
                .map(topic -> toItem(topic, authorMap.get(topic.authorId())))
                .toList();
        int totalPages = (int) Math.ceil(total / (double) pageSize);
        return new PageResult<>(items, total, totalPages, pageIndex, pageSize,
                pageIndex == 0, pageIndex >= totalPages - 1, items.isEmpty(), items.size());
    }

    private ForumSearchView.Item toItem(TopicRecord topic, AuthorSummary author) {
        return new ForumSearchView.Item(
                topic.id(),
                topic.boardSlug(),
                topic.boardName(),
                topic.title(),
                // 摘要先剥隐藏块，受限内容不进搜索结果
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
