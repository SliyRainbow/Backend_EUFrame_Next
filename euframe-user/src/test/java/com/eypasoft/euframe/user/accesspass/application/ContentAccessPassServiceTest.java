package com.eypasoft.euframe.user.accesspass.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.user.accesspass.domain.AccessPass;
import com.eypasoft.euframe.user.accesspass.domain.PassMethod;
import com.eypasoft.euframe.user.accesspass.domain.PassRating;
import com.eypasoft.euframe.user.api.ContentAccessPassAdministration.GrantCommand;
import com.eypasoft.euframe.user.api.ContentAccessPassAdministration.PassView;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 通行证的热路径查询与管理员的授予、撤销：只有管理员能动；分级与到期要合法；
 * 已有未撤销的就改原行；授予、撤销都先拿这个人的锁。
 */
class ContentAccessPassServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-05T08:00:00Z");
    private static final long USER = 7L;

    private final InMemoryAccessPasses store = new InMemoryAccessPasses();
    private final IdentityAccountDirectory accounts = mock(IdentityAccountDirectory.class);
    private final ContentAccessPassService service = new ContentAccessPassService(store, accounts, new FixedBusinessClock(NOW), store);

    ContentAccessPassServiceTest() {
        when(accounts.findById(anyLong())).thenReturn(Optional.empty());
        when(accounts.findById(USER)).thenReturn(Optional.of(new IdentityAccountView(USER, "u", "U", "", "", "USER", 1, 1L, 1)));
    }

    @Test
    void theHotPathReportsActivePassAndDowngradesAdultForKnownMinors() {
        assertThat(service.activeMaxRating(USER)).isEmpty();
        store.save(new AccessPass(AccessPass.UNSAVED_ID, USER, PassRating.ADULT, PassMethod.PURCHASE, null,
                NOW.minus(Duration.ofDays(31)), NOW.minus(Duration.ofDays(1)), null));
        assertThat(service.activeMaxRating(USER)).isEmpty();
        assertThat(service.findCurrent(USER)).hasValueSatisfying(view -> assertThat(view.active()).isFalse());

        service.grant(USER, new GrantCommand("TEEN", null, null), admin());
        assertThat(service.activeMaxRating(USER)).contains("TEEN");

        service.grant(USER, new GrantCommand("ADULT", null, null), admin());
        assertThat(service.activeMaxRating(USER)).contains("ADULT");

        store.bornOn(USER, java.time.LocalDate.of(2012, 5, 1));
        assertThat(service.activeMaxRating(USER)).contains("TEEN");
        assertThat(service.activeMaxRating(0)).isEmpty();
    }

    @Test
    void anAdminGrantUpdatesTheCurrentRowAndRecordsWhoGaveIt() {
        PassView first = service.grant(USER, new GrantCommand("ADULT", NOW.plus(Duration.ofDays(30)), " 核实过 "), admin());
        PassView second = service.grant(USER, new GrantCommand("adult", null, null), admin());

        assertThat(second.id()).isEqualTo(first.id());
        assertThat(second).isEqualTo(new PassView(first.id(), USER, "ADULT", "ADMIN_GRANT", 1L, NOW, null, null, true));
        assertThat(first.note()).isEqualTo("核实过");
        assertThat(store.locks()).containsExactly(USER, USER);
    }

    @Test
    void onlyAnAdminMayGrantOrRevoke() {
        AuthenticatedAccount editor = account("EDITOR");
        for (AuthenticatedAccount operator : new AuthenticatedAccount[]{null, editor}) {
            assertRefused(() -> service.grant(USER, new GrantCommand("ADULT", null, null), operator), 403, "content_pass.forbidden");
            assertRefused(() -> service.revoke(USER, operator), 403, "content_pass.forbidden");
        }
        assertThat(store.locks()).isEmpty();
    }

    @Test
    void aGrantNeedsAKnownRatingAFutureExpiryAndAnExistingAccount() {
        assertRefused(() -> service.grant(USER, new GrantCommand("GENERAL", null, null), admin()), 400, "content_pass.rating_invalid");
        assertRefused(() -> service.grant(USER, null, admin()), 400, "content_pass.rating_invalid");
        assertRefused(() -> service.grant(USER, new GrantCommand("ADULT", NOW, null), admin()), 400, "content_pass.expiry_invalid");
        assertRefused(() -> service.grant(404L, new GrantCommand("ADULT", null, null), admin()), 400, "content_pass.user_not_found");
    }

    @Test
    void revokingMakesTheRowHistoryAndAllowsANewGrant() {
        service.grant(USER, new GrantCommand("ADULT", null, null), admin());

        service.revoke(USER, admin());

        assertThat(service.findCurrent(USER)).isEmpty();
        assertThat(store.revoked()).hasSize(1);
        assertRefused(() -> service.revoke(USER, admin()), 400, "content_pass.nothing_to_revoke");
        assertThat(service.grant(USER, new GrantCommand("ADULT", null, null), admin()).maxRating()).isEqualTo("ADULT");
    }

    private static AuthenticatedAccount admin() {
        return account("ADMIN");
    }

    private static AuthenticatedAccount account(String role) {
        AuthenticatedAccount account = mock(AuthenticatedAccount.class);
        when(account.getId()).thenReturn(1L);
        when(account.getRole()).thenReturn(role);
        return account;
    }

    private static void assertRefused(Runnable action, int status, String messageKey) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(BusinessException.class, e -> {
            assertThat(e.getStatus()).isEqualTo(status);
            assertThat(e.getMessageKey()).isEqualTo(messageKey);
        });
    }
}
