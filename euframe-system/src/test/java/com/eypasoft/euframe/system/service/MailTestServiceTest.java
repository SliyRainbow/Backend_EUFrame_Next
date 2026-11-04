package com.eypasoft.euframe.system.service;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.MailDeliveryException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.common.service.SystemMailSender;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 后台测试邮件：发出去了说成功；发不出去不算接口错误，把卡在哪一步和服务器原话交给后台展示。 */
class MailTestServiceTest {

    private final SystemMailSender mail = mock(SystemMailSender.class);
    private final RuntimeSettingsProvider settings = mock(RuntimeSettingsProvider.class);
    private final MailTestService service = new MailTestService(mail, settings, "Asia/Shanghai");

    @Test
    void sendsARealMailNamingTheSite() {
        when(settings.siteName()).thenReturn("小马记忆");

        MailTestService.Result result = service.sendTest("  support@example.test ");

        assertTrue(result.delivered());
        var sent = ArgumentCaptor.forClass(SystemMailSender.SystemMail.class);
        verify(mail).send(sent.capture());
        assertEquals("support@example.test", sent.getValue().to());
        assertThat(sent.getValue().body()).contains("小马记忆");
    }

    @Test
    void returnsTheFailureInsteadOfThrowing() {
        doThrow(new MailDeliveryException(MailDeliveryException.Failure.AUTHENTICATION, "535 Error: authentication failed", null))
                .when(mail).send(any());

        MailTestService.Result result = service.sendTest("support@example.test");

        assertFalse(result.delivered());
        assertEquals(MailDeliveryException.Failure.AUTHENTICATION, result.failure());
        assertEquals("535 Error: authentication failed", result.detail());
    }

    @Test
    void rejectsAMalformedRecipientBeforeTouchingTheServer() {
        assertThrows(BusinessException.class, () -> service.sendTest("support"));
        verify(mail, never()).send(any());
    }
}
