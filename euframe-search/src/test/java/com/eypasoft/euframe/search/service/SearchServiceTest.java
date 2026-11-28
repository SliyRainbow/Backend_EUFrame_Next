package com.eypasoft.euframe.search.service;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.content.application.port.in.SearchContentUseCase;
import com.eypasoft.euframe.content.application.query.ContentSearchView;
import com.eypasoft.euframe.content.domain.model.ArticleStatus;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.forum.application.port.in.SearchForumUseCase;
import com.eypasoft.euframe.forum.application.query.ForumSearchViewer;
import com.eypasoft.euframe.search.dto.SearchResponse;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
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
                new com.eypasoft.euframe.content.application.query.ContentFeedView.GamePreview("GAME", "Unity"), 3, 4, Instant.EPOCH);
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
}
