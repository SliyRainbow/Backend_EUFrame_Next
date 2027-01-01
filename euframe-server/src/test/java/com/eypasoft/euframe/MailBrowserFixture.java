package com.eypasoft.euframe;

import com.eypasoft.euframe.system.service.SysConfigService;
import tools.jackson.databind.json.JsonMapper;
import com.icegreen.greenmail.util.GreenMail;
import com.icegreen.greenmail.util.ServerSetup;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.Map;
import java.util.UUID;

/** Real loopback SMTP and a private, test-only inbox. Nothing can relay to an external recipient. */
final class MailBrowserFixture implements AutoCloseable {
    private final SysConfigService settings;
    private final Map<String, Object> previousMail;
    private final Map<String, Object> previousPolicy;
    private final GreenMail smtp = new GreenMail(new ServerSetup(0, "127.0.0.1", ServerSetup.PROTOCOL_SMTP));
    private final HttpServer inbox;
    private final String token = UUID.randomUUID().toString();

    MailBrowserFixture(SysConfigService settings) throws IOException {
        this.settings = settings;
        previousMail = settings.getConfig("mail_config");
        previousPolicy = settings.getConfig("user_policy");
        inbox = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        inbox.createContext("/messages", this::messages);
        smtp.setUser("support@example.test", "support@example.test", "fixture-mail-password");
        smtp.start();
        inbox.start();
        try {
            settings.saveConfig("mail_config", "Disposable SMTP", Map.of(
                    "mailEnabled", true, "smtpHost", "127.0.0.1", "smtpPort", smtp.getSmtp().getPort(),
                    "smtpSecurity", "NONE", "smtpAuth", true, "smtpUsername", "support@example.test",
                    "smtpPassword", "fixture-mail-password", "fromAddress", "support@example.test"), null);
            var policy = new java.util.HashMap<>(previousPolicy);
            policy.put("requireEmailVerification", true);
            policy.put("allowRegistration", true);
            settings.saveConfig("user_policy", "Browser verification policy", policy, null);
        } catch (RuntimeException failure) {
            close();
            throw failure;
        }
    }

    void configure(ProcessBuilder process) {
        process.environment().put("EUFRAME_E2E_MAILBOX_URL", "http://127.0.0.1:" + inbox.getAddress().getPort());
        process.environment().put("EUFRAME_E2E_MAILBOX_TOKEN", token);
    }

    private void messages(HttpExchange exchange) throws IOException {
        try (exchange) {
            if (!"GET".equals(exchange.getRequestMethod()) || !token.equals(exchange.getRequestHeaders().getFirst("X-Test-Inbox"))) {
                exchange.sendResponseHeaders(403, -1);
                return;
            }
            var messages = new ArrayList<Map<String, Object>>();
            try {
                for (var message : smtp.getReceivedMessages()) {
                    var recipients = java.util.Arrays.stream(message.getAllRecipients()).map(Object::toString).toList();
                    messages.add(Map.of("recipients", recipients, "subject", message.getSubject(), "body", message.getContent()));
                }
            } catch (Exception failure) {
                exchange.sendResponseHeaders(500, -1);
                return;
            }
            byte[] body = JsonMapper.builder().build().writeValueAsBytes(messages);
            exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            exchange.getResponseHeaders().set("Cache-Control", "no-store");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
        }
    }

    @Override
    public void close() {
        try {
            settings.saveConfig("mail_config", "Restored test settings", previousMail, null);
            settings.saveConfig("user_policy", "Restored test settings", previousPolicy, null);
        } finally {
            inbox.stop(0);
            smtp.stop();
        }
    }
}
