package com.eypasoft.euframe.admin.service;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.user.api.ContentAccessPassAdministration;
import com.eypasoft.euframe.user.api.IdentityAdministration;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AdminUserServiceTest {

    @Test
    void masksSensitiveContactAndCashBalanceFailClosedUnlessOperatorIsAdministrator() {
        IdentityAdministration identity = mock(IdentityAdministration.class);
        ContentAccessPassAdministration passes = mock(ContentAccessPassAdministration.class);
        var account = new IdentityAdministration.AdminAccountView(
                42L, "twilight", "twilight@equestria.org", "13812345678",
                "Twilight", "/avatar.png", "USER", 1, new BigDecimal("198.50"),
                1200L, 4, 860L, Instant.parse("2026-01-01T00:00:00Z"), Instant.parse("2026-02-01T00:00:00Z")
        );
        when(identity.getAccount(42L)).thenReturn(account);
        when(identity.searchAccounts("twilight", 0, 20))
                .thenReturn(PageResult.of(List.of(account), new PageWindow(0, 20), 1L));

        AdminUserService service = new AdminUserService(identity, passes);

        var unauthenticatedView = service.getUserDetail(42L, null);
        assertThat(unauthenticatedView.getEmail()).isEqualTo("t***@equestria.org");
        assertThat(unauthenticatedView.getPhone()).isEqualTo("138****5678");
        assertThat(unauthenticatedView.getBalance()).isEqualByComparingTo(BigDecimal.ZERO);

        AuthenticatedAccount editor = mockAccount(7L, "EDITOR");
        var editorListView = service.getUserList("twilight", 0, 20, editor).content().getFirst();
        assertThat(editorListView.getEmail()).isEqualTo("t***@equestria.org");
        assertThat(editorListView.getPhone()).isEqualTo("138****5678");
        assertThat(editorListView.getBalance()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(editorListView.getPoints()).isEqualTo(1200L);

        AuthenticatedAccount admin = mockAccount(1L, "ADMIN");
        var adminView = service.getUserDetail(42L, admin);
        assertThat(adminView.getEmail()).isEqualTo("twilight@equestria.org");
        assertThat(adminView.getPhone()).isEqualTo("13812345678");
        assertThat(adminView.getBalance()).isEqualByComparingTo("198.50");
    }

    private static AuthenticatedAccount mockAccount(Long id, String role) {
        AuthenticatedAccount account = mock(AuthenticatedAccount.class);
        when(account.getId()).thenReturn(id);
        when(account.getRole()).thenReturn(role);
        return account;
    }
}
