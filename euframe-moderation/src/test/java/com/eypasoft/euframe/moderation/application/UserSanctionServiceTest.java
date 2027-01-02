package com.eypasoft.euframe.moderation.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.moderation.application.port.in.SpeechGuard;
import com.eypasoft.euframe.moderation.application.port.in.UserSanctionQuery;
import com.eypasoft.euframe.moderation.application.port.out.ModerationNotificationPort;
import com.eypasoft.euframe.moderation.application.port.out.ModerationNotificationPort.SanctionMutedNotice;
import com.eypasoft.euframe.moderation.application.port.out.ModerationNotificationPort.SanctionUnmutedNotice;
import com.eypasoft.euframe.moderation.application.port.out.UserSanctionPersistencePort;
import com.eypasoft.euframe.moderation.application.port.out.UserSanctionPersistencePort.SanctionRow;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 禁言处置：续期语义、永久禁言、撤销边界，以及发言校验的文案。 */
class UserSanctionServiceTest {

    private static final long TARGET = 42L;
    private static final long OPERATOR = 7L;

    private UserSanctionPersistencePort sanctions;
    private IdentityAccountDirectory accounts;
    private ModerationNotificationPort notifications;
    private UserSanctionService service;

    @BeforeEach
    void setUp() {
        sanctions = mock(UserSanctionPersistencePort.class);
        accounts = mock(IdentityAccountDirectory.class);
        notifications = mock(ModerationNotificationPort.class);
        service = new UserSanctionService(sanctions, accounts, notifications);
        when(sanctions.lockSubjects(TARGET, OPERATOR)).thenReturn(java.util.Map.of(
                TARGET, new UserSanctionPersistencePort.Subject("USER", true),
                OPERATOR, new UserSanctionPersistencePort.Subject("EDITOR", true)));
        when(sanctions.insertMute(anyLong(), anyLong(), any(), any()))
                .thenAnswer(call -> row(call.getArgument(2), call.getArgument(3), null));
    }

    private static SanctionRow row(Instant expiresAt, String reason, Instant revokedAt) {
        return new SanctionRow(1L, TARGET, "MUTE", reason == null ? "" : reason, OPERATOR,
                Instant.now(), expiresAt, revokedAt, revokedAt == null);
    }

    @Test
    void muteRevokesTheExistingOneFirstSoOnlyOneRecordStaysActive() {
        service.mute(TARGET, OPERATOR, 3, "刷屏");
        // 续期语义：先撤旧再下新，否则同一个人挂多条生效记录，撤销时说不清撤哪条
        verify(sanctions).revokeActive(TARGET, OPERATOR);
        verify(sanctions).insertMute(eq(TARGET), eq(OPERATOR), any(Instant.class), eq("刷屏"));
        ArgumentCaptor<SanctionMutedNotice> captor = ArgumentCaptor.forClass(SanctionMutedNotice.class);
        verify(notifications).publishSanctionMuted(captor.capture());
        assertEquals(TARGET, captor.getValue().userId());
        assertEquals("MUTE", captor.getValue().sanctionType());
        assertEquals("刷屏", captor.getValue().reason());
        assertTrue(captor.getValue().expiresAt() != null);
    }

    @Test
    void reviewersCannotSanctionAdministratorsOrOtherReviewers() {
        for (String role : List.of("ADMIN", "EDITOR")) {
            when(sanctions.lockSubjects(TARGET, OPERATOR)).thenReturn(java.util.Map.of(
                    TARGET, new UserSanctionPersistencePort.Subject(role, true),
                    OPERATOR, new UserSanctionPersistencePort.Subject("EDITOR", true)));
            assertThrows(BusinessException.class, () -> service.mute(TARGET, OPERATOR, 1, ""));
            assertThrows(BusinessException.class, () -> service.unmute(TARGET, OPERATOR));
        }
        verify(sanctions, never()).revokeActive(anyLong(), anyLong());
    }

    @Test
    void rejectsUnauthorizedOperatorAndMissingTargetWithExpectedErrorMessages() {
        when(sanctions.lockSubjects(TARGET, OPERATOR)).thenReturn(Map.of(
                TARGET, new UserSanctionPersistencePort.Subject("USER", true),
                OPERATOR, new UserSanctionPersistencePort.Subject("USER", true)));
        BusinessException unauthorized = assertThrows(BusinessException.class,
                () -> service.mute(TARGET, OPERATOR, 1, "刷屏"));
        assertEquals(403, unauthorized.getStatus());
        assertEquals("无权处置用户禁言", unauthorized.getMessage());

        when(sanctions.lockSubjects(TARGET, OPERATOR)).thenReturn(Map.of(
                OPERATOR, new UserSanctionPersistencePort.Subject("ADMIN", true)));
        BusinessException missingTarget = assertThrows(BusinessException.class,
                () -> service.unmute(TARGET, OPERATOR));
        assertEquals(404, missingTarget.getStatus());
        assertEquals("用户不存在", missingTarget.getMessage());
    }

    @Test
    void muteWithoutDaysIsPermanent() {
        service.mute(TARGET, OPERATOR, null, "");
        ArgumentCaptor<Instant> expires = ArgumentCaptor.forClass(Instant.class);
        verify(sanctions).insertMute(anyLong(), anyLong(), expires.capture(), any());
        assertNull(expires.getValue(), "days 为空表示永久禁言");

        service.mute(TARGET, OPERATOR, 0, "");
        verify(sanctions, org.mockito.Mockito.times(2)).insertMute(anyLong(), anyLong(), expires.capture(), any());
        assertNull(expires.getValue(), "days <= 0 同样是永久");
    }

    @Test
    void rejectsSelfMuteAndAbsurdDurations() {
        assertThrows(BusinessException.class, () -> service.mute(OPERATOR, OPERATOR, 1, ""));
        assertThrows(BusinessException.class, () -> service.mute(TARGET, OPERATOR, 99_999, ""));
        assertThrows(BusinessException.class, () -> service.mute(0L, OPERATOR, 1, ""));
        verify(sanctions, never()).insertMute(anyLong(), anyLong(), any(), any());
    }

    @Test
    void unmuteFailsLoudlyWhenNothingIsActive() {
        when(sanctions.revokeActive(TARGET, OPERATOR)).thenReturn(0);
        assertThrows(BusinessException.class, () -> service.unmute(TARGET, OPERATOR));
        verify(notifications, never()).publishSanctionUnmuted(any());

        when(sanctions.findActive(TARGET)).thenReturn(Optional.of(row(null, "刷屏", null)));
        when(sanctions.revokeActive(TARGET, OPERATOR)).thenReturn(1);
        service.unmute(TARGET, OPERATOR);
        verify(notifications).publishSanctionUnmuted(new SanctionUnmutedNotice(TARGET, 1L, "MUTE", "刷屏"));
    }

    @Test
    void findActiveMuteExposesOnlyWhatBusinessDomainsNeed() {
        Instant expiresAt = Instant.now().plus(Duration.ofDays(2));
        when(sanctions.findActive(TARGET)).thenReturn(Optional.of(row(expiresAt, "广告", null)));

        UserSanctionQuery query = service;
        Optional<UserSanctionQuery.ActiveMute> mute = query.findActiveMute(TARGET);
        assertTrue(mute.isPresent());
        assertEquals(expiresAt, mute.get().expiresAt());
        assertEquals("广告", mute.get().reason());

        // 未登录/非法 id 不查库
        assertTrue(query.findActiveMute(0L).isEmpty());
    }

    @Test
    void historyIsCappedSoOneUserCannotDragTheAdminPageDown() {
        when(sanctions.history(eq(TARGET), anyInt())).thenReturn(List.of());
        service.history(TARGET, 9_999);
        verify(sanctions).history(TARGET, 50);
        service.history(TARGET, 0);
        verify(sanctions).history(TARGET, 1);
    }

    @Test
    void historyNamesWhoIssuedEachMute() {
        when(sanctions.history(TARGET, 20)).thenReturn(List.of(row(null, "刷屏", null)));
        when(accounts.findByIds(Set.of(OPERATOR))).thenReturn(Map.of(OPERATOR,
                new IdentityAccountView(OPERATOR, "patrol", "巡查小马", null, null, "EDITOR", 1, 0L, 1)));

        assertEquals("巡查小马", service.history(TARGET, 20).get(0).issuedByName());

        // 处置人的账号不在了，历史照样能读
        when(accounts.findByIds(Set.of(OPERATOR))).thenReturn(Map.of());
        assertEquals("用户" + OPERATOR, service.history(TARGET, 20).get(0).issuedByName());
    }

    @Test
    void speechGuardExplainsHowLongTheMuteLasts() {
        when(sanctions.findActive(TARGET))
                .thenReturn(Optional.of(row(Instant.now().plus(Duration.ofDays(3)), "刷屏", null)));
        BusinessException failure = assertThrows(BusinessException.class,
                () -> SpeechGuard.requireCanSpeak(service, TARGET));
        assertTrue(failure.getMessage().contains("3 天"), failure.getMessage());
        assertTrue(failure.getMessage().contains("刷屏"), failure.getMessage());

        // 永久禁言给的是申诉引导，而不是一个算不出来的剩余时长
        when(sanctions.findActive(TARGET)).thenReturn(Optional.of(row(null, "", null)));
        assertTrue(assertThrows(BusinessException.class,
                () -> SpeechGuard.requireCanSpeak(service, TARGET)).getMessage().contains("联系管理员"));

        // 没有处置就直接放行
        when(sanctions.findActive(TARGET)).thenReturn(Optional.empty());
        SpeechGuard.requireCanSpeak(service, TARGET);
    }

    private static int anyInt() {
        return org.mockito.ArgumentMatchers.anyInt();
    }
}
