package com.eypasoft.euframe.search.service;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.content.application.port.in.SearchContentUseCase;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.forum.application.port.in.SearchForumUseCase;
import com.eypasoft.euframe.search.dto.SearchResponse;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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

        var result = service.searchByType("ali", "USER", 0, 999, ContentRating.GENERAL);

        assertThat(result.content()).singleElement()
                .isInstanceOfSatisfying(SearchResponse.SearchUserView.class,
                        user -> assertThat(user.getUsername()).isEqualTo("alice"));
        verify(accounts).searchPublic("ali", 0, 50);
    }

    @Test
    void rejectsUnknownContentTypeBeforeCallingContentSearch() {
        SearchService service = new SearchService(
                mock(SearchContentUseCase.class),
                mock(SearchForumUseCase.class),
                mock(IdentityAccountDirectory.class)
        );

        assertThatThrownBy(() -> service.searchByType("term", "unknown", 1, 20, ContentRating.GENERAL))
                .isInstanceOf(BusinessException.class);
    }
}
