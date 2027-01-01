package com.eypasoft.euframe.user.identity.adapter.out.persistence;

import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.user.api.AccountStatus;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Dispatch behavior for empty-keyword browsing versus keyword-filtered user search. */
class JpaIdentityAccountAdapterTest {

    @Test
    void publicSearchWithNullEmptyOrWhitespaceKeywordUsesActiveBrowseQuery() {
        UserRepository repository = mock(UserRepository.class);
        JpaIdentityAccountAdapter adapter = new JpaIdentityAccountAdapter(repository);
        PageRequest expectedPage = PageRequest.of(1, 20);
        when(repository.findByStatusOrderByIdDesc(AccountStatus.ACTIVE.code(), expectedPage)).thenReturn(Page.empty(expectedPage));

        adapter.searchPublicUsers(null, new PageWindow(1, 20));
        adapter.searchPublicUsers("", new PageWindow(1, 20));
        adapter.searchPublicUsers("   \t\n ", new PageWindow(1, 20));

        verify(repository, never()).searchPublicUsers(anyString(), anyString(), any());
        verify(repository, org.mockito.Mockito.times(3))
                .findByStatusOrderByIdDesc(AccountStatus.ACTIVE.code(), expectedPage);
    }

    @Test
    void publicSearchWithKeywordNormalizesAndEscapesWildcards() {
        UserRepository repository = mock(UserRepository.class);
        JpaIdentityAccountAdapter adapter = new JpaIdentityAccountAdapter(repository);
        PageRequest expectedPage = PageRequest.of(0, 15);
        when(repository.searchPublicUsers("alice%_\\x", "alice\\%\\_\\\\x", expectedPage))
                .thenReturn(Page.empty(expectedPage));

        adapter.searchPublicUsers("  AlIcE%_\\X  ", new PageWindow(0, 15));

        verify(repository).searchPublicUsers("alice%_\\x", "alice\\%\\_\\\\x", expectedPage);
        verify(repository, never()).findByStatusOrderByIdDesc(anyInt(), any());
    }

    @Test
    void adminSearchWithNullEmptyOrWhitespaceKeywordUsesFindAllDescendingById() {
        UserRepository repository = mock(UserRepository.class);
        JpaIdentityAccountAdapter adapter = new JpaIdentityAccountAdapter(repository);
        PageRequest expectedPage = PageRequest.of(2, 10, Sort.by("id").descending());
        when(repository.findAll(expectedPage)).thenReturn(Page.empty(expectedPage));

        adapter.searchAdminUsers(null, new PageWindow(2, 10));
        adapter.searchAdminUsers("", new PageWindow(2, 10));
        adapter.searchAdminUsers("   ", new PageWindow(2, 10));

        verify(repository, never()).searchAdminUsers(anyString(), any());
        verify(repository, org.mockito.Mockito.times(3)).findAll(expectedPage);
    }

    @Test
    void adminSearchWithKeywordNormalizesAndEscapesWildcards() {
        UserRepository repository = mock(UserRepository.class);
        JpaIdentityAccountAdapter adapter = new JpaIdentityAccountAdapter(repository);
        PageRequest expectedPage = PageRequest.of(0, 25, Sort.by("id").descending());
        when(repository.searchAdminUsers("ops\\_1\\%@example.test", expectedPage))
                .thenReturn(Page.empty(expectedPage));

        adapter.searchAdminUsers("  OPS_1%@Example.TEST ", new PageWindow(0, 25));

        verify(repository).searchAdminUsers("ops\\_1\\%@example.test", expectedPage);
        verify(repository, never()).findAll(any(org.springframework.data.domain.Pageable.class));
    }
}
