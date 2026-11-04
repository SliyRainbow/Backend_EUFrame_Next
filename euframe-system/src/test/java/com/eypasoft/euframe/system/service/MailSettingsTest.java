package com.eypasoft.euframe.system.service;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 后台邮件设置的读取：缺省值、标题前缀与底部内容怎么拼、进邮件头的字段不许换行。 */
class MailSettingsTest {

    @Test
    void defaultsToAnAuthenticatedSslConnectionThatIsSwitchedOff() {
        MailSettings settings = MailSettings.read(Map.of(), null);

        assertFalse(settings.enabled());
        assertEquals(MailSettings.Security.SSL, settings.security());
        assertEquals(465, settings.port());
        assertTrue(settings.auth());
        assertEquals("", settings.password());
    }

    @Test
    void addsThePrefixAndFooterOnlyWhenTheyAreSet() {
        MailSettings plain = MailSettings.read(Map.of(), null);
        assertEquals("注册验证码", plain.subject("注册验证码"));
        assertEquals("正文", plain.body("正文\n\n"));

        MailSettings branded = MailSettings.read(Map.of(
                "subjectPrefix", "[EquestriaMemory]", "footerText", "  此信为系统邮件，请不要直接回复  "), null);
        assertEquals("[EquestriaMemory] 注册验证码", branded.subject("注册验证码"));
        assertEquals("正文\n\n--\n此信为系统邮件，请不要直接回复", branded.body("正文"));
    }

    @Test
    void flattensLineBreaksThatWouldStartANewHeader() {
        MailSettings settings = MailSettings.read(Map.of(), null);

        assertEquals("注册 验证码 Bcc: someone@example.test", settings.subject("注册\r\n验证码\nBcc: someone@example.test"));
    }

    @Test
    void readsNumbersSavedAsTextAndUnknownSecurityAsSsl() {
        MailSettings settings = MailSettings.read(Map.of("smtpPort", "587", "smtpSecurity", "starttls"), "");
        assertEquals(587, settings.port());
        assertEquals(MailSettings.Security.STARTTLS, settings.security());

        assertEquals(MailSettings.Security.SSL, MailSettings.read(Map.of("smtpSecurity", "TLS1.3"), "").security());
        assertEquals(-1, MailSettings.read(Map.of("smtpPort", "abc"), "").port());
    }
}
