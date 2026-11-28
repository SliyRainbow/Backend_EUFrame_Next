package com.eypasoft.euframe.user.identity.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.utils.TokenBlacklistService;
import com.eypasoft.euframe.user.identity.application.port.out.AccountCredentialStore;
import com.eypasoft.euframe.user.identity.application.port.out.AccountCredentialStore.Account;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 找回密码：不告诉别人这个邮箱有没有注册；凭验证码设的新密码也要过强度检查，
 * 设好后旧令牌全部作废；弱密码不会白白用掉验证码。
 */
class PasswordRecoveryServiceTest {

    private static final Account READER = new Account(7L, "reader", "reader@example.test", "{bcrypt}old", true);

    private final AccountCredentialStore accounts = mock(AccountCredentialStore.class);
    private final PasswordEncoder passwords = mock(PasswordEncoder.class);
    private final EmailVerificationService verification = mock(EmailVerificationService.class);
    private final TokenBlacklistService blacklist = mock(TokenBlacklistService.class);
    private final PasswordRecoveryService service = new PasswordRecoveryService(accounts, passwords, verification, blacklist, 604_800_000L);

    @BeforeEach
    void setUp() {
        when(verification.mailAvailable()).thenReturn(true);
    }

    @Test
    void mailsTheOwnerButStaysSilentForAddressesWithoutAnActiveAccount() {
        when(accounts.findActiveByEmail("reader@example.test")).thenReturn(Optional.of(READER));
        when(accounts.findActiveByEmail("nobody@example.test")).thenReturn(Optional.empty());

        service.sendCode("reader@example.test");
        service.sendCode("nobody@example.test");

        verify(verification).deliver(EmailVerificationPurpose.RESET_PASSWORD, "reader@example.test", 7L, "reader");
        verify(verification, times(1)).deliver(any(), any(), any(), any());
        // 限流照样算：问一个没注册的邮箱，和问注册过的表现一样
        verify(verification).reserve(EmailVerificationPurpose.RESET_PASSWORD, "nobody@example.test");
    }

    @Test
    void saysSoWhenMailIsNotSetUp() {
        when(verification.mailAvailable()).thenReturn(false);

        assertEquals(503, assertThrows(BusinessException.class, () -> service.sendCode("reader@example.test")).getStatus());
        verify(verification, never()).reserve(any(), any());
    }

    @Test
    void setsTheNewPasswordAndSignsOutEverywhere() {
        when(accounts.findActiveByEmail("reader@example.test")).thenReturn(Optional.of(READER));
        when(passwords.encode("newPassword1")).thenReturn("{bcrypt}new");

        service.reset("reader@example.test", "123456", "newPassword1");

        var order = inOrder(verification, accounts, blacklist);
        order.verify(verification).consume(EmailVerificationPurpose.RESET_PASSWORD, "reader@example.test", 7L, "123456");
        order.verify(accounts).replacePassword(7L, "{bcrypt}new");
        order.verify(blacklist).revokeUserBefore(7L, 604_800_000L);
    }

    @Test
    void aWeakPasswordDoesNotUseUpTheCode() {
        when(accounts.findActiveByEmail("reader@example.test")).thenReturn(Optional.of(READER));

        assertThrows(BusinessException.class, () -> service.reset("reader@example.test", "123456", "12345678"));
        assertThrows(BusinessException.class, () -> service.reset("reader@example.test", "123456", "reader"));

        verify(verification, never()).consume(any(), any(), any(), any());
    }

    @Test
    void anUnknownAddressFailsLikeAnExpiredCode() {
        when(accounts.findActiveByEmail("nobody@example.test")).thenReturn(Optional.empty());

        assertEquals("验证码已失效，请重新获取", assertThrows(BusinessException.class,
                () -> service.reset("nobody@example.test", "123456", "newPassword1")).getMessage());
    }

    @Test
    void aWrongCodeLeavesThePasswordAlone() {
        when(accounts.findActiveByEmail("reader@example.test")).thenReturn(Optional.of(READER));
        doThrow(new BusinessException("验证码不正确，还可以再试 4 次")).when(verification)
                .consume(EmailVerificationPurpose.RESET_PASSWORD, "reader@example.test", 7L, "000000");

        assertThrows(BusinessException.class, () -> service.reset("reader@example.test", "000000", "newPassword1"));

        verify(accounts, never()).replacePassword(anyLong(), anyString());
        verify(blacklist, never()).revokeUserBefore(anyLong(), anyLong());
    }
}
