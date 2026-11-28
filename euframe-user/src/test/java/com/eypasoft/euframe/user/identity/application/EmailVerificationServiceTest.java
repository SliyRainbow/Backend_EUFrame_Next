package com.eypasoft.euframe.user.identity.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.MailDeliveryException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.common.service.SystemMailSender;
import com.eypasoft.euframe.common.utils.RateLimiter;
import com.eypasoft.euframe.user.identity.application.port.out.EmailVerificationStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 验证码：库里只有摘要、邮件里才有码；码与用途、邮箱、账号绑定；发得太勤、邮件不能用时说清楚；
 * 填错告诉还剩几次，错满、过期让人重新获取。
 */
class EmailVerificationServiceTest {

    private static final Pattern CODE_IN_MAIL = Pattern.compile("验证码：(\\d{6})");

    private final EmailVerificationStore store = mock(EmailVerificationStore.class);
    private final SystemMailSender mail = mock(SystemMailSender.class);
    private final RuntimeSettingsProvider settings = mock(RuntimeSettingsProvider.class);
    private final RateLimiter rateLimiter = mock(RateLimiter.class);
    private final EmailVerificationService service = new EmailVerificationService(
            store, mail, settings, rateLimiter, "0123456789abcdef0123456789abcdef");

    @BeforeEach
    void setUp() {
        when(mail.available()).thenReturn(true);
        when(settings.siteName()).thenReturn("小马记忆");
        when(rateLimiter.tryAcquire(anyString(), anyInt(), anyLong())).thenReturn(true);
    }

    @Test
    void storesOnlyADigestAndMailsTheCodeItself() {
        service.send(EmailVerificationPurpose.RESET_PASSWORD, " Reader@Example.test ", 7L, "reader");

        var mailed = ArgumentCaptor.forClass(SystemMailSender.SystemMail.class);
        verify(mail).send(mailed.capture());
        assertEquals("reader@example.test", mailed.getValue().to());
        assertEquals("找回密码验证码", mailed.getValue().subject());
        assertThat(mailed.getValue().body()).contains("小马记忆", "「reader」", "10 分钟内有效");
        Matcher code = CODE_IN_MAIL.matcher(mailed.getValue().body());
        assertTrue(code.find());

        var digest = ArgumentCaptor.forClass(String.class);
        verify(store).save(eq(EmailVerificationPurpose.RESET_PASSWORD), eq("reader@example.test"), eq(7L), digest.capture(),
                eq(EmailVerificationService.LIFETIME));
        assertThat(digest.getValue()).matches("[0-9a-f]{64}").doesNotContain(code.group(1));
        assertEquals(digest.getValue(), service.digest(EmailVerificationPurpose.RESET_PASSWORD, "reader@example.test", 7L, code.group(1)));
    }

    @Test
    void aCodeIsBoundToItsPurposeEmailAndAccount() {
        String base = service.digest(EmailVerificationPurpose.RESET_PASSWORD, "reader@example.test", 7L, "123456");

        assertNotEquals(base, service.digest(EmailVerificationPurpose.CHANGE_EMAIL, "reader@example.test", 7L, "123456"));
        assertNotEquals(base, service.digest(EmailVerificationPurpose.RESET_PASSWORD, "other@example.test", 7L, "123456"));
        assertNotEquals(base, service.digest(EmailVerificationPurpose.RESET_PASSWORD, "reader@example.test", 8L, "123456"));
        // 密钥不同（换了部署），同一个码的摘要也不同
        assertNotEquals(base, new EmailVerificationService(store, mail, settings, rateLimiter, "another-secret-another-secret-xx")
                .digest(EmailVerificationPurpose.RESET_PASSWORD, "reader@example.test", 7L, "123456"));
    }

    @Test
    void refusesWhenMailCannotBeSentOrTheMailboxWasJustSentOne() {
        when(mail.available()).thenReturn(false);
        assertEquals(503, assertThrows(BusinessException.class,
                () -> service.send(EmailVerificationPurpose.REGISTER, "reader@example.test", null, null)).getStatus());

        when(mail.available()).thenReturn(true);
        when(rateLimiter.tryAcquire(eq("auth:email-code:register:reader@example.test:minute"), eq(1), anyLong())).thenReturn(false);
        assertEquals(429, assertThrows(BusinessException.class,
                () -> service.send(EmailVerificationPurpose.REGISTER, "reader@example.test", null, null)).getStatus());
        verify(store, never()).save(any(), any(), any(), any(), any());
    }

    @Test
    void tellsTheVisitorWhenTheMailDidNotGoOut() {
        doThrow(new MailDeliveryException(MailDeliveryException.Failure.CONNECTION, "Connection refused", null))
                .when(mail).send(any());

        BusinessException failure = assertThrows(BusinessException.class,
                () -> service.send(EmailVerificationPurpose.REGISTER, "reader@example.test", null, null));

        assertEquals(503, failure.getStatus());
        assertThat(failure.getMessage()).doesNotContain("Connection refused");
    }

    @Test
    void acceptsTheRightCodeAndCountsDownTheWrongOnes() {
        String right = service.digest(EmailVerificationPurpose.REGISTER, "reader@example.test", null, "123456");
        when(store.consume(EmailVerificationPurpose.REGISTER, "reader@example.test", null, right, 5)).thenReturn(true);
        assertDoesNotThrow(() -> service.consume(EmailVerificationPurpose.REGISTER, "Reader@example.test", null, " 123456 "));

        when(store.recordFailure(EmailVerificationPurpose.REGISTER, "reader@example.test", null, 5)).thenReturn(2);
        assertEquals("验证码不正确，还可以再试 3 次", assertThrows(BusinessException.class,
                () -> service.consume(EmailVerificationPurpose.REGISTER, "reader@example.test", null, "654321")).getMessage());

        when(store.recordFailure(EmailVerificationPurpose.REGISTER, "reader@example.test", null, 5)).thenReturn(5);
        assertEquals("验证码错误次数太多，请重新获取", assertThrows(BusinessException.class,
                () -> service.consume(EmailVerificationPurpose.REGISTER, "reader@example.test", null, "654321")).getMessage());

        when(store.recordFailure(EmailVerificationPurpose.REGISTER, "reader@example.test", null, 5)).thenReturn(-1);
        assertEquals("验证码已失效，请重新获取", assertThrows(BusinessException.class,
                () -> service.consume(EmailVerificationPurpose.REGISTER, "reader@example.test", null, "654321")).getMessage());
    }

    @Test
    void doesNotSpendAnAttemptOnSomethingThatIsNotACode() {
        assertThrows(BusinessException.class,
                () -> service.consume(EmailVerificationPurpose.REGISTER, "reader@example.test", null, "12a456"));
        verify(store, never()).recordFailure(any(), any(), any(), anyInt());
    }
}
