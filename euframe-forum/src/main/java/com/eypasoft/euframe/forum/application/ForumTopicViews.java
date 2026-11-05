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
import com.eypasoft.euframe.forum.application.port.out.ForumReplyPersistencePort;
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
    private final ForumReplyPersistencePort replies;
    private final ForumPollPersistencePort polls;
    private final ForumContentSanitizerPort sanitizer;
    private final ForumModeratorAuthority authority;

    public ForumTopicViews(ForumAuthorDirectoryPort authors, ForumTagPersistencePort tags,
                           ForumReplyPersistencePort replies, ForumPollPersistencePort polls,
                           ForumContentSanitizerPort sanitizer, ForumModeratorAuthority authority) {
        this.authors = authors;
        this.tags = tags;
        this.replies = replies;
        this.polls = polls;
        this.sanitizer = sanitizer;
        this.authority = authority;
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
        boolean isAuthor = viewer.present() && viewer.id() == topic.authorId();
        boolean moderator = canModerate(topic, viewer);
        // 版主要审的帖子可能带阅读门槛，看不到正文就没法审——治理身份等同于作者的阅读权限
        boolean privileged = isAuthor || moderator;
        boolean masked = BannedAuthorContent.masked(topic.authorInGoodStanding(), moderator);
        boolean hasReplied = viewer.present()
                && ("REPLY".equals(topic.viewAccess()) || hasHiddenBlockNeed(topic.contentHtml()))
                && replies.hasUserReplied(topic.id(), viewer.id());

        // 版块级门槛与帖子级门槛取更严的那个：受限版块里的公开帖，仍然受版块的限制
        String effectiveAccess = stricterAccess(topic.viewAccess(), topic.boardViewAccess());
        boolean accessible = privileged || switch (effectiveAccess) {
            case "SIGNIN" -> viewer.present();
            case "REPLY" -> hasReplied;
            case "VIP" -> viewer.vip();
            default -> true;
        };

        String contentHtml = "";
        if (accessible && !masked) {
            Set<String> granted = new HashSet<>();
            if (privileged) {
                granted.addAll(Set.of("signin", "reply", "vip", "pay"));
            } else {
                if (viewer.present()) granted.add("signin");
                if (hasReplied) granted.add("reply");
                if (viewer.vip()) granted.add("vip");
            }
            contentHtml = sanitizer.gateHiddenBlocks(topic.contentHtml(), granted);
        }

        AuthorSummary author = authors.findByIds(Set.of(topic.authorId())).get(topic.authorId());
        List<LabelRecord> labels = masked ? List.of() : tags.listByTopicIds(List.of(topic.id()))
                .getOrDefault(topic.id(), List.of());
        PollView poll = accessible && !masked ? loadPoll(topic.id(), viewer) : null;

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
                effectiveAccess,
                accessible,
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
                masked
        );
    }

    private boolean hasHiddenBlockNeed(String html) {
        return html != null && html.contains("data-hide");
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
                        topic.coverImage(),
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

    boolean canModerate(TopicRecord topic, Viewer viewer) {
        if (viewer.moderator()) return true;
        return viewer.present() && authority.canModerateBoard(topic.boardId(), viewer.id(), false);
    }

    private static String stricterAccess(String topicAccess, String boardAccess) {
        return accessRank(boardAccess) > accessRank(topicAccess) ? boardAccess : topicAccess;
    }

    private static int accessRank(String access) {
        return switch (access == null ? "PUBLIC" : access) {
            case "SIGNIN" -> 1;
            case "REPLY" -> 2;
            case "VIP" -> 3;
            default -> 0;
        };
    }

}
