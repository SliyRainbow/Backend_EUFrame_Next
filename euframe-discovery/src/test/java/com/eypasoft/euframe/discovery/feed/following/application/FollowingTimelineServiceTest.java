package com.eypasoft.euframe.discovery.feed.following.application;

import com.eypasoft.euframe.common.model.TimelineBound;
import com.eypasoft.euframe.content.api.ListContentByAuthorsUseCase;
import com.eypasoft.euframe.content.api.query.ContentFeedView;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.discovery.feed.following.application.port.in.FollowingTimelineFilter;
import com.eypasoft.euframe.discovery.feed.following.application.port.in.FollowingViewer;
import com.eypasoft.euframe.discovery.feed.following.application.query.FollowingTimelineView;
import com.eypasoft.euframe.discovery.feed.following.domain.TimelineSource;
import com.eypasoft.euframe.forum.api.ListTopicsByAuthorsUseCase;
import com.eypasoft.euframe.forum.application.query.ForumSearchViewer;
import com.eypasoft.euframe.forum.application.query.ForumTopicCardView;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 两路归并的正确性：用按 keyset 语义实现的内存来源代替数据库，逐页翻到底，
 * 拼起来必须恰好是全部记录按 (时间, 来源, id) 排好的样子——不重、不漏，同一时刻的也一样。
 */
class FollowingTimelineServiceTest {
    private static final long VIEWER = 1L;
    private static final long ALICE = 10L;
    private static final long BOB = 11L;
    private static final long STRANGER = 99L;
    private static final Instant T0 = Instant.parse("2026-09-20T08:00:00.000001Z");
    private static final FollowingViewer VIEWER_AS_VIP = new FollowingViewer(
            VIEWER, ContentRating.TEEN, new ForumSearchViewer(VIEWER, true, false));

    private final FakeContent content = new FakeContent();
    private final FakeTopics topics = new FakeTopics();

    @Test
    void someoneWhoFollowsNobodyGetsAnEmptyPageWithoutTouchingTheSources() {
        var service = service((follower, limit) -> List.of());

        FollowingTimelineView.Page page = service.timeline(VIEWER_AS_VIP, null, 20, FollowingTimelineFilter.ALL);

        assertThat(page.items()).isEmpty();
        assertThat(page.followingAnyone()).isFalse();
        assertThat(page.hasMore()).isFalse();
        assertThat(content.calls + topics.calls).isZero();
    }

    @Test
    void pagingThroughTheMergedTimelineVisitsEveryEntryExactlyOnceInOrder() {
        // 同一时刻：两条作品 + 两条帖子；另有交错的单条，以及不相关作者的记录
        content.add(1, ALICE, T0.plusSeconds(30));
        content.add(2, BOB, T0.plusSeconds(20));
        content.add(3, ALICE, T0.plusSeconds(20));
        content.add(4, BOB, T0.plusSeconds(5));
        content.add(5, STRANGER, T0.plusSeconds(25));
        topics.add(7, BOB, T0.plusSeconds(20));
        topics.add(8, ALICE, T0.plusSeconds(20));
        topics.add(9, ALICE, T0.plusSeconds(10));
        topics.add(6, BOB, T0);
        var service = service((follower, limit) -> List.of(ALICE, BOB));

        List<String> visited = new ArrayList<>();
        String cursor = null;
        int pages = 0;
        do {
            FollowingTimelineView.Page page = service.timeline(VIEWER_AS_VIP, cursor, 3, FollowingTimelineFilter.ALL);
            assertThat(page.followingAnyone()).isTrue();
            assertThat(page.items()).hasSizeLessThanOrEqualTo(3);
            page.items().forEach(entry -> visited.add(label(entry)));
            assertThat(page.nextCursor() == null).isEqualTo(!page.hasMore());
            cursor = page.nextCursor();
            pages++;
        } while (cursor != null);

        assertThat(visited).containsExactly(
                "CONTENT:1",
                "CONTENT:3", "CONTENT:2", "FORUM_TOPIC:8", "FORUM_TOPIC:7",
                "FORUM_TOPIC:9",
                "CONTENT:4",
                "FORUM_TOPIC:6");
        assertThat(pages).isEqualTo(3);
    }

    @Test
    void asksEachSourceForOneMoreThanAPageUsingTheViewersOwnPermissions() {
        content.add(1, ALICE, T0);
        var service = service((follower, limit) -> {
            assertThat(follower).isEqualTo(VIEWER);
            assertThat(limit).isEqualTo(FollowingTimelineService.MAX_FOLLOWED_AUTHORS);
            return List.of(ALICE);
        });

        service.timeline(VIEWER_AS_VIP, null, 5, FollowingTimelineFilter.ALL);

        assertThat(content.lastLimit).isEqualTo(6);
        assertThat(topics.lastLimit).isEqualTo(6);
        assertThat(content.lastRating).isEqualTo(ContentRating.TEEN);
        assertThat(topics.lastViewer).isEqualTo(VIEWER_AS_VIP.forumViewer());
    }

    @Test
    void aTimelineThatFitsExactlyInOnePageHasNoNextCursor() {
        content.add(1, ALICE, T0.plusSeconds(2));
        topics.add(2, ALICE, T0.plusSeconds(1));
        var service = service((follower, limit) -> List.of(ALICE));

        FollowingTimelineView.Page page = service.timeline(VIEWER_AS_VIP, null, 2, FollowingTimelineFilter.ALL);

        assertThat(page.items()).extracting(FollowingTimelineServiceTest::label)
                .containsExactly("CONTENT:1", "FORUM_TOPIC:2");
        assertThat(page.hasMore()).isFalse();
        assertThat(page.nextCursor()).isNull();
    }

    @Test
    void followedAccountsThatPublishedNothingYieldAnEmptyPageThatStillSaysTheyFollowSomeone() {
        var service = service((follower, limit) -> List.of(ALICE));

        FollowingTimelineView.Page page = service.timeline(VIEWER_AS_VIP, null, 20, FollowingTimelineFilter.ALL);

        assertThat(page.items()).isEmpty();
        assertThat(page.followingAnyone()).isTrue();
    }

    @Test
    void theSourceFilterOnlyAsksTheChosenSource() {
        content.add(1, ALICE, T0.plusSeconds(2));
        topics.add(2, ALICE, T0.plusSeconds(1));
        var service = service((follower, limit) -> List.of(ALICE));

        FollowingTimelineView.Page worksOnly = service.timeline(VIEWER_AS_VIP, null, 20, new FollowingTimelineFilter(TimelineSource.CONTENT, null));
        assertThat(worksOnly.items()).extracting(FollowingTimelineServiceTest::label).containsExactly("CONTENT:1");
        assertThat(topics.calls).isZero();

        FollowingTimelineView.Page topicsOnly = service.timeline(VIEWER_AS_VIP, null, 20, new FollowingTimelineFilter(TimelineSource.FORUM_TOPIC, null));
        assertThat(topicsOnly.items()).extracting(FollowingTimelineServiceTest::label).containsExactly("FORUM_TOPIC:2");
        assertThat(content.calls).isEqualTo(1);
    }

    @Test
    void narrowsTheTimelineToOneFollowedAuthorAndCombinesWithTheSourceFilter() {
        content.add(1, ALICE, T0.plusSeconds(4));
        content.add(2, BOB, T0.plusSeconds(3));
        topics.add(7, ALICE, T0.plusSeconds(2));
        topics.add(8, BOB, T0.plusSeconds(1));
        var service = service((follower, limit) -> List.of(ALICE, BOB));

        FollowingTimelineView.Page bobOnly = service.timeline(VIEWER_AS_VIP, null, 20, new FollowingTimelineFilter(null, BOB));
        assertThat(bobOnly.items()).extracting(FollowingTimelineServiceTest::label)
                .containsExactly("CONTENT:2", "FORUM_TOPIC:8");
        assertThat(content.lastAuthors).containsExactly(BOB);

        FollowingTimelineView.Page alicesTopics = service.timeline(VIEWER_AS_VIP, null, 20,
                new FollowingTimelineFilter(TimelineSource.FORUM_TOPIC, ALICE));
        assertThat(alicesTopics.items()).extracting(FollowingTimelineServiceTest::label).containsExactly("FORUM_TOPIC:7");
    }

    @Test
    void someoneTheViewerDoesNotFollowIsNotPartOfTheFollowingTimeline() {
        content.add(5, STRANGER, T0);
        var service = service((follower, limit) -> List.of(ALICE));

        FollowingTimelineView.Page page = service.timeline(VIEWER_AS_VIP, null, 20, new FollowingTimelineFilter(null, STRANGER));

        assertThat(page.items()).isEmpty();
        // 仍然关注着别人：空态要说「这位没有动态」，而不是「你还没关注任何人」
        assertThat(page.followingAnyone()).isTrue();
        assertThat(content.calls + topics.calls).isZero();
    }

    @Test
    void aMissingFilterMeansEverything() {
        content.add(1, ALICE, T0.plusSeconds(1));
        topics.add(2, ALICE, T0);
        var service = service((follower, limit) -> List.of(ALICE));

        assertThat(service.timeline(VIEWER_AS_VIP, null, 20, null).items()).hasSize(2);
    }

    @Test
    void carriesTheViewersLikeAndFavoriteStateForExactlyTheEntriesOnThePage() {
        content.add(1, ALICE, T0.plusSeconds(4));
        content.add(2, ALICE, T0.plusSeconds(3));
        topics.add(7, ALICE, T0.plusSeconds(2));
        topics.add(8, ALICE, T0.plusSeconds(1));
        likedArticles.add(2L);
        favoritedTopics.add(7L);
        var service = service((follower, limit) -> List.of(ALICE));

        FollowingTimelineView.Page page = service.timeline(VIEWER_AS_VIP, null, 3, FollowingTimelineFilter.ALL);

        assertThat(page.items()).extracting(entry -> label(entry) + ":" + entry.liked() + ":" + entry.favorited())
                .containsExactly("CONTENT:1:false:false", "CONTENT:2:true:false", "FORUM_TOPIC:7:false:true");
        // 只为留在这一页里的条目查状态：第 4 条（帖子 8）被挤出本页，不该出现在查询里
        assertThat(likeQueries).containsExactly(List.of(1L, 2L));
        assertThat(favoriteQueries).containsExactly(List.of(7L));
    }

    @Test
    void skipsTheStateLookupForASourceWithNothingOnThePage() {
        content.add(1, ALICE, T0);
        var service = service((follower, limit) -> List.of(ALICE));

        service.timeline(VIEWER_AS_VIP, null, 20, FollowingTimelineFilter.ALL);

        assertThat(likeQueries).hasSize(1);
        assertThat(favoriteQueries).isEmpty();
    }

    private final java.util.Set<Long> likedArticles = new java.util.HashSet<>();
    private final java.util.Set<Long> favoritedTopics = new java.util.HashSet<>();
    private final List<List<Long>> likeQueries = new ArrayList<>();
    private final List<List<Long>> favoriteQueries = new ArrayList<>();

    private FollowingTimelineService service(com.eypasoft.euframe.user.api.FollowDirectory follows) {
        return new FollowingTimelineService(follows, content, topics,
                (userId, articleIds) -> {
                    assertThat(userId).isEqualTo(VIEWER);
                    likeQueries.add(List.copyOf(articleIds));
                    return articleIds.stream().filter(likedArticles::contains).collect(java.util.stream.Collectors.toSet());
                },
                (userId, topicIds) -> {
                    assertThat(userId).isEqualTo(VIEWER);
                    favoriteQueries.add(List.copyOf(topicIds));
                    return topicIds.stream().filter(favoritedTopics::contains).collect(java.util.stream.Collectors.toSet());
                });
    }

    private static String label(FollowingTimelineView.Entry entry) {
        return entry.kind() + ":" + (entry.kind() == TimelineSource.CONTENT ? entry.content().id() : entry.topic().id());
    }

    private record Row(long id, long authorId, Instant publishedAt) { }

    /** 与 SQL 同一语义：作者过滤 → (published_at, id) < 上界 → 按 (published_at, id) 倒序 → LIMIT。 */
    private static List<Row> select(List<Row> rows, Collection<Long> authorIds, TimelineBound before, int limit) {
        return rows.stream()
                .filter(row -> authorIds.contains(row.authorId()))
                .filter(row -> before == null || row.publishedAt().isBefore(before.at())
                        || (row.publishedAt().equals(before.at()) && row.id() < before.idBelow()))
                .sorted(Comparator.comparing(Row::publishedAt).thenComparingLong(Row::id).reversed())
                .limit(limit)
                .toList();
    }

    private static final class FakeContent implements ListContentByAuthorsUseCase {
        private final List<Row> rows = new ArrayList<>();
        private int calls;
        private int lastLimit;
        private ContentRating lastRating;
        private List<Long> lastAuthors = List.of();

        void add(long id, long authorId, Instant publishedAt) {
            rows.add(new Row(id, authorId, publishedAt));
        }

        @Override
        public List<ContentFeedView.Item> listPublishedBy(Collection<Long> authorIds, TimelineBound before, int limit,
                                                          ContentRating viewerRating) {
            calls++;
            lastLimit = limit;
            lastRating = viewerRating;
            lastAuthors = List.copyOf(authorIds);
            return select(rows, authorIds, before, limit).stream()
                    .map(row -> new ContentFeedView.Item(Long.toString(row.id()), Long.toString(row.authorId()),
                            ArticleType.VIDEO, "作品" + row.id(), "", null, null,
                            new ContentFeedView.StatisticsView(0, 0, 0, 0), row.publishedAt(), List.of(),
                            new ContentFeedView.VideoPreview("VIDEO", null)))
                    .toList();
        }
    }

    private static final class FakeTopics implements ListTopicsByAuthorsUseCase {
        private final List<Row> rows = new ArrayList<>();
        private int calls;
        private int lastLimit;
        private ForumSearchViewer lastViewer;

        void add(long id, long authorId, Instant publishedAt) {
            rows.add(new Row(id, authorId, publishedAt));
        }

        @Override
        public List<ForumTopicCardView> listPublishedBy(Collection<Long> authorIds, TimelineBound before, int limit,
                                                        ForumSearchViewer viewer) {
            calls++;
            lastLimit = limit;
            lastViewer = viewer;
            return select(rows, authorIds, before, limit).stream()
                    .map(row -> new ForumTopicCardView(Long.toString(row.id()), "water", "灌水", "DISCUSSION", false,
                            "帖子" + row.id(), "", List.of(), false, "", "PUBLIC",
                            new ForumTopicCardView.Author(Long.toString(row.authorId()), "作者", ""),
                            List.of(), 0, 0, 0, row.publishedAt()))
                    .toList();
        }
    }
}
