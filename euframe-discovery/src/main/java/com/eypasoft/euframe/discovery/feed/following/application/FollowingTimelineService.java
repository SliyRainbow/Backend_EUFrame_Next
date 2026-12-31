package com.eypasoft.euframe.discovery.feed.following.application;

import com.eypasoft.euframe.common.concurrent.ParallelReads;
import com.eypasoft.euframe.common.model.PageSizePolicy;
import com.eypasoft.euframe.common.model.TimelineBound;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.content.api.ListContentByAuthorsUseCase;
import com.eypasoft.euframe.content.api.query.ContentFeedView;
import com.eypasoft.euframe.discovery.feed.following.application.port.in.FollowingTimelineFilter;
import com.eypasoft.euframe.discovery.feed.following.application.port.in.FollowingViewer;
import com.eypasoft.euframe.discovery.feed.following.application.port.in.GetFollowingTimelineUseCase;
import com.eypasoft.euframe.discovery.feed.following.application.query.FollowingTimelineView;
import com.eypasoft.euframe.discovery.feed.following.domain.TimelinePosition;
import com.eypasoft.euframe.discovery.feed.following.domain.TimelineSource;
import com.eypasoft.euframe.forum.api.ListTopicsByAuthorsUseCase;
import com.eypasoft.euframe.forum.api.TopicFavoriteQuery;
import com.eypasoft.euframe.forum.application.query.ForumTopicCardView;
import com.eypasoft.euframe.engagement.api.ArticleLikeQuery;
import com.eypasoft.euframe.user.api.FollowDirectory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/**
 * 拉模式的关注动态：每次请求现取关注的人在两个来源里的最新记录，在内存里按
 * {@link TimelinePosition} 归并成一页。本站的关注规模用不着推模式的收件箱表。
 *
 * <p>每个来源都从游标换算出的上界往后取「一页 + 1」条：一页里来自某个来源的记录不可能超过一页，
 * 所以两路各取这么多，归并后的前一页一定正确；归并结果超过一页，就说明后面还有。</p>
 *
 * <p>查看者状态（已赞 / 已收藏）只对最终留在这一页里的条目查，每页至多多两次批量查询。</p>
 */
@Service
public class FollowingTimelineService implements GetFollowingTimelineUseCase {
    /** 参与合并的关注对象上限：取最近关注的这么多人，与 B 站的关注上限相同。 */
    static final int MAX_FOLLOWED_AUTHORS = 2000;

    private final FollowDirectory follows;
    private final ListContentByAuthorsUseCase contents;
    private final ListTopicsByAuthorsUseCase topics;
    private final ArticleLikeQuery likes;
    private final TopicFavoriteQuery favorites;
    private final RuntimeSettingsProvider runtimeSettings;
    private final Executor readExecutor;

    public FollowingTimelineService(FollowDirectory follows,
                                    ListContentByAuthorsUseCase contents,
                                    ListTopicsByAuthorsUseCase topics,
                                    ArticleLikeQuery likes,
                                    TopicFavoriteQuery favorites) {
        this(follows, contents, topics, likes, favorites, RuntimeSettingsProvider.DEFAULTS, Runnable::run);
    }

    public FollowingTimelineService(FollowDirectory follows,
                                    ListContentByAuthorsUseCase contents,
                                    ListTopicsByAuthorsUseCase topics,
                                    ArticleLikeQuery likes,
                                    TopicFavoriteQuery favorites,
                                    RuntimeSettingsProvider runtimeSettings) {
        this(follows, contents, topics, likes, favorites, runtimeSettings, Runnable::run);
    }

    @Autowired
    public FollowingTimelineService(FollowDirectory follows,
                                    ListContentByAuthorsUseCase contents,
                                    ListTopicsByAuthorsUseCase topics,
                                    ArticleLikeQuery likes,
                                    TopicFavoriteQuery favorites,
                                    RuntimeSettingsProvider runtimeSettings,
                                    @Qualifier(FollowingTimelineReadExecutorConfig.BEAN_NAME) Executor readExecutor) {
        this.follows = follows;
        this.contents = contents;
        this.topics = topics;
        this.likes = likes;
        this.favorites = favorites;
        this.runtimeSettings = runtimeSettings == null ? RuntimeSettingsProvider.DEFAULTS : runtimeSettings;
        this.readExecutor = Objects.requireNonNull(readExecutor, "readExecutor");
    }

    @Override
    public FollowingTimelineView.Page timeline(FollowingViewer viewer, String cursor, int size,
                                               FollowingTimelineFilter filter) {
        FollowingTimelineFilter effective = filter == null ? FollowingTimelineFilter.ALL : filter;
        int pageSize = PageSizePolicy.PUBLIC.resolve(size);
        TimelinePosition after = cursor == null || cursor.isBlank() ? null : TimelinePosition.fromCursor(cursor);
        List<Long> followed = follows.followedAccountIds(viewer.userId(), MAX_FOLLOWED_AUTHORS);
        if (followed.isEmpty()) return FollowingTimelineView.Page.empty(false);
        List<Long> authorIds = narrowTo(followed, effective.authorId());
        if (authorIds.isEmpty()) return FollowingTimelineView.Page.empty(true);

        RuntimeSettingsProvider.FeatureModules modules = RuntimeSettingsProvider.FeatureModules.of(runtimeSettings);
        int perSource = pageSize + 1;
        boolean fetchContent = effective.includes(TimelineSource.CONTENT) && !"00000".equals(modules.contentMask());
        boolean fetchTopics = effective.includes(TimelineSource.FORUM_TOPIC) && modules.community();

        List<ContentFeedView.Item> contentItems = List.of();
        List<ForumTopicCardView> topicItems = List.of();
        if (fetchContent && fetchTopics) {
            CompletableFuture<List<ContentFeedView.Item>> contentFuture = null;
            CompletableFuture<List<ForumTopicCardView>> topicsFuture;
            try {
                contentFuture = ParallelReads.supply(
                        () -> contents.listPublishedBy(
                                authorIds, boundFor(after, TimelineSource.CONTENT), perSource, viewer.contentRating()),
                        readExecutor);
                topicsFuture = ParallelReads.supply(
                        () -> topics.listPublishedBy(
                                authorIds, boundFor(after, TimelineSource.FORUM_TOPIC), perSource, viewer.forumViewer()),
                        readExecutor);
            } catch (RuntimeException | Error ex) {
                ParallelReads.cancelAll(contentFuture);
                throw ex;
            }
            ParallelReads.awaitAll(contentFuture, topicsFuture);
            contentItems = contentFuture.join();
            topicItems = topicsFuture.join();
        } else if (fetchContent) {
            contentItems = contents.listPublishedBy(
                    authorIds, boundFor(after, TimelineSource.CONTENT), perSource, viewer.contentRating());
        } else if (fetchTopics) {
            topicItems = topics.listPublishedBy(
                    authorIds, boundFor(after, TimelineSource.FORUM_TOPIC), perSource, viewer.forumViewer());
        }

        List<Candidate> merged = new ArrayList<>(perSource * 2);
        for (ContentFeedView.Item item : contentItems) {
            if (item.type() != null && !modules.allowsArticleType(item.type().name())) {
                continue;
            }
            merged.add(new Candidate(
                    new TimelinePosition(item.publishedAt(), TimelineSource.CONTENT, Long.parseLong(item.id())),
                    item, null));
        }
        for (ForumTopicCardView topic : topicItems) {
            merged.add(new Candidate(
                    new TimelinePosition(topic.publishedAt(), TimelineSource.FORUM_TOPIC, Long.parseLong(topic.id())),
                    null, topic));
        }
        merged.sort(Comparator.comparing(Candidate::position));

        boolean hasMore = merged.size() > pageSize;
        List<Candidate> page = hasMore ? merged.subList(0, pageSize) : merged;
        return new FollowingTimelineView.Page(
                withViewerState(viewer.userId(), page),
                hasMore ? page.getLast().position().toCursor() : null,
                hasMore,
                true);
    }

    /**
     * 「只看 TA」时 TA 必须在关注列表里：没关注的人不属于关注动态，
     * 也不能让这个参数变成一个「查任意用户动态」的口子。
     */
    private static List<Long> narrowTo(List<Long> followed, Long authorId) {
        if (authorId == null) return followed;
        return followed.contains(authorId) ? List.of(authorId) : List.of();
    }

    private List<FollowingTimelineView.Entry> withViewerState(long viewerId, List<Candidate> page) {
        List<Long> contentIds = idsOf(page, TimelineSource.CONTENT);
        List<Long> topicIds = idsOf(page, TimelineSource.FORUM_TOPIC);
        Set<Long> liked;
        Set<Long> favorited;
        if (!contentIds.isEmpty() && !topicIds.isEmpty()) {
            CompletableFuture<Set<Long>> likedFuture = null;
            CompletableFuture<Set<Long>> favoritedFuture;
            try {
                likedFuture = ParallelReads.supply(() -> likes.likedArticleIds(viewerId, contentIds), readExecutor);
                favoritedFuture = ParallelReads.supply(
                        () -> favorites.favoritedTopicIds(viewerId, topicIds), readExecutor);
            } catch (RuntimeException | Error ex) {
                ParallelReads.cancelAll(likedFuture);
                throw ex;
            }
            ParallelReads.awaitAll(likedFuture, favoritedFuture);
            liked = likedFuture.join();
            favorited = favoritedFuture.join();
        } else {
            liked = contentIds.isEmpty() ? Set.of() : likes.likedArticleIds(viewerId, contentIds);
            favorited = topicIds.isEmpty() ? Set.of() : favorites.favoritedTopicIds(viewerId, topicIds);
        }
        return page.stream()
                .map(candidate -> candidate.content() != null
                        ? FollowingTimelineView.Entry.ofContent(candidate.content(), liked.contains(candidate.position().id()))
                        : FollowingTimelineView.Entry.ofTopic(candidate.topic(), favorited.contains(candidate.position().id())))
                .toList();
    }

    private static List<Long> idsOf(List<Candidate> page, TimelineSource source) {
        return page.stream()
                .filter(candidate -> candidate.position().source() == source)
                .map(candidate -> candidate.position().id())
                .toList();
    }

    private static TimelineBound boundFor(TimelinePosition after, TimelineSource source) {
        return after == null ? null : after.boundFor(source);
    }

    /** 归并期间的一条候选：位置决定排序，两个载荷恰有一个非空。 */
    private record Candidate(TimelinePosition position, ContentFeedView.Item content, ForumTopicCardView topic) { }
}
