package com.eypasoft.euframe.discovery.search.service;

import com.eypasoft.euframe.common.concurrent.BoundedReadExecutors;
import com.eypasoft.euframe.common.concurrent.ParallelReads;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.content.api.SearchContentUseCase;
import com.eypasoft.euframe.content.api.query.ContentSearchCriteria;
import com.eypasoft.euframe.content.api.query.ContentSearchPublishedWithin;
import com.eypasoft.euframe.content.api.query.ContentSearchSort;
import com.eypasoft.euframe.content.api.query.ContentSearchView;
import com.eypasoft.euframe.content.api.model.ArticleStatus;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.forum.api.SearchForumUseCase;
import com.eypasoft.euframe.forum.application.query.ForumSearchView;
import com.eypasoft.euframe.forum.application.query.ForumSearchViewer;
import com.eypasoft.euframe.discovery.search.dto.SearchResponse;
import com.eypasoft.euframe.discovery.search.dto.TrendingTermView;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SearchServiceTest {

    @Test
    void tagQueriesUseContentFilteringAndCannotAccidentallySearchUsersOrForumTopics() {
        var content = mock(SearchContentUseCase.class);
        var forum = mock(SearchForumUseCase.class);
        var accounts = mock(IdentityAccountDirectory.class);
        var service = new SearchService(content, forum, accounts);
        when(content.byTag("C++", "", ArticleType.VIDEO, 1, 20, ContentRating.TEEN)).thenReturn(PageResult.empty(0, 20));
        assertThat(service.searchByType("", "VIDEO", 1, 20, ContentRating.TEEN, ForumSearchViewer.anonymous(), "C++").content())
                .isEmpty();
        verify(content).byTag("C++", "", ArticleType.VIDEO, 1, 20, ContentRating.TEEN);
        assertThatThrownBy(() -> service.searchByType("", "USER", 1, 20, ContentRating.TEEN, ForumSearchViewer.anonymous(), "C++"))
                .isInstanceOf(BusinessException.class);
        verifyNoInteractions(forum, accounts);
    }

    @Test
    void searchesAllArticlesAsOnePageWithoutCategoryCapsOrUnrelatedQueries() {
        var content = mock(SearchContentUseCase.class);
        var forum = mock(SearchForumUseCase.class);
        var accounts = mock(IdentityAccountDirectory.class);
        var items = List.of(
                new ContentSearchView.Item(21, 7, "作者", null, "Video", null, null, ArticleType.VIDEO,
                        ArticleStatus.PUBLISHED, ContentRating.GENERAL, List.of(), 0, 0, Instant.EPOCH, Instant.EPOCH),
                new ContentSearchView.Item(20, 7, "作者", null, "Music", null, null, ArticleType.MUSIC,
                        ArticleStatus.PUBLISHED, ContentRating.TEEN, List.of(), 0, 0, Instant.EPOCH, Instant.EPOCH));
        when(content.search("mixed", null, 2, 20, false, ContentRating.TEEN))
                .thenReturn(PageResult.of(items, new com.eypasoft.euframe.common.model.PageWindow(1, 20), 42));

        var page = new SearchService(content, forum, accounts)
                .searchByType("mixed", "all", 2, 20, ContentRating.TEEN, ForumSearchViewer.anonymous());

        assertThat(page.totalElements()).isEqualTo(42);
        assertThat(page.totalPages()).isEqualTo(3);
        assertThat(page.number()).isEqualTo(1);
        assertThat(page.content()).extracting(item -> ((SearchResponse.ContentItemView) item).type())
                .containsExactly(ArticleType.VIDEO, ArticleType.MUSIC);
        verify(content).search("mixed", null, 2, 20, false, ContentRating.TEEN);
        verifyNoInteractions(forum, accounts);
    }

    @Test
    void normalizesUserPagingAndMapsStableIdentityViews() {
        SearchContentUseCase content = mock(SearchContentUseCase.class);
        IdentityAccountDirectory accounts = mock(IdentityAccountDirectory.class);
        SearchService service = new SearchService(content, mock(SearchForumUseCase.class), accounts);
        var account = new IdentityAccountView(5L, "alice", "Alice", "/a.png", "bio", "USER", 1, 0L, 3);
        when(accounts.searchPublic("ali", 0, 50))
                .thenReturn(new PageResult<>(List.of(account), 1, 1, 0, 50, true, true, false, 1));

        var result = service.searchByType("ali", "USER", 0, 999, ContentRating.GENERAL,
                com.eypasoft.euframe.forum.application.query.ForumSearchViewer.anonymous());

        assertThat(result.content()).singleElement()
                .isInstanceOfSatisfying(SearchResponse.SearchUserView.class,
                        user -> assertThat(user.getUsername()).isEqualTo("alice"));
        verify(accounts).searchPublic("ali", 0, 50);
    }

    @Test
    void groupsNovelsInTheOverviewAlongsideTheOtherContentTypes() {
        SearchContentUseCase content = mock(SearchContentUseCase.class);
        SearchForumUseCase forum = mock(SearchForumUseCase.class);
        IdentityAccountDirectory accounts = mock(IdentityAccountDirectory.class);
        var novel = new ContentSearchView.Item(9L, 7L, "作者", null, "长夜", "简介", null, ArticleType.LITERATURE,
                ArticleStatus.PUBLISHED, ContentRating.GENERAL, List.of("连载"), 10, 2, Instant.EPOCH, Instant.EPOCH);
        when(content.overview("夜", 8, ContentRating.GENERAL)).thenReturn(Map.of(
                ArticleType.LITERATURE, new PageResult<>(List.of(novel), 23, 3, 0, 8, true, false, false, 1)));
        when(forum.search(eq("夜"), eq(1), eq(8), any())).thenReturn(PageResult.empty(0, 8));
        when(accounts.searchPublic("夜", 0, 8)).thenReturn(PageResult.empty(0, 8));

        SearchResponse response = new SearchService(content, forum, accounts)
                .searchOverview("夜", ContentRating.GENERAL, ForumSearchViewer.anonymous());

        assertThat(response.getLiteratures()).singleElement()
                .satisfies(item -> assertThat(item.title()).isEqualTo("长夜"));
        assertThat(response.getLiteratureCount()).isEqualTo(23);
        assertThat(response.getVideos()).isEmpty();
        assertThat(response.getVideoCount()).isZero();
    }

    @Test
    void rejectsUnknownContentTypeBeforeCallingContentSearch() {
        SearchService service = new SearchService(
                mock(SearchContentUseCase.class),
                mock(SearchForumUseCase.class),
                mock(IdentityAccountDirectory.class)
        );

        assertThatThrownBy(() -> service.searchByType("term", "unknown", 1, 20, ContentRating.GENERAL,
                com.eypasoft.euframe.forum.application.query.ForumSearchViewer.anonymous()))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void includesSuggestedGamesAndTheirCardMetadataInTheOverview() {
        var content = mock(SearchContentUseCase.class);
        var forum = mock(SearchForumUseCase.class);
        var accounts = mock(IdentityAccountDirectory.class);
        var game = new ContentSearchView.Item(9L, 7L, "作者", null, "Open Pony", "简介", "/cover.png",
                ArticleType.GAME, ArticleStatus.PUBLISHED, ContentRating.GENERAL, List.of(), 10, 2,
                Instant.EPOCH, Instant.EPOCH, 1280, 720,
                new com.eypasoft.euframe.content.api.query.ContentFeedView.GamePreview("GAME", "Unity"), 3, 4, Instant.EPOCH);
        when(content.overview("Open Pony", 8, ContentRating.GENERAL)).thenReturn(Map.of(
                ArticleType.GAME, new PageResult<>(List.of(game), 1, 1, 0, 8, true, true, false, 1)));
        when(forum.search(eq("Open Pony"), eq(1), eq(8), any())).thenReturn(PageResult.empty(0, 8));
        when(accounts.searchPublic("Open Pony", 0, 8)).thenReturn(PageResult.empty(0, 8));
        var result = new SearchService(content, forum, accounts).searchOverview("Open Pony", ContentRating.GENERAL, ForumSearchViewer.anonymous());
        assertThat(result.getGameCount()).isEqualTo(1);
        assertThat(result.getGames()).singleElement().satisfies(item -> {
            assertThat(item.coverWidth()).isEqualTo(1280);
            assertThat(item.preview()).isEqualTo(game.preview());
            assertThat(item.favoriteCount()).isEqualTo(4);
        });
    }

    @Test
    void enforcesSearchAndChannelSwitchesAndCommunityGuestVisibility() {
        var content = mock(SearchContentUseCase.class);
        var forum = mock(SearchForumUseCase.class);
        var accounts = mock(IdentityAccountDirectory.class);
        var settings = mock(com.eypasoft.euframe.common.service.RuntimeSettingsProvider.class);
        var service = new SearchService(content, forum, accounts, settings);

        when(settings.featureModules()).thenReturn(new com.eypasoft.euframe.common.service.RuntimeSettingsProvider.FeatureModules(
                true, true, true, true, true, true, true, false));
        assertThatThrownBy(() -> service.searchOverview("pony", ContentRating.GENERAL, ForumSearchViewer.anonymous()))
                .isInstanceOfSatisfying(BusinessException.class, ex ->
                        assertThat(ex.getReason()).isEqualTo(com.eypasoft.euframe.common.exception.FailureReason.MODULE_DISABLED));

        when(settings.featureModules()).thenReturn(new com.eypasoft.euframe.common.service.RuntimeSettingsProvider.FeatureModules(
                false, true, true, true, true, true, true, true));
        when(settings.communityPolicy()).thenReturn(
                new com.eypasoft.euframe.common.service.RuntimeSettingsProvider.CommunityPolicy(true, false, false, 0, 0));
        var videoItem = new ContentSearchView.Item(1L, 7L, "作者", null, "Video", null, null, ArticleType.VIDEO,
                ArticleStatus.PUBLISHED, ContentRating.GENERAL, List.of(), 0, 0, Instant.EPOCH, Instant.EPOCH);
        when(content.overview("pony", 8, ContentRating.GENERAL)).thenReturn(Map.of(
                ArticleType.VIDEO, new PageResult<>(List.of(videoItem), 5, 1, 0, 8, true, true, false, 1)));
        when(accounts.searchPublic("pony", 0, 8)).thenReturn(PageResult.empty(0, 8));

        SearchResponse overview = service.searchOverview("pony", ContentRating.GENERAL, ForumSearchViewer.anonymous());
        assertThat(overview.getVideoCount()).isZero();
        assertThat(overview.getVideos()).isEmpty();
        assertThat(overview.getTopicCount()).isZero();
        verifyNoInteractions(forum);

        assertThatThrownBy(() -> service.searchByType("pony", "VIDEO", 1, 20, ContentRating.GENERAL, ForumSearchViewer.anonymous()))
                .isInstanceOfSatisfying(BusinessException.class, ex ->
                        assertThat(ex.getReason()).isEqualTo(com.eypasoft.euframe.common.exception.FailureReason.MODULE_DISABLED));
        assertThatThrownBy(() -> service.searchByType("pony", "TOPIC", 1, 20, ContentRating.GENERAL, ForumSearchViewer.anonymous()))
                .isInstanceOfSatisfying(BusinessException.class, ex -> assertThat(ex.getStatus()).isEqualTo(401));
    }

    @Test
    void searchOverviewRunsAllThreeBackendsConcurrentlyAndMatchesSequentialOutput() {
        ExecutorService executor = new SearchReadExecutorConfig().searchReadExecutor(6, 16);
        try {
            CountDownLatch barrier = new CountDownLatch(3);
            Set<String> threads = ConcurrentHashMap.newKeySet();

            var video = new ContentSearchView.Item(11L, 7L, "作者", "/avatar.png", "Equine Flight", "摘要", "/cover.png",
                    ArticleType.VIDEO, ArticleStatus.PUBLISHED, ContentRating.GENERAL, List.of("动画"),
                    100, 20, Instant.EPOCH, Instant.EPOCH);
            var topic = new ForumSearchView.Item(22L, "general", "综合区", "讨论帖", "节选", 8L, "发帖人", null,
                    50, 5, Instant.EPOCH, Instant.EPOCH);
            var account = new IdentityAccountView(33L, "twilight", "Twilight", "/t.png", "bio", "USER", 1, 0L, 4);

            var content = mock(SearchContentUseCase.class);
            var forum = mock(SearchForumUseCase.class);
            var accounts = mock(IdentityAccountDirectory.class);
            when(content.overview("pony", 8, ContentRating.GENERAL)).thenAnswer(inv -> {
                awaitBarrier(barrier, threads);
                return Map.of(ArticleType.VIDEO, new PageResult<>(List.of(video), 12, 2, 0, 8, true, false, false, 1));
            });
            when(forum.search("pony", 1, 8, ForumSearchViewer.anonymous())).thenAnswer(inv -> {
                awaitBarrier(barrier, threads);
                return new PageResult<>(List.of(topic), 4, 1, 0, 8, true, true, false, 1);
            });
            when(accounts.searchPublic("pony", 0, 8)).thenAnswer(inv -> {
                awaitBarrier(barrier, threads);
                return new PageResult<>(List.of(account), 2, 1, 0, 8, true, true, false, 1);
            });

            SearchService parallel = new SearchService(content, forum, accounts, RuntimeSettingsProvider.DEFAULTS, executor);
            SearchResponse parallelResponse = parallel.searchOverview("pony", ContentRating.GENERAL, ForumSearchViewer.anonymous());

            assertThat(threads).hasSize(3).allSatisfy(name -> assertThat(name).startsWith("search-read-"));

            var seqContent = mock(SearchContentUseCase.class);
            var seqForum = mock(SearchForumUseCase.class);
            var seqAccounts = mock(IdentityAccountDirectory.class);
            when(seqContent.overview("pony", 8, ContentRating.GENERAL)).thenReturn(
                    Map.of(ArticleType.VIDEO, new PageResult<>(List.of(video), 12, 2, 0, 8, true, false, false, 1)));
            when(seqForum.search("pony", 1, 8, ForumSearchViewer.anonymous())).thenReturn(
                    new PageResult<>(List.of(topic), 4, 1, 0, 8, true, true, false, 1));
            when(seqAccounts.searchPublic("pony", 0, 8)).thenReturn(
                    new PageResult<>(List.of(account), 2, 1, 0, 8, true, true, false, 1));

            SearchResponse sequentialResponse = new SearchService(seqContent, seqForum, seqAccounts)
                    .searchOverview("pony", ContentRating.GENERAL, ForumSearchViewer.anonymous());

            assertThat(parallelResponse).isEqualTo(sequentialResponse);
        } finally {
            executor.shutdown();
        }
    }

    @Test
    void searchOverviewSkipsDisabledModulesWhileRunningEnabledBackendsConcurrently() {
        ExecutorService executor = new SearchReadExecutorConfig().searchReadExecutor(6, 16);
        try {
            // Case 1: all content modules disabled -> skip content.overview, run forum + users concurrently.
            CountDownLatch forumAndUsersBarrier = new CountDownLatch(2);
            Set<String> case1Threads = ConcurrentHashMap.newKeySet();
            var contentDisabled = mock(SearchContentUseCase.class);
            var forum = mock(SearchForumUseCase.class);
            var accounts = mock(IdentityAccountDirectory.class);
            var settings = mock(RuntimeSettingsProvider.class);
            when(settings.featureModules()).thenReturn(new RuntimeSettingsProvider.FeatureModules(
                    false, false, false, false, false, true, true, true));
            when(settings.communityPolicy()).thenReturn(RuntimeSettingsProvider.CommunityPolicy.DEFAULTS);
            var topic = new ForumSearchView.Item(22L, "general", "综合区", "讨论帖", "节选", 8L, "发帖人", null,
                    50, 5, Instant.EPOCH, Instant.EPOCH);
            var account = new IdentityAccountView(33L, "twilight", "Twilight", "/t.png", "bio", "USER", 1, 0L, 4);
            when(forum.search("pony", 1, 8, ForumSearchViewer.anonymous())).thenAnswer(inv -> {
                awaitBarrier(forumAndUsersBarrier, case1Threads);
                return new PageResult<>(List.of(topic), 1, 1, 0, 8, true, true, false, 1);
            });
            when(accounts.searchPublic("pony", 0, 8)).thenAnswer(inv -> {
                awaitBarrier(forumAndUsersBarrier, case1Threads);
                return new PageResult<>(List.of(account), 1, 1, 0, 8, true, true, false, 1);
            });

            SearchResponse noContent = new SearchService(contentDisabled, forum, accounts, settings, executor)
                    .searchOverview("pony", ContentRating.GENERAL, ForumSearchViewer.anonymous());

            verifyNoInteractions(contentDisabled);
            assertThat(case1Threads).hasSize(2).allSatisfy(name -> assertThat(name).startsWith("search-read-"));
            assertThat(noContent.getVideos()).isEmpty();
            assertThat(noContent.getVideoCount()).isZero();
            assertThat(noContent.getTopicCount()).isEqualTo(1);
            assertThat(noContent.getUserCount()).isEqualTo(1);

            // Case 2: community disabled -> skip forum.search, run content + users concurrently.
            CountDownLatch contentAndUsersBarrier = new CountDownLatch(2);
            Set<String> case2Threads = ConcurrentHashMap.newKeySet();
            var contentEnabled = mock(SearchContentUseCase.class);
            var forumDisabled = mock(SearchForumUseCase.class);
            var accounts2 = mock(IdentityAccountDirectory.class);
            var settings2 = mock(RuntimeSettingsProvider.class);
            when(settings2.featureModules()).thenReturn(new RuntimeSettingsProvider.FeatureModules(
                    true, true, true, true, true, false, true, true));
            var video = new ContentSearchView.Item(11L, 7L, "作者", null, "Video", null, null,
                    ArticleType.VIDEO, ArticleStatus.PUBLISHED, ContentRating.GENERAL, List.of(),
                    0, 0, Instant.EPOCH, Instant.EPOCH);
            when(contentEnabled.overview("pony", 8, ContentRating.GENERAL)).thenAnswer(inv -> {
                awaitBarrier(contentAndUsersBarrier, case2Threads);
                return Map.of(ArticleType.VIDEO, new PageResult<>(List.of(video), 3, 1, 0, 8, true, true, false, 1));
            });
            when(accounts2.searchPublic("pony", 0, 8)).thenAnswer(inv -> {
                awaitBarrier(contentAndUsersBarrier, case2Threads);
                return new PageResult<>(List.of(account), 1, 1, 0, 8, true, true, false, 1);
            });

            SearchResponse noForum = new SearchService(contentEnabled, forumDisabled, accounts2, settings2, executor)
                    .searchOverview("pony", ContentRating.GENERAL, ForumSearchViewer.anonymous());

            verifyNoInteractions(forumDisabled);
            assertThat(case2Threads).hasSize(2).allSatisfy(name -> assertThat(name).startsWith("search-read-"));
            assertThat(noForum.getVideoCount()).isEqualTo(3);
            assertThat(noForum.getTopics()).isEmpty();
            assertThat(noForum.getTopicCount()).isZero();
            assertThat(noForum.getUserCount()).isEqualTo(1);
        } finally {
            executor.shutdown();
        }
    }

    @Test
    void searchOverviewFailsFastCancelsSiblingsAndUnwrapsBusinessException() {
        ExecutorService executor = new SearchReadExecutorConfig().searchReadExecutor(6, 16);
        CountDownLatch releaseSlowSiblings = new CountDownLatch(1);
        try {
            var content = mock(SearchContentUseCase.class);
            var forum = mock(SearchForumUseCase.class);
            var accounts = mock(IdentityAccountDirectory.class);
            when(content.overview("pony", 8, ContentRating.GENERAL)).thenAnswer(inv -> {
                releaseSlowSiblings.await(5, TimeUnit.SECONDS);
                return Map.of();
            });
            when(forum.search("pony", 1, 8, ForumSearchViewer.anonymous()))
                    .thenThrow(new BusinessException(503, "search.backend_unavailable", "上游不可用"));
            when(accounts.searchPublic("pony", 0, 8)).thenAnswer(inv -> {
                releaseSlowSiblings.await(5, TimeUnit.SECONDS);
                return PageResult.empty(0, 8);
            });

            SearchService service = new SearchService(content, forum, accounts, RuntimeSettingsProvider.DEFAULTS, executor);
            long startNanos = System.nanoTime();
            assertThatThrownBy(() -> service.searchOverview("pony", ContentRating.GENERAL, ForumSearchViewer.anonymous()))
                    .isInstanceOfSatisfying(BusinessException.class, ex -> {
                        assertThat(ex.getStatus()).isEqualTo(503);
                        assertThat(ex.getMessage()).isEqualTo("上游不可用");
                    });
            long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
            assertThat(elapsedMillis).isLessThan(2000L);

            CompletableFuture<String> failing = CompletableFuture.supplyAsync(() -> {
                throw new BusinessException(503, "search.backend_unavailable", "上游不可用");
            }, executor);
            CompletableFuture<String> sibling = new CompletableFuture<>();
            assertThatThrownBy(() -> ParallelReads.awaitAll(failing, sibling))
                    .isInstanceOf(BusinessException.class)
                    .hasMessage("上游不可用");
            assertThat(sibling.isCancelled()).isTrue();
        } finally {
            releaseSlowSiblings.countDown();
            executor.shutdown();
        }
    }

    @Test
    void searchOverviewFallsBackToCallerThreadUnderSaturationWithoutRejection() {
        ExecutorService saturatedPool = new SearchReadExecutorConfig().searchReadExecutor(1, 0);
        CountDownLatch releaseWorker = new CountDownLatch(1);
        Set<String> threads = ConcurrentHashMap.newKeySet();
        String callerThread = Thread.currentThread().getName();
        try {
            var content = mock(SearchContentUseCase.class);
            var forum = mock(SearchForumUseCase.class);
            var accounts = mock(IdentityAccountDirectory.class);
            when(content.overview("pony", 8, ContentRating.GENERAL)).thenAnswer(inv -> {
                threads.add(Thread.currentThread().getName());
                releaseWorker.await(5, TimeUnit.SECONDS);
                return Map.of();
            });
            when(forum.search("pony", 1, 8, ForumSearchViewer.anonymous())).thenAnswer(inv -> {
                threads.add(Thread.currentThread().getName());
                releaseWorker.countDown();
                return PageResult.empty(0, 8);
            });
            when(accounts.searchPublic("pony", 0, 8)).thenAnswer(inv -> {
                threads.add(Thread.currentThread().getName());
                releaseWorker.countDown();
                return PageResult.empty(0, 8);
            });

            SearchService service = new SearchService(content, forum, accounts, RuntimeSettingsProvider.DEFAULTS, saturatedPool);
            SearchResponse response = service.searchOverview("pony", ContentRating.GENERAL, ForumSearchViewer.anonymous());

            assertThat(response.getVideoCount()).isZero();
            assertThat(response.getTopicCount()).isZero();
            assertThat(response.getUserCount()).isZero();
            assertThat(threads).contains(callerThread);
            assertThat(threads).anyMatch(name -> name.startsWith("search-read-"));
        } finally {
            releaseWorker.countDown();
            saturatedPool.shutdown();
        }
    }

    @Test
    void searchOverviewParallelExecutionReducesSimulatedLatencyComparedToSequential() {
        ExecutorService executor = new SearchReadExecutorConfig().searchReadExecutor(6, 16);
        try {
            long simulatedBackendDelayMs = 80L;
            var content = mock(SearchContentUseCase.class);
            var forum = mock(SearchForumUseCase.class);
            var accounts = mock(IdentityAccountDirectory.class);
            when(content.overview("pony", 8, ContentRating.GENERAL)).thenAnswer(inv -> {
                sleepQuietly(simulatedBackendDelayMs);
                return Map.of();
            });
            when(forum.search("pony", 1, 8, ForumSearchViewer.anonymous())).thenAnswer(inv -> {
                sleepQuietly(simulatedBackendDelayMs);
                return PageResult.empty(0, 8);
            });
            when(accounts.searchPublic("pony", 0, 8)).thenAnswer(inv -> {
                sleepQuietly(simulatedBackendDelayMs);
                return PageResult.empty(0, 8);
            });

            SearchService sequential = new SearchService(content, forum, accounts);
            SearchService parallel = new SearchService(content, forum, accounts, RuntimeSettingsProvider.DEFAULTS, executor);

            long seqStart = System.nanoTime();
            sequential.searchOverview("pony", ContentRating.GENERAL, ForumSearchViewer.anonymous());
            long seqMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - seqStart);

            long parStart = System.nanoTime();
            parallel.searchOverview("pony", ContentRating.GENERAL, ForumSearchViewer.anonymous());
            long parMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - parStart);

            assertThat(seqMillis).isGreaterThanOrEqualTo(simulatedBackendDelayMs * 3 - 20);
            assertThat(parMillis).isLessThan(seqMillis - simulatedBackendDelayMs);
        } finally {
            executor.shutdown();
        }
    }

    @Test
    void springConfigBindsSearchReadExecutorPropertiesAndWiresIntoSearchService() {
        var content = mock(SearchContentUseCase.class);
        var forum = mock(SearchForumUseCase.class);
        var accounts = mock(IdentityAccountDirectory.class);
        Set<String> threads = ConcurrentHashMap.newKeySet();
        when(content.overview("pony", 8, ContentRating.GENERAL)).thenAnswer(inv -> {
            threads.add(Thread.currentThread().getName());
            return Map.of();
        });
        when(forum.search("pony", 1, 8, ForumSearchViewer.anonymous())).thenAnswer(inv -> {
            threads.add(Thread.currentThread().getName());
            return PageResult.empty(0, 8);
        });
        when(accounts.searchPublic("pony", 0, 8)).thenAnswer(inv -> {
            threads.add(Thread.currentThread().getName());
            return PageResult.empty(0, 8);
        });

        BoundedReadExecutors.BoundedReadExecutor[] captured = new BoundedReadExecutors.BoundedReadExecutor[1];
        new ApplicationContextRunner()
                .withUserConfiguration(SearchReadExecutorConfig.class, SearchService.class)
                .withBean("otherExecutor", Executor.class, () -> Runnable::run)
                .withBean(SearchContentUseCase.class, () -> content)
                .withBean(SearchForumUseCase.class, () -> forum)
                .withBean(IdentityAccountDirectory.class, () -> accounts)
                .withBean(RuntimeSettingsProvider.class, () -> RuntimeSettingsProvider.DEFAULTS)
                .withPropertyValues(
                        "app.search.read-pool.size=4",
                        "app.search.read-pool.queue-capacity=8")
                .run(context -> {
                    assertThat(context).hasBean(SearchReadExecutorConfig.BEAN_NAME);
                    ExecutorService bean = context.getBean(SearchReadExecutorConfig.BEAN_NAME, ExecutorService.class);
                    assertThat(bean).isInstanceOf(BoundedReadExecutors.BoundedReadExecutor.class);
                    BoundedReadExecutors.BoundedReadExecutor pool = (BoundedReadExecutors.BoundedReadExecutor) bean;
                    captured[0] = pool;
                    assertThat(pool.getCorePoolSize()).isEqualTo(4);
                    assertThat(pool.getMaximumPoolSize()).isEqualTo(4);
                    assertThat(pool.getQueueCapacity()).isEqualTo(8);
                    assertThat(pool.getThreadNamePrefix()).isEqualTo("search-read-");
                    assertThat(pool.getRejectedExecutionHandler())
                            .isInstanceOf(ThreadPoolExecutor.CallerRunsPolicy.class);

                    SearchService wired = context.getBean(SearchService.class);
                    wired.searchOverview("pony", ContentRating.GENERAL, ForumSearchViewer.anonymous());
                    assertThat(threads).isNotEmpty().allSatisfy(name -> assertThat(name).startsWith("search-read-"));
                });
        assertThat(captured[0]).isNotNull();
        assertThat(captured[0].isShutdown()).isTrue();
    }

    @Test
    void extendedSearchMergesLegacyTagDefaultsSortByKeywordPresenceAndForwardsCriteria() {
        var content = mock(SearchContentUseCase.class);
        var forum = mock(SearchForumUseCase.class);
        var accounts = mock(IdentityAccountDirectory.class);
        var service = new SearchService(content, forum, accounts);

        // 1. Tag-only query without explicit sort defaults to NEWEST and merges legacy tag + tags
        ContentSearchCriteria expectedTagOnly = new ContentSearchCriteria(
                "", ArticleType.LITERATURE, ContentSearchSort.NEWEST, ContentSearchPublishedWithin.MONTH,
                List.of("twilight", "fluttershy"), List.of("shipping"));
        when(content.search(expectedTagOnly, 1, 20, ContentRating.TEEN)).thenReturn(PageResult.empty(0, 20));

        var tagOnlyPage = service.searchByType("", "LITERATURE", 1, 20, ContentRating.TEEN,
                ForumSearchViewer.anonymous(), "Twilight", List.of("Fluttershy, twilight"), List.of("Shipping"),
                null, "month");
        assertThat(tagOnlyPage.content()).isEmpty();
        verify(content).search(expectedTagOnly, 1, 20, ContentRating.TEEN);

        // 2. Keyword query without explicit sort defaults to RELEVANCE
        ContentSearchCriteria expectedKeywordDefault = new ContentSearchCriteria(
                "equestria", ArticleType.VIDEO, ContentSearchSort.RELEVANCE, ContentSearchPublishedWithin.WEEK,
                List.of(), List.of("spoiler"));
        when(content.search(expectedKeywordDefault, 1, 20, ContentRating.GENERAL)).thenReturn(PageResult.empty(0, 20));

        service.searchByType(" equestria ", "VIDEO", 1, 20, ContentRating.GENERAL,
                ForumSearchViewer.anonymous(), null, null, List.of("Spoiler"), null, "WEEK");
        verify(content).search(expectedKeywordDefault, 1, 20, ContentRating.GENERAL);

        // 3. Explicit POPULAR sort with type=ALL
        ContentSearchCriteria expectedPopular = new ContentSearchCriteria(
                "music", null, ContentSearchSort.POPULAR, ContentSearchPublishedWithin.DAY,
                List.of("rock", "vocal"), List.of());
        when(content.search(expectedPopular, 2, 10, ContentRating.ADULT)).thenReturn(PageResult.empty(1, 10));

        service.searchByType("music", "ALL", 2, 10, ContentRating.ADULT,
                ForumSearchViewer.anonymous(), null, List.of("Rock", "Vocal"), null, "popular", "day");
        verify(content).search(expectedPopular, 2, 10, ContentRating.ADULT);

        // 4. Tags with USER or TOPIC type are rejected
        assertThatThrownBy(() -> service.searchByType("pony", "USER", 1, 20, ContentRating.GENERAL,
                ForumSearchViewer.anonymous(), null, List.of("tag1"), null, "NEWEST", null))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.searchByType("pony", "TOPIC", 1, 20, ContentRating.GENERAL,
                ForumSearchViewer.anonymous(), null, null, List.of("tag1"), "NEWEST", null))
                .isInstanceOf(BusinessException.class);

        verifyNoInteractions(forum, accounts);
    }

    @Test
    void extendedSearchRespectsDisabledContentModules() {
        var content = mock(SearchContentUseCase.class);
        var forum = mock(SearchForumUseCase.class);
        var accounts = mock(IdentityAccountDirectory.class);
        var settings = mock(RuntimeSettingsProvider.class);
        when(settings.featureModules()).thenReturn(new RuntimeSettingsProvider.FeatureModules(
                false, true, true, true, true, true, true, true));
        var service = new SearchService(content, forum, accounts, settings);

        assertThatThrownBy(() -> service.searchByType("pony", "VIDEO", 1, 20, ContentRating.GENERAL,
                ForumSearchViewer.anonymous(), null, List.of("tag1"), null, "POPULAR", "WEEK"))
                .isInstanceOfSatisfying(BusinessException.class, ex ->
                        assertThat(ex.getReason()).isEqualTo(com.eypasoft.euframe.common.exception.FailureReason.MODULE_DISABLED));
        verifyNoInteractions(content, forum, accounts);
    }

    @Test
    void extendedSearchWithoutTagsDispatchesNonContentTypesAndRespectsCommunityGuards() {
        var content = mock(SearchContentUseCase.class);
        var forum = mock(SearchForumUseCase.class);
        var accounts = mock(IdentityAccountDirectory.class);
        var settings = mock(RuntimeSettingsProvider.class);
        var service = new SearchService(content, forum, accounts, settings);

        when(settings.featureModules()).thenReturn(new RuntimeSettingsProvider.FeatureModules(
                true, true, true, true, true, true, true, true));
        when(settings.communityPolicy()).thenReturn(RuntimeSettingsProvider.CommunityPolicy.DEFAULTS);

        var account = new IdentityAccountView(5L, "alice", "Alice", "/a.png", "bio", "USER", 1, 0L, 3);
        when(accounts.searchPublic("ali", 0, 20))
                .thenReturn(new PageResult<>(List.of(account), 1, 1, 0, 20, true, true, false, 1));
        var users = service.searchByType("ali", "USER", 1, 20, ContentRating.GENERAL,
                ForumSearchViewer.anonymous(), null, null, null, "NEWEST", null);
        assertThat(users.content()).singleElement()
                .isInstanceOfSatisfying(SearchResponse.SearchUserView.class,
                        user -> assertThat(user.getUsername()).isEqualTo("alice"));

        when(forum.search("pony", 1, 20, ForumSearchViewer.anonymous())).thenReturn(PageResult.empty(0, 20));
        assertThat(service.searchByType("pony", "FORUM", 1, 20, ContentRating.GENERAL,
                ForumSearchViewer.anonymous(), null, null, null, "NEWEST", null).content()).isEmpty();
        verify(forum).search("pony", 1, 20, ForumSearchViewer.anonymous());

        when(settings.communityPolicy()).thenReturn(
                new RuntimeSettingsProvider.CommunityPolicy(true, false, false, 0, 0));
        assertThatThrownBy(() -> service.searchByType("pony", "TOPIC", 1, 20, ContentRating.GENERAL,
                ForumSearchViewer.anonymous(), null, null, null, "NEWEST", null))
                .isInstanceOfSatisfying(BusinessException.class, ex -> assertThat(ex.getStatus()).isEqualTo(401));

        when(settings.featureModules()).thenReturn(new RuntimeSettingsProvider.FeatureModules(
                true, true, true, true, true, false, true, true));
        assertThatThrownBy(() -> service.searchByType("pony", "TOPIC", 1, 20, ContentRating.GENERAL,
                ForumSearchViewer.anonymous(), null, null, null, "NEWEST", null))
                .isInstanceOfSatisfying(BusinessException.class, ex ->
                        assertThat(ex.getReason()).isEqualTo(com.eypasoft.euframe.common.exception.FailureReason.MODULE_DISABLED));
        verifyNoInteractions(content);
    }

    @Test
    void returnsEmptyPageForAllContentTypeWhenAllContentModulesAreDisabled() {
        var content = mock(SearchContentUseCase.class);
        var forum = mock(SearchForumUseCase.class);
        var accounts = mock(IdentityAccountDirectory.class);
        var settings = mock(RuntimeSettingsProvider.class);
        when(settings.featureModules()).thenReturn(new RuntimeSettingsProvider.FeatureModules(
                false, false, false, false, false, true, true, true));
        var service = new SearchService(content, forum, accounts, settings);

        assertThat(service.searchByType("pony", "ALL", 1, 20, ContentRating.GENERAL,
                ForumSearchViewer.anonymous(), "tag1").content()).isEmpty();
        assertThat(service.searchByType("pony", "ALL", 1, 20, ContentRating.GENERAL,
                ForumSearchViewer.anonymous()).content()).isEmpty();
        assertThat(service.searchByType("pony", "ALL", 1, 20, ContentRating.GENERAL,
                ForumSearchViewer.anonymous(), null, List.of("tag1"), null, "POPULAR", "WEEK").content()).isEmpty();
        verifyNoInteractions(content, forum, accounts);
    }

    @Test
    void trendingTermsEnforcesLimitBoundsRatingFallbackAndModuleSwitches() {
        var content = mock(SearchContentUseCase.class);
        var forum = mock(SearchForumUseCase.class);
        var accounts = mock(IdentityAccountDirectory.class);
        var settings = mock(RuntimeSettingsProvider.class);
        when(settings.featureModules()).thenReturn(new RuntimeSettingsProvider.FeatureModules(
                true, true, true, true, true, true, true, true));
        var service = new SearchService(content, forum, accounts, settings);

        when(content.trendingTags(10, ContentRating.GENERAL)).thenReturn(List.of(
                new ContentSearchView.TrendingTag(1L, " 动画 ", 15, 9.5),
                new ContentSearchView.TrendingTag(2L, "   ", 10, 8.0),
                new ContentSearchView.TrendingTag(3L, "音乐", 8, 6.2)
        ));
        List<TrendingTermView> clampedHigh = service.getTrendingTerms(99, null);
        assertThat(clampedHigh).containsExactly(
                new TrendingTermView("动画", 1L, 15, 9.5),
                new TrendingTermView("音乐", 3L, 8, 6.2)
        );
        verify(content).trendingTags(10, ContentRating.GENERAL);

        when(content.trendingTags(1, ContentRating.TEEN)).thenReturn(List.of(
                new ContentSearchView.TrendingTag(1L, "动画", 15, 9.5),
                new ContentSearchView.TrendingTag(4L, "额外", 5, 3.0)
        ));
        List<TrendingTermView> clampedLow = service.getTrendingTerms(0, ContentRating.TEEN);
        assertThat(clampedLow).containsExactly(new TrendingTermView("动画", 1L, 15, 9.5));
        verify(content).trendingTags(1, ContentRating.TEEN);

        // Disabled content modules -> empty without calling content
        when(settings.featureModules()).thenReturn(new RuntimeSettingsProvider.FeatureModules(
                false, false, false, false, false, true, true, true));
        assertThat(service.getTrendingTerms(10, ContentRating.GENERAL)).isEmpty();

        // Disabled search module -> MODULE_DISABLED
        when(settings.featureModules()).thenReturn(new RuntimeSettingsProvider.FeatureModules(
                true, true, true, true, true, true, true, false));
        assertThatThrownBy(() -> service.getTrendingTerms(10, ContentRating.GENERAL))
                .isInstanceOfSatisfying(BusinessException.class, ex ->
                        assertThat(ex.getReason()).isEqualTo(com.eypasoft.euframe.common.exception.FailureReason.MODULE_DISABLED));
    }

    @Test
    void trendingTermsCachesSeparatelyPerViewerRatingSoAdultTagsNeverLeak() {
        var content = mock(SearchContentUseCase.class);
        var forum = mock(SearchForumUseCase.class);
        var accounts = mock(IdentityAccountDirectory.class);
        when(content.trendingTags(10, ContentRating.ADULT)).thenReturn(List.of(
                new ContentSearchView.TrendingTag(1L, "公开标签", 10, 5.0),
                new ContentSearchView.TrendingTag(2L, "成人专属", 8, 9.0)
        ));
        when(content.trendingTags(10, ContentRating.GENERAL)).thenReturn(List.of(
                new ContentSearchView.TrendingTag(1L, "公开标签", 10, 5.0)
        ));

        new ApplicationContextRunner()
                .withUserConfiguration(TrendingCacheTestConfig.class, SearchReadExecutorConfig.class, SearchService.class)
                .withBean(SearchContentUseCase.class, () -> content)
                .withBean(SearchForumUseCase.class, () -> forum)
                .withBean(IdentityAccountDirectory.class, () -> accounts)
                .withBean(RuntimeSettingsProvider.class, () -> RuntimeSettingsProvider.DEFAULTS)
                .run(context -> {
                    SearchService wired = context.getBean(SearchService.class);

                    // Warm cache with ADULT viewer first
                    List<TrendingTermView> adultFirst = wired.getTrendingTerms(10, ContentRating.ADULT);
                    List<TrendingTermView> adultSecond = wired.getTrendingTerms(10, ContentRating.ADULT);
                    assertThat(adultFirst).extracting(TrendingTermView::term).containsExactly("公开标签", "成人专属");
                    assertThat(adultSecond).isEqualTo(adultFirst);

                    // Guest / GENERAL viewer must NOT receive cached ADULT terms
                    List<TrendingTermView> generalFirst = wired.getTrendingTerms(10, ContentRating.GENERAL);
                    List<TrendingTermView> generalSecond = wired.getTrendingTerms(10, null);
                    assertThat(generalFirst).extracting(TrendingTermView::term).containsExactly("公开标签");
                    assertThat(generalSecond).isEqualTo(generalFirst);

                    verify(content, times(1)).trendingTags(10, ContentRating.ADULT);
                    verify(content, times(1)).trendingTags(10, ContentRating.GENERAL);
                });
    }

    @Configuration
    @EnableCaching
    static class TrendingCacheTestConfig {
        @Bean
        CacheManager cacheManager() {
            return new ConcurrentMapCacheManager("search-trending");
        }
    }

    private static void awaitBarrier(CountDownLatch barrier, Set<String> threads) {
        threads.add(Thread.currentThread().getName());
        barrier.countDown();
        try {
            if (!barrier.await(5, TimeUnit.SECONDS)) {
                throw new AssertionError("Expected concurrent execution, but barrier timed out with remaining="
                        + barrier.getCount());
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new AssertionError("Interrupted while awaiting barrier", ex);
        }
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new AssertionError("Interrupted during simulated backend delay", ex);
        }
    }
}
