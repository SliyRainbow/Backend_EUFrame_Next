package com.eypasoft.euframe.system.service;

import com.eypasoft.euframe.common.service.MailDeliveryException;
import com.eypasoft.euframe.common.service.MailDeliveryException.Failure;
import com.eypasoft.euframe.common.service.SystemMailSender.SystemMail;
import com.icegreen.greenmail.configuration.GreenMailConfiguration;
import com.icegreen.greenmail.junit5.GreenMailExtension;
import com.icegreen.greenmail.util.ServerSetupTest;
import jakarta.mail.SendFailedException;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.mail.MailSendException;

import javax.net.ssl.SSLHandshakeException;
import java.net.ServerSocket;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 系统邮件在一台真的（内存里的）SMTP 服务器上走完整会话：按后台设置登录、带上标题前缀与底部内容、
 * 发件人名称与中文标题正确编码；密码不对、服务器连不上、设置没填齐时说清楚卡在哪一步。
 */
class SmtpMailSenderTest {

    @RegisterExtension
    static final GreenMailExtension SMTP = new GreenMailExtension(ServerSetupTest.SMTP)
            .withConfiguration(GreenMailConfiguration.aConfig().withUser("support@example.test", "support@example.test", "app-password"))
            .withPerMethodLifecycle(true);

    private final SysConfigService configs = mock(SysConfigService.class);
    private final SystemConfigurationSecrets secrets = mock(SystemConfigurationSecrets.class);
    private final SmtpMailSender sender = new SmtpMailSender(configs, secrets);

    @Test
    void sendsThroughTheConfiguredServerWithPrefixFooterAndSenderName() throws Exception {
        configure(settings(), "app-password");

        sender.send(new SystemMail("reader@example.test", "注册验证码", "验证码：123456"));

        MimeMessage[] received = SMTP.getReceivedMessages();
        assertEquals(1, received.length);
        assertEquals("[EquestriaMemory] 注册验证码", received[0].getSubject());
        InternetAddress from = (InternetAddress) received[0].getFrom()[0];
        assertEquals("support@example.test", from.getAddress());
        assertEquals("EYPA.Team", from.getPersonal());
        String body = (String) received[0].getContent();
        assertThat(body).contains("123456").contains("此信为系统邮件，请不要直接回复");
    }

    @Test
    void reportsAuthenticationFailuresSeparately() {
        configure(settings(), "wrong-password");

        MailDeliveryException failure = assertThrows(MailDeliveryException.class,
                () -> sender.send(new SystemMail("reader@example.test", "测试", "正文")));

        assertEquals(Failure.AUTHENTICATION, failure.failure());
        assertEquals(0, SMTP.getReceivedMessages().length);
    }

    @Test
    void reportsAnUnreachableServerAsAConnectionProblem() throws Exception {
        int closedPort;
        try (ServerSocket probe = new ServerSocket(0)) {
            closedPort = probe.getLocalPort();
        }
        Map<String, Object> config = settings();
        config.put("smtpPort", closedPort);
        configure(config, "app-password");

        MailDeliveryException failure = assertThrows(MailDeliveryException.class,
                () -> sender.send(new SystemMail("reader@example.test", "测试", "正文")));

        assertEquals(Failure.CONNECTION, failure.failure());
    }

    @Test
    void refusesToSendAndListsWhatIsMissingWhenNotConfigured() {
        Map<String, Object> config = settings();
        config.put("mailEnabled", false);
        config.put("fromAddress", "");
        configure(config, "");

        assertFalse(sender.available());
        MailDeliveryException failure = assertThrows(MailDeliveryException.class,
                () -> sender.send(new SystemMail("reader@example.test", "测试", "正文")));

        assertEquals(Failure.NOT_CONFIGURED, failure.failure());
        assertThat(failure.getMessage()).contains("开启邮件发送", "SMTP 密码", "发件人邮箱");
        assertEquals(0, SMTP.getReceivedMessages().length);
    }

    @Test
    void treatsTheSettingsAsAvailableOnceEverythingRequiredIsFilledIn() {
        configure(settings(), "app-password");
        assertTrue(sender.available());

        // 内网中继不要认证：没有账号密码也算配好了
        Map<String, Object> relay = settings();
        relay.put("smtpAuth", false);
        relay.put("smtpUsername", "");
        configure(relay, "");
        assertTrue(sender.available());
    }

    @Test
    void neverFallsBackToPlaintextWhenStartTlsIsChosen() {
        Map<String, Object> config = settings();
        config.put("smtpSecurity", "STARTTLS");
        config.put("smtpPort", 587);
        var properties = SmtpMailSender.sender(MailSettings.read(config, "app-password")).getJavaMailProperties();

        assertEquals("true", properties.getProperty("mail.smtp.starttls.enable"));
        assertEquals("true", properties.getProperty("mail.smtp.starttls.required"));
        assertEquals("true", properties.getProperty("mail.smtp.auth"));
        assertEquals(String.valueOf(SmtpMailSender.CONNECT_TIMEOUT_MS), properties.getProperty("mail.smtp.connectiontimeout"));

        config.put("smtpSecurity", "SSL");
        config.put("smtpPort", 465);
        var ssl = SmtpMailSender.sender(MailSettings.read(config, "app-password")).getJavaMailProperties();
        assertEquals("true", ssl.getProperty("mail.smtp.ssl.enable"));
        assertEquals("true", ssl.getProperty("mail.smtp.ssl.checkserveridentity"));
    }

    @Test
    void findsTheCauseInsideSpringsPerMessageFailures() throws Exception {
        MailSendException tls = new MailSendException(Map.of(new Object(),
                new jakarta.mail.MessagingException("Could not convert socket to TLS", new SSLHandshakeException("PKIX path building failed"))));
        assertEquals(Failure.TLS, SmtpMailSender.classify(tls).failure());

        SendFailedException rejected = new SendFailedException("Invalid Addresses", null,
                new jakarta.mail.Address[0], new jakarta.mail.Address[0], new jakarta.mail.Address[]{new InternetAddress("nobody@example.test")});
        assertEquals(Failure.RECIPIENT_REJECTED, SmtpMailSender.classify(new MailSendException(Map.of(new Object(), rejected))).failure());
        assertEquals("Invalid Addresses", SmtpMailSender.classify(new MailSendException(Map.of(new Object(), rejected))).getMessage());
    }

    private Map<String, Object> settings() {
        Map<String, Object> config = new HashMap<>();
        config.put("mailEnabled", true);
        config.put("smtpHost", "127.0.0.1");
        config.put("smtpPort", ServerSetupTest.SMTP.getPort());
        config.put("smtpSecurity", "NONE");
        config.put("smtpAuth", true);
        config.put("smtpUsername", "support@example.test");
        config.put("fromAddress", "support@example.test");
        config.put("fromName", "EYPA.Team");
        config.put("subjectPrefix", "[EquestriaMemory]");
        config.put("footerText", "此信为系统邮件，请不要直接回复");
        return config;
    }

    private void configure(Map<String, Object> config, String password) {
        when(configs.getConfig(MailSettings.CONFIG_KEY)).thenReturn(config);
        when(secrets.read(MailSettings.CONFIG_KEY, MailSettings.PASSWORD_FIELD)).thenReturn(password);
    }
}
