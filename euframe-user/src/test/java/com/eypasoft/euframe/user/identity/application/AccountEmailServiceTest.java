package com.eypasoft.euframe.user.identity.application;

import com.eypasoft.euframe.common.exception.BusinessException;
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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 换邮箱：码发到新地址；确认时要当前密码；新邮箱不能与现在的相同、不能被别人占着。 */
class AccountEmailServiceTest {

    private static final Account READER = new Account(7L, "reader", "old@example.test", "{bcrypt}hash", true);

    private final AccountCredentialStore accounts = mock(AccountCredentialStore.class);
    private final PasswordEncoder passwords = mock(PasswordEncoder.class);
    private final EmailVerificationService verification = mock(EmailVerificationService.class);
    private final AccountEmailService service = new AccountEmailService(accounts, passwords, verification);

    @BeforeEach
    void setUp() {
        when(accounts.findById(7L)).thenReturn(Optional.of(READER));
        when(accounts.lockById(7L)).thenReturn(Optional.of(READER));
        when(accounts.replaceEmail(anyLong(), anyString())).thenReturn(true);
        when(passwords.matches("Password123", "{bcrypt}hash")).thenReturn(true);
    }

    @Test
    void sendsTheCodeToTheNewAddress() {
        service.sendCode(7L, " New@Example.test ");

        verify(verification).send(EmailVerificationPurpose.CHANGE_EMAIL, "new@example.test", 7L, "reader");
    }

    @Test
    void refusesTheSameOrATakenAddressBeforeSendingAnything() {
        assertEquals("新邮箱与当前邮箱相同", assertThrows(BusinessException.class,
                () -> service.sendCode(7L, "OLD@example.test")).getMessage());
        when(accounts.emailTaken("taken@example.test")).thenReturn(true);
        assertEquals(409, assertThrows(BusinessException.class, () -> service.sendCode(7L, "taken@example.test")).getStatus());
        assertThrows(BusinessException.class, () -> service.sendCode(7L, "not-an-email"));
        verify(verification, never()).send(any(), any(), any(), any());
    }

    @Test
    void changesTheAddressWithTheCodeAndTheCurrentPassword() {
        assertEquals("new@example.test", service.change(7L, "New@example.test", "123456", "Password123"));

        verify(verification).consume(EmailVerificationPurpose.CHANGE_EMAIL, "new@example.test", 7L, "123456");
        verify(accounts).replaceEmail(7L, "new@example.test");
    }

    @Test
    void aWrongPasswordStopsTheChangeWithoutUsingTheCode() {
        assertEquals("当前密码不正确", assertThrows(BusinessException.class,
                () -> service.change(7L, "new@example.test", "123456", "guess")).getMessage());

        verify(verification, never()).consume(any(), any(), any(), any());
        verify(accounts, never()).replaceEmail(anyLong(), anyString());
    }

    @Test
    void losingARaceForTheAddressIsAConflict() {
        when(accounts.replaceEmail(7L, "new@example.test")).thenReturn(false);

        assertEquals(409, assertThrows(BusinessException.class,
                () -> service.change(7L, "new@example.test", "123456", "Password123")).getStatus());
    }
}
