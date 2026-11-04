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
import static org.mockito.Mockito.when;

class SearchServiceTest {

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
}
