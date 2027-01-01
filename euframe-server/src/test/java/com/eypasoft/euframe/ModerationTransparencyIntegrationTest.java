package com.eypasoft.euframe;

import com.eypasoft.euframe.message.notification.application.NotificationService;
import com.eypasoft.euframe.moderation.application.port.in.ManageReportsUseCase;
import com.eypasoft.euframe.moderation.application.port.in.ManageUserSanctionsUseCase;
import com.eypasoft.euframe.moderation.application.port.in.SubmitReportUseCase;
import com.eypasoft.euframe.moderation.domain.ReportTargetType;
import com.eypasoft.euframe.user.identity.adapter.in.web.dto.RegisterRequest;
import com.eypasoft.euframe.user.identity.application.AuthService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * End-to-end verification for moderation report tracking, reporter & sanction notifications,
 * and sanction appeal submission/review authorization against real PostgreSQL + HTTP stack.
 */
class ModerationTransparencyIntegrationTest extends ApplicationHttpTestSupport {

    private final ObjectMapper mapper = JsonMapper.builder().build();

    @Test
    void fullModerationReportTrackingNotificationsAndSanctionAppealWorkflow(
            @Autowired AuthService auth,
            @Autowired JdbcTemplate jdbc,
            @Autowired SubmitReportUseCase submitReport,
            @Autowired ManageReportsUseCase manageReports,
            @Autowired ManageUserSanctionsUseCase manageSanctions,
            @Autowired NotificationService notifications
    ) throws Exception {
        long reporterId = register(auth, "modreporter1", "modreporter1@example.test");
        long targetUserId = register(auth, "modtarget1", "modtarget1@example.test");
        long otherUserId = register(auth, "modother1", "modother1@example.test");
        long editorId = register(auth, "modeditor1", "modeditor1@example.test");
        jdbc.update("UPDATE identity.user_account SET role = 'EDITOR' WHERE id = ?", editorId);

        HttpClient reporterClient = loginClient("modreporter1", "Password1234");
        HttpClient targetClient = loginClient("modtarget1", "Password1234");
        HttpClient otherClient = loginClient("modother1", "Password1234");
        HttpClient editorClient = loginClient("modeditor1", "Password1234");

        // 1. Reporter submits a report against targetUserId (USER target resolver is built-in)
        submitReport.submit(reporterId, ReportTargetType.USER, targetUserId, "ABUSE", "人身攻击");

        // Verify GET /api/v1/moderation/reports/mine returns the OPEN report without moderator identity
        JsonNode myReportsOpen = getJson(reporterClient, "/api/v1/moderation/reports/mine?page=1&size=10");
        assertThat(myReportsOpen.at("/data/totalElements").asLong()).isEqualTo(1L);
        JsonNode firstReport = myReportsOpen.at("/data/content/0");
        long reportId = Long.parseLong(firstReport.path("id").asText());
        assertThat(firstReport.path("targetType").asText()).isEqualTo("USER");
        assertThat(firstReport.path("targetId").asText()).isEqualTo(Long.toString(targetUserId));
        assertThat(firstReport.path("status").asText()).isEqualTo("OPEN");
        assertThat(firstReport.has("handledBy")).isFalse();
        assertThat(firstReport.has("handledByName")).isFalse();

        // 2. Editor resolves the report -> reporter receives system notification with /account/moderation link
        manageReports.handle(reportId, ManageReportsUseCase.Resolution.RESOLVED, "已核实并处理违规行为", editorId);

        JsonNode myReportsResolved = getJson(reporterClient, "/api/v1/moderation/reports/mine?status=RESOLVED");
        assertThat(myReportsResolved.at("/data/totalElements").asLong()).isEqualTo(1L);
        assertThat(myReportsResolved.at("/data/content/0/status").asText()).isEqualTo("RESOLVED");
        assertThat(myReportsResolved.at("/data/content/0/handleNote").asText()).isEqualTo("已核实并处理违规行为");
        assertThat(myReportsResolved.at("/data/content/0/handledAt").isNull()).isFalse();

        var reporterNotices = notifications.list(reporterId, null, 20).list();
        assertThat(reporterNotices).anySatisfy(n -> {
            assertThat(n.type()).isEqualTo("MODERATION_REPORT_RESOLVED");
            assertThat(n.actorId()).isNull();
            assertThat(n.payload().get("link")).isEqualTo("/account/moderation");
            assertThat(n.payload().get("handleNote")).isEqualTo("已核实并处理违规行为");
        });

        // 3. Editor mutes targetUser -> targetUser receives system notification & sees sanction in /sanctions/mine
        var sanction = manageSanctions.mute(targetUserId, editorId, 3, "多次刷屏");
        long sanctionId = Long.parseLong(sanction.id());

        var mutedNotices = notifications.list(targetUserId, null, 20).list();
        assertThat(mutedNotices).anySatisfy(n -> {
            assertThat(n.type()).isEqualTo("MODERATION_SANCTION_MUTED");
            assertThat(n.actorId()).isNull();
            assertThat(n.payload().get("link")).isEqualTo("/account/moderation");
            assertThat(n.payload().get("sanctionType")).isEqualTo("MUTE");
            assertThat(n.payload().get("reason")).isEqualTo("多次刷屏");
            assertThat(n.payload().get("expiresAt")).isNotBlank();
        });

        JsonNode mySanctions = getJson(targetClient, "/api/v1/moderation/sanctions/mine");
        assertThat(mySanctions.at("/data").size()).isEqualTo(1);
        assertThat(mySanctions.at("/data/0/id").asText()).isEqualTo(Long.toString(sanctionId));
        assertThat(mySanctions.at("/data/0/active").asBoolean()).isTrue();
        assertThat(mySanctions.at("/data/0/latestAppealStatus").isNull()).isTrue();
        assertThat(mySanctions.at("/data/0").has("issuedBy")).isFalse();

        // 4. Other user cannot appeal targetUser's sanction (403)
        HttpResponse<String> foreignAppeal = postJson(otherClient,
                "/api/v1/moderation/sanctions/" + sanctionId + "/appeal",
                Map.of("reason", "帮别人申诉"));
        assertThat(foreignAppeal.statusCode()).isEqualTo(403);

        // 5. Target user submits appeal -> succeeds; duplicate pending appeal -> 409
        HttpResponse<String> ownAppeal = postJson(targetClient,
                "/api/v1/moderation/sanctions/" + sanctionId + "/appeal",
                Map.of("reason", "账号误操作，请求复核"));
        assertThat(ownAppeal.statusCode()).isEqualTo(200);
        long appealId = Long.parseLong(mapper.readTree(ownAppeal.body()).at("/data/id").asText());

        HttpResponse<String> duplicateAppeal = postJson(targetClient,
                "/api/v1/moderation/sanctions/" + sanctionId + "/appeal",
                Map.of("reason", "再次申诉"));
        assertThat(duplicateAppeal.statusCode()).isEqualTo(409);

        // /sanctions/mine now shows latestAppealStatus = PENDING
        JsonNode mySanctionsWithAppeal = getJson(targetClient, "/api/v1/moderation/sanctions/mine");
        assertThat(mySanctionsWithAppeal.at("/data/0/latestAppealStatus").asText()).isEqualTo("PENDING");
        assertThat(mySanctionsWithAppeal.at("/data/0/latestAppeal/id").asText()).isEqualTo(Long.toString(appealId));

        // 6. Regular user cannot access admin appeals endpoint (403)
        HttpResponse<String> forbiddenAdminList = getRaw(targetClient, "/api/v1/admin/moderation/appeals");
        assertThat(forbiddenAdminList.statusCode()).isEqualTo(403);

        // 7. Editor lists PENDING appeals and approves with liftSanction = true
        JsonNode adminList = getJson(editorClient, "/api/v1/admin/moderation/appeals?status=PENDING");
        assertThat(adminList.at("/data/totalElements").asLong()).isGreaterThanOrEqualTo(1L);
        assertThat(adminList.at("/data/content/0/id").asText()).isEqualTo(Long.toString(appealId));

        HttpResponse<String> handleResp = postJson(editorClient,
                "/api/v1/admin/moderation/appeals/" + appealId + "/handle",
                Map.of("decision", "APPROVED", "reviewNote", "核实确属误判，已解除禁言", "liftSanction", true));
        assertThat(handleResp.statusCode()).isEqualTo(200);
        JsonNode handled = mapper.readTree(handleResp.body()).path("data");
        assertThat(handled.path("status").asText()).isEqualTo("APPROVED");
        assertThat(handled.path("sanctionActive").asBoolean()).isFalse();

        // Sanction is now inactive and user received MODERATION_APPEAL_APPROVED notification
        JsonNode mySanctionsAfter = getJson(targetClient, "/api/v1/moderation/sanctions/mine");
        assertThat(mySanctionsAfter.at("/data/0/active").asBoolean()).isFalse();
        assertThat(mySanctionsAfter.at("/data/0/latestAppealStatus").asText()).isEqualTo("APPROVED");

        var afterAppealNotices = notifications.list(targetUserId, null, 20).list();
        assertThat(afterAppealNotices).anySatisfy(n -> {
            assertThat(n.type()).isEqualTo("MODERATION_APPEAL_APPROVED");
            assertThat(n.actorId()).isNull();
            assertThat(n.payload().get("link")).isEqualTo("/account/moderation");
            assertThat(n.payload().get("sanctionLifted")).isEqualTo("true");
        });

        // 8. Verify unmute also emits MODERATION_SANCTION_UNMUTED notification
        manageSanctions.mute(otherUserId, editorId, 1, "临时测试");
        manageSanctions.unmute(otherUserId, editorId);
        var unmuteNotices = notifications.list(otherUserId, null, 20).list();
        assertThat(unmuteNotices).anySatisfy(n -> {
            assertThat(n.type()).isEqualTo("MODERATION_SANCTION_UNMUTED");
            assertThat(n.actorId()).isNull();
            assertThat(n.payload().get("link")).isEqualTo("/account/moderation");
        });
    }

    private long register(AuthService auth, String username, String email) {
        var req = new RegisterRequest();
        req.setUsername(username);
        req.setEmail(email);
        req.setPassword("Password1234");
        return auth.register(req.toCommand()).id();
    }

    private HttpClient loginClient(String username, String password) throws Exception {
        HttpClient client = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
        HttpResponse<String> response = postJson(client, "/api/v1/auth/login",
                Map.of("account", username, "password", password));
        assertThat(response.statusCode()).as("login %s -> %s", username, response.body()).isEqualTo(200);
        return client;
    }

    private JsonNode getJson(HttpClient client, String path) throws Exception {
        HttpResponse<String> response = getRaw(client, path);
        assertThat(response.statusCode()).as("GET %s -> %s", path, response.body()).isEqualTo(200);
        return mapper.readTree(response.body());
    }

    private HttpResponse<String> getRaw(HttpClient client, String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("X-EUFrame-CSRF", "1")
                .GET().build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> postJson(HttpClient client, String path, Object body) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("X-EUFrame-CSRF", "1")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)))
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
