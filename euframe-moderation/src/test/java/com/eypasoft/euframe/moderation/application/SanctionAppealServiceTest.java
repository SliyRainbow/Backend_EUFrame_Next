package com.eypasoft.euframe.moderation.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.moderation.application.port.in.ManageSanctionAppealsUseCase.Decision;
import com.eypasoft.euframe.moderation.application.port.out.ModerationNotificationPort;
import com.eypasoft.euframe.moderation.application.port.out.ModerationNotificationPort.AppealHandledNotice;
import com.eypasoft.euframe.moderation.application.port.out.SanctionAppealPersistencePort;
import com.eypasoft.euframe.moderation.application.port.out.SanctionAppealPersistencePort.AppealRow;
import com.eypasoft.euframe.moderation.application.port.out.UserSanctionPersistencePort;
import com.eypasoft.euframe.moderation.application.port.out.UserSanctionPersistencePort.SanctionRow;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 用户处罚历史、申诉提交授权与管理端申诉审核单元测试。 */
class SanctionAppealServiceTest {

    private static final long USER = 42L;
    private static final long OTHER_USER = 43L;
    private static final long OPERATOR = 7L;
    private static final long SANCTION_ID = 100L;
    private static final long APPEAL_ID = 200L;

    private UserSanctionPersistencePort sanctions;
    private SanctionAppealPersistencePort appeals;
    private IdentityAccountDirectory accounts;
    private ModerationNotificationPort notifications;
    private SanctionAppealService service;

    @BeforeEach
    void setUp() {
        sanctions = mock(UserSanctionPersistencePort.class);
        appeals = mock(SanctionAppealPersistencePort.class);
        accounts = mock(IdentityAccountDirectory.class);
        notifications = mock(ModerationNotificationPort.class);
        service = new SanctionAppealService(sanctions, appeals, accounts, notifications);

        when(accounts.findByIds(any())).thenReturn(Map.of());
        when(sanctions.lockSubjects(USER, OPERATOR)).thenReturn(Map.of(
                USER, new UserSanctionPersistencePort.Subject("USER", true),
                OPERATOR, new UserSanctionPersistencePort.Subject("EDITOR", true)));
    }

    private static SanctionRow sanctionRow(long id, long userId, boolean active) {
        Instant now = Instant.now();
        return new SanctionRow(id, userId, "MUTE", "刷屏", OPERATOR, now,
                now.plus(Duration.ofDays(3)), active ? null : now, active);
    }

    private static AppealRow appealRow(long id, long sanctionId, long userId, String status, Long reviewedBy, String reviewNote) {
        Instant now = Instant.now();
        return new AppealRow(id, sanctionId, userId, "误判，请求复核", status,
                reviewedBy, reviewNote == null ? "" : reviewNote, reviewedBy == null ? null : now, now);
    }

    @Test
    void listMySanctionsAttachesLatestAppealStatusWithoutModeratorIdentity() {
        SanctionRow s1 = sanctionRow(100L, USER, true);
        SanctionRow s2 = sanctionRow(101L, USER, false);
        when(sanctions.history(USER, 50)).thenReturn(List.of(s1, s2));
        when(appeals.findLatestBySanctionIds(Set.of(100L, 101L))).thenReturn(
                Map.of(100L, appealRow(200L, 100L, USER, "PENDING", null, "")));

        var items = service.listMySanctions(USER, 50);

        assertEquals(2, items.size());
        assertEquals("PENDING", items.get(0).latestAppealStatus());
        assertNotNull(items.get(0).latestAppeal());
        assertEquals(200L, items.get(0).latestAppeal().id());
        assertNull(items.get(1).latestAppealStatus());
        assertNull(items.get(1).latestAppeal());
    }

    @Test
    void submitAppealAllowsOwnerAndRejectsForeignOrDuplicateAppeals() {
        when(sanctions.findById(SANCTION_ID)).thenReturn(Optional.of(sanctionRow(SANCTION_ID, USER, true)));
        when(appeals.insertPending(SANCTION_ID, USER, "请重新核查")).thenReturn(
                Optional.of(appealRow(APPEAL_ID, SANCTION_ID, USER, "PENDING", null, "")));

        var created = service.submitAppeal(USER, SANCTION_ID, "  请重新核查  ");
        assertEquals(APPEAL_ID, created.id());
        assertEquals("PENDING", created.status());

        // 他人不可申诉
        BusinessException forbidden = assertThrows(BusinessException.class,
                () -> service.submitAppeal(OTHER_USER, SANCTION_ID, "帮别人申诉"));
        assertEquals(403, forbidden.getStatus());

        // 重复待审申诉被拒绝
        when(appeals.insertPending(SANCTION_ID, USER, "再申诉")).thenReturn(Optional.empty());
        BusinessException duplicate = assertThrows(BusinessException.class,
                () -> service.submitAppeal(USER, SANCTION_ID, "再申诉"));
        assertEquals(409, duplicate.getStatus());

        // 不存在的处罚返回 404
        when(sanctions.findById(999L)).thenReturn(Optional.empty());
        BusinessException notFound = assertThrows(BusinessException.class,
                () -> service.submitAppeal(USER, 999L, "理由"));
        assertEquals(404, notFound.getStatus());
    }

    @Test
    void handleAppealApprovedWithLiftRevokesSanctionAndNotifiesUser() {
        AppealRow pending = appealRow(APPEAL_ID, SANCTION_ID, USER, "PENDING", null, "");
        AppealRow approved = appealRow(APPEAL_ID, SANCTION_ID, USER, "APPROVED", OPERATOR, "核实为误判");
        when(appeals.findById(APPEAL_ID)).thenReturn(Optional.of(pending));
        when(appeals.markHandled(APPEAL_ID, "APPROVED", "核实为误判", OPERATOR)).thenReturn(Optional.of(approved));
        when(sanctions.revokeByIdIfActive(SANCTION_ID, OPERATOR)).thenReturn(1);
        when(sanctions.findByIds(Set.of(SANCTION_ID))).thenReturn(Map.of(SANCTION_ID, sanctionRow(SANCTION_ID, USER, false)));
        when(accounts.findByIds(Set.of(USER, OPERATOR))).thenReturn(Map.of(
                USER, new IdentityAccountView(USER, "u42", "普通用户", null, null, "USER", 1, 0L, 1),
                OPERATOR, new IdentityAccountView(OPERATOR, "ed7", "巡查员", null, null, "EDITOR", 1, 0L, 1)));

        var result = service.handleAppeal(APPEAL_ID, Decision.APPROVED, "核实为误判", true, OPERATOR);

        assertEquals("APPROVED", result.status());
        assertEquals("巡查员", result.reviewedByName());
        assertFalse(result.sanctionActive());
        verify(sanctions).revokeByIdIfActive(SANCTION_ID, OPERATOR);
        verify(notifications).publishAppealHandled(new AppealHandledNotice(
                USER, APPEAL_ID, SANCTION_ID, "APPROVED", "核实为误判", true));
    }

    @Test
    void handleAppealRejectedDoesNotLiftSanctionAndNotifiesUser() {
        AppealRow pending = appealRow(APPEAL_ID, SANCTION_ID, USER, "PENDING", null, "");
        AppealRow rejected = appealRow(APPEAL_ID, SANCTION_ID, USER, "REJECTED", OPERATOR, "证据确凿");
        when(appeals.findById(APPEAL_ID)).thenReturn(Optional.of(pending));
        when(appeals.markHandled(APPEAL_ID, "REJECTED", "证据确凿", OPERATOR)).thenReturn(Optional.of(rejected));
        when(sanctions.findByIds(Set.of(SANCTION_ID))).thenReturn(Map.of(SANCTION_ID, sanctionRow(SANCTION_ID, USER, true)));

        var result = service.handleAppeal(APPEAL_ID, Decision.REJECTED, "证据确凿", true, OPERATOR);

        assertEquals("REJECTED", result.status());
        assertTrue(result.sanctionActive());
        verify(sanctions, never()).revokeByIdIfActive(anyLong(), anyLong());
        verify(notifications).publishAppealHandled(new AppealHandledNotice(
                USER, APPEAL_ID, SANCTION_ID, "REJECTED", "证据确凿", false));
    }

    @Test
    void handleAppealRejectsAlreadyHandledAppeal() {
        when(appeals.findById(APPEAL_ID)).thenReturn(
                Optional.of(appealRow(APPEAL_ID, SANCTION_ID, USER, "APPROVED", OPERATOR, "已处理")));

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.handleAppeal(APPEAL_ID, Decision.REJECTED, "改判", false, OPERATOR));
        assertEquals(400, error.getStatus());
        verify(appeals, never()).markHandled(anyLong(), anyString(), anyString(), anyLong());
        verify(notifications, never()).publishAppealHandled(any());
    }

    @Test
    void handleAppealRejectsUnauthorizedOperatorAndProtectedTargets() {
        when(appeals.findById(APPEAL_ID)).thenReturn(
                Optional.of(appealRow(APPEAL_ID, SANCTION_ID, USER, "PENDING", null, "")));

        when(sanctions.lockSubjects(USER, OPERATOR)).thenReturn(Map.of(
                USER, new UserSanctionPersistencePort.Subject("USER", true),
                OPERATOR, new UserSanctionPersistencePort.Subject("USER", true)));
        BusinessException unauthorized = assertThrows(BusinessException.class,
                () -> service.handleAppeal(APPEAL_ID, Decision.APPROVED, "通过", true, OPERATOR));
        assertEquals(403, unauthorized.getStatus());
        assertEquals("无权审核处罚申诉", unauthorized.getMessage());

        when(sanctions.lockSubjects(USER, OPERATOR)).thenReturn(Map.of(
                USER, new UserSanctionPersistencePort.Subject("EDITOR", true),
                OPERATOR, new UserSanctionPersistencePort.Subject("EDITOR", true)));
        BusinessException protectedTarget = assertThrows(BusinessException.class,
                () -> service.handleAppeal(APPEAL_ID, Decision.APPROVED, "通过", true, OPERATOR));
        assertEquals(403, protectedTarget.getStatus());
        assertEquals("不能处置受保护的管理账号", protectedTarget.getMessage());

        verify(appeals, never()).markHandled(anyLong(), anyString(), anyString(), anyLong());
        verify(notifications, never()).publishAppealHandled(any());
    }
}
