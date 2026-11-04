package com.eypasoft.euframe.forum.application;

import com.eypasoft.euframe.common.model.AuthorSummary;
import com.eypasoft.euframe.common.model.TimelineBound;
import com.eypasoft.euframe.forum.application.port.in.ListTopicsByAuthorsUseCase;
import com.eypasoft.euframe.forum.application.port.out.ForumAuthorDirectoryPort;
import com.eypasoft.euframe.forum.application.port.out.ForumContentSanitizerPort;
import com.eypasoft.euframe.forum.application.port.out.ForumTagPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumTagPersistencePort.LabelRecord;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.TopicRecord;
import com.eypasoft.euframe.forum.application.query.ForumSearchViewer;
import com.eypasoft.euframe.forum.application.query.ForumTopicCardView;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** 关注动态的帖子一侧：按作者取已发布的帖子，装配成跨模块的卡片投影。 */
@Service
public class ForumTopicTimelineQueryService implements ListTopicsByAuthorsUseCase {
    private final ForumTopicPersistencePort topics;
    private final ForumTagPersistencePort tags;
    private final ForumAuthorDirectoryPort authors;
    private final ForumContentSanitizerPort sanitizer;

    public ForumTopicTimelineQueryService(ForumTopicPersistencePort topics,
                                          ForumTagPersistencePort tags,
                                          ForumAuthorDirectoryPort authors,
                                          ForumContentSanitizerPort sanitizer) {
        this.topics = topics;
        this.tags = tags;
        this.authors = authors;
        this.sanitizer = sanitizer;
    }

    @Override
    @Transactional(readOnly = true)
    public List<ForumTopicCardView> listPublishedBy(Collection<Long> authorIds, TimelineBound before,
                                                    int limit, ForumSearchViewer viewer) {
        if (authorIds == null || authorIds.isEmpty() || limit <= 0) return List.of();
        List<TopicRecord> rows = topics.listPublishedByAuthors(
                List.copyOf(authorIds), before, Math.min(limit, MAX_LIMIT), viewer);
        if (rows.isEmpty()) return List.of();
        Map<Long, AuthorSummary> authorMap = authors.findByIds(
                rows.stream().map(TopicRecord::authorId).collect(Collectors.toSet()));
        Map<Long, List<LabelRecord>> labelMap = tags.listByTopicIds(rows.stream().map(TopicRecord::id).toList());
        return rows.stream()
                .map(row -> card(row, authorMap.get(row.authorId()), labelMap.getOrDefault(row.id(), List.of())))
                .toList();
    }

    private ForumTopicCardView card(TopicRecord topic, AuthorSummary author, List<LabelRecord> labels) {
        return new ForumTopicCardView(
                String.valueOf(topic.id()),
                topic.boardSlug(),
                topic.boardName(),
                topic.type(),
                topic.acceptedReplyId() != null,
                topic.title(),
                ForumTopicListing.excerpt(topic, sanitizer),
                ForumTopicListing.previewImages(topic),
                ForumTopicListing.withheld(topic),
                topic.coverImage(),
                topic.viewAccess(),
                author == null
                        ? new ForumTopicCardView.Author(String.valueOf(topic.authorId()), "用户" + topic.authorId(), "")
                        : new ForumTopicCardView.Author(String.valueOf(author.id()), author.displayName(), author.avatarUrl()),
                labels.stream()
                        .map(label -> new ForumTopicCardView.Label(String.valueOf(label.id()), label.kind(), label.name()))
                        .toList(),
                topic.viewCount(),
                topic.replyCount(),
                topic.favoriteCount(),
                topic.publishedAt());
    }
}
