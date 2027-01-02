package com.eypasoft.euframe.forum.application;

import com.eypasoft.euframe.forum.application.port.in.ForumTopicUseCase.TopicDetail;
import com.eypasoft.euframe.forum.application.port.in.ForumTopicUseCase.TopicSummary;
import com.eypasoft.euframe.forum.application.port.in.ForumTopicUseCase.TopicPage;
import com.eypasoft.euframe.forum.application.port.in.ForumTopicUseCase.LabelView;
import com.eypasoft.euframe.forum.application.port.in.ForumTopicUseCase.PollView;
import com.eypasoft.euframe.forum.application.port.in.ForumTopicUseCase.PollOptionView;
import com.eypasoft.euframe.forum.application.port.in.ForumTopicUseCase.Viewer;
import com.eypasoft.euframe.forum.application.port.out.ForumAuthorDirectoryPort;
import com.eypasoft.euframe.common.model.AuthorSummary;
import com.eypasoft.euframe.forum.application.port.out.ForumContentSanitizerPort;
import com.eypasoft.euframe.forum.application.port.out.ForumPollPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumPollPersistencePort.PollRecord;
import com.eypasoft.euframe.forum.application.port.out.ForumTagPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumTagPersistencePort.LabelRecord;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.TopicRecord;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Builds gated detail and batched list projections inside the caller's transaction. */
@Service
public class ForumTopicViews {
    private final ForumAuthorDirectoryPort authors;
    private final ForumTagPersistencePort tags;
    private final ForumPollPersistencePort polls;
    private final ForumContentSanitizerPort sanitizer;
    private final ForumTopicAccess access;

    public ForumTopicViews(ForumAuthorDirectoryPort authors, ForumTagPersistencePort tags,
                           ForumPollPersistencePort polls,
                           ForumContentSanitizerPort sanitizer, ForumTopicAccess access) {
        this.authors = authors;
        this.tags = tags;
        this.polls = polls;
        this.sanitizer = sanitizer;
        this.access = access;
    }

    TopicPage page(List<TopicRecord> pinned, List<TopicRecord> page, String cursor, boolean hasMore) {
        List<TopicRecord> all = Stream.concat(pinned.stream(), page.stream()).toList();
        Map<Long, AuthorSummary> authorMap = loadAuthorMap(all);
        Map<Long, List<LabelRecord>> labelMap = tags.listByTopicIds(all.stream().map(TopicRecord::id).toList());
        return new TopicPage(mapSummaries(pinned, authorMap, labelMap), mapSummaries(page, authorMap, labelMap), cursor, hasMore);
    }

    List<TopicSummary> summaries(List<TopicRecord> records) {
        return mapSummaries(records, loadAuthorMap(records), tags.listByTopicIds(records.stream().map(TopicRecord::id).toList()));
    }

    TopicDetail detail(TopicRecord topic, Viewer viewer, boolean favorited, int myScore) {
        return detail(topic, viewer, favorited, myScore, access.canModerate(topic, viewer));
    }

    TopicDetail detail(TopicRecord topic, Viewer viewer, boolean favorited, int myScore, boolean moderator) {
        var body = access.body(topic, viewer, moderator);
        boolean masked = BannedAuthorContent.masked(topic.authorInGoodStanding(), body.moderator());
        String contentHtml = "";
        if (body.readable() && !masked) {
            Set<String> granted = new HashSet<>();
            if (body.privileged()) {
                granted.addAll(Set.of("signin", "reply", "vip", "pay"));
            } else {
                if (viewer.present()) granted.add("signin");
                if (body.replied()) granted.add("reply");
                if (viewer.vip()) granted.add("vip");
            }
            contentHtml = sanitizer.gateHiddenBlocks(topic.contentHtml(), granted);
        }

        AuthorSummary author = authors.findByIds(Set.of(topic.authorId())).get(topic.authorId());
        List<LabelRecord> labels = masked ? List.of() : tags.listByTopicIds(List.of(topic.id()))
                .getOrDefault(topic.id(), List.of());
        PollView poll = body.readable() && !masked ? loadPoll(topic.id(), viewer) : null;

        return new TopicDetail(
                String.valueOf(topic.id()),
                topic.boardSlug(),
                topic.boardName(),
                topic.type(),
                topic.acceptedReplyId() != null,
                topic.acceptedReplyId() == null ? null : String.valueOf(topic.acceptedReplyId()),
                topic.status(),
                masked ? "" : topic.title(),
                contentHtml,
                masked ? "" : topic.coverImage(),
                body.requirement(),
                topic.viewAccess(),
                body.readable(),
                ForumViewMapper.toAuthor(topic.authorId(), author),
                mapLabels(labels),
                poll,
                topic.pinnedScope(),
                topic.featured(),
                topic.locked(),
                topic.viewCount(),
                topic.replyCount(),
                topic.favoriteCount(),
                favorited,
                topic.scoreTotal(),
                myScore,
                topic.createdAt(),
                !topic.authorInGoodStanding(),
                masked,
                topic.version()
        );
    }

    private PollView loadPoll(long topicId, Viewer viewer) {
        Optional<PollRecord> poll = polls.findByTopicId(topicId);
        if (poll.isEmpty()) return null;
        Set<Long> voted = viewer.present()
                ? polls.findVotedOptionIds(poll.get().id(), viewer.id())
                : Set.of();
        return toPollView(poll.get(), voted);
    }

    static PollView toPollView(PollRecord poll, Set<Long> votedOptionIds) {
        return new PollView(
                String.valueOf(poll.id()),
                poll.kind(),
                poll.endAt(),
                poll.endAt() != null && poll.endAt().isBefore(Instant.now()),
                poll.voterCount(),
                poll.options().stream()
                        .map(option -> new PollOptionView(String.valueOf(option.id()), option.label(), option.voteCount()))
                        .toList(),
                votedOptionIds.stream().map(String::valueOf).toList()
        );
    }

    private Map<Long, AuthorSummary> loadAuthorMap(List<TopicRecord> records) {
        return authors.findByIds(records.stream().map(TopicRecord::authorId).collect(Collectors.toSet()));
    }

    private List<TopicSummary> mapSummaries(List<TopicRecord> records,
                                            Map<Long, AuthorSummary> authorMap,
                                            Map<Long, List<LabelRecord>> labelMap) {
        return records.stream()
                .map(topic -> new TopicSummary(
                        String.valueOf(topic.id()),
                        topic.boardSlug(),
                        topic.boardName(),
                        topic.type(),
                        topic.status(),
                        topic.acceptedReplyId() != null,
                        topic.title(),
                        ForumTopicListing.excerpt(topic, sanitizer),
                        ForumTopicListing.summaryCover(topic),
                        ForumViewMapper.toAuthor(topic.authorId(), authorMap.get(topic.authorId())),
                        mapLabels(labelMap.get(topic.id())),
                        topic.pinnedScope(),
                        topic.featured(),
                        topic.locked(),
                        topic.viewCount(),
                        topic.replyCount(),
                        topic.favoriteCount(),
                        topic.scoreTotal(),
                        topic.lastReplyAt(),
                        topic.createdAt()
                ))
                .toList();
    }

    private static List<LabelView> mapLabels(List<LabelRecord> labels) {
        if (labels == null || labels.isEmpty()) return List.of();
        return labels.stream()
                .map(label -> new LabelView(String.valueOf(label.id()), label.kind(), label.name()))
                .toList();
    }
}
