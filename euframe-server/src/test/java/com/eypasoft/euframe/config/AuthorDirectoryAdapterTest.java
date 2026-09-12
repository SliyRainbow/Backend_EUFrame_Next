package com.eypasoft.euframe.config;

import com.eypasoft.euframe.common.model.AuthorSummary;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class AuthorDirectoryAdapterTest {
    @Test
    void batchLookupUsesOneDirectoryCallAndOnlyReturnsPublicCardFields() {
        var accounts = mock(IdentityAccountDirectory.class);
        when(accounts.findByIds(Set.of(1L, 2L, 3L))).thenReturn(Map.of(
                1L, new IdentityAccountView(1L, "username", " nickname ", "avatar", "bio", "ADMIN", 1, 8L, 10),
                2L, new IdentityAccountView(2L, " fallback ", " ", "", "", "USER", 1, 0L, 1)));
        var adapter = new AuthorDirectoryAdapter(accounts);
        assertThat(adapter.findByIds(Set.of(1L, 2L, 3L))).containsExactlyInAnyOrderEntriesOf(Map.of(
                1L, new AuthorSummary(1L, "nickname", "avatar"),
                2L, new AuthorSummary(2L, "fallback", "")));
        verify(accounts, times(1)).findByIds(any());
        verify(accounts, never()).findById(any());
        assertThat(adapter.findByIds(Set.of())).isEmpty();
        verifyNoMoreInteractions(accounts);
    }
}
