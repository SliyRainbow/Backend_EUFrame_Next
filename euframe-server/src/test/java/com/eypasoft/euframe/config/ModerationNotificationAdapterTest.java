package com.eypasoft.euframe.config;

import com.eypasoft.euframe.message.notification.application.NotificationService;
import com.eypasoft.euframe.moderation.application.port.out.ModerationNotificationPort.AppealHandledNotice;
import com.eypasoft.euframe.moderation.application.port.out.ModerationNotificationPort.ReportHandledNotice;
import com.eypasoft.euframe.moderation.application.port.out.ModerationNotificationPort.SanctionMutedNotice;
import com.eypasoft.euframe.moderation.application.port.out.ModerationNotificationPort.SanctionUnmutedNotice;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Instant;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class ModerationNotificationAdapterTest {

    @SuppressWarnings("unchecked")
    @Test
    void publishesSystemNotificationsWithDeepLinkToAccountModeration() {
        NotificationService notifications = mock(NotificationService.class);
        ModerationNotificationAdapter adapter = new ModerationNotificationAdapter(
                notifications, new AfterCommitSideEffects(mock(PlatformTransactionManager.class)));

        adapter.publishReportHandled(new ReportHandledNotice(11L, 101L, "TOPIC", 55L, "SPAM", "RESOLVED", "已删帖"));
        ArgumentCaptor<Map<String, String>> reportPayload = ArgumentCaptor.forClass(Map.class);
        verify(notifications).record(eq(11L), eq("MODERATION_REPORT_RESOLVED"), isNull(),
                eq("REPORT"), eq("101"), reportPayload.capture(), eq("moderation:report:101:RESOLVED"));
        assertEquals("/account/moderation", reportPayload.getValue().get("link"));
        assertEquals("reports", reportPayload.getValue().get("section"));
        assertEquals("已删帖", reportPayload.getValue().get("handleNote"));
        assertTrue(reportPayload.getValue().get("summary").contains("已删帖"));

        Instant expiresAt = Instant.parse("2027-01-10T00:00:00Z");
        adapter.publishSanctionMuted(new SanctionMutedNotice(12L, 202L, "MUTE", "刷屏", expiresAt));
        ArgumentCaptor<Map<String, String>> mutePayload = ArgumentCaptor.forClass(Map.class);
        verify(notifications).record(eq(12L), eq("MODERATION_SANCTION_MUTED"), isNull(),
                eq("SANCTION"), eq("202"), mutePayload.capture(), eq("moderation:sanction:mute:202"));
        assertEquals("/account/moderation", mutePayload.getValue().get("link"));
        assertEquals("MUTE", mutePayload.getValue().get("sanctionType"));
        assertEquals("刷屏", mutePayload.getValue().get("reason"));
        assertEquals(expiresAt.toString(), mutePayload.getValue().get("expiresAt"));
        assertTrue(mutePayload.getValue().get("summary").contains("2027-01-10 00:00 UTC"));
        assertFalse(mutePayload.getValue().get("summary").contains(expiresAt.toString()));

        adapter.publishSanctionUnmuted(new SanctionUnmutedNotice(12L, 202L, "MUTE", "刷屏"));
        ArgumentCaptor<Map<String, String>> unmutePayload = ArgumentCaptor.forClass(Map.class);
        verify(notifications).record(eq(12L), eq("MODERATION_SANCTION_UNMUTED"), isNull(),
                eq("SANCTION"), eq("202"), unmutePayload.capture(), eq("moderation:sanction:unmute:202"));
        assertEquals("/account/moderation", unmutePayload.getValue().get("link"));

        adapter.publishAppealHandled(new AppealHandledNotice(12L, 303L, 202L, "APPROVED", "误判撤销", true));
        ArgumentCaptor<Map<String, String>> appealPayload = ArgumentCaptor.forClass(Map.class);
        verify(notifications).record(eq(12L), eq("MODERATION_APPEAL_APPROVED"), isNull(),
                eq("SANCTION_APPEAL"), eq("303"), appealPayload.capture(), eq("moderation:appeal:303:APPROVED"));
        assertEquals("/account/moderation", appealPayload.getValue().get("link"));
        assertEquals("true", appealPayload.getValue().get("sanctionLifted"));
    }
}
