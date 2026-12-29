package com.eypasoft.euframe.user.identity.application;

import com.eypasoft.euframe.common.exception.FailureReason;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.ScheduledTaskRunner;
import com.eypasoft.euframe.user.identity.domain.RefreshSession;
import com.eypasoft.euframe.user.identity.domain.SessionChannel;
import com.eypasoft.euframe.user.identity.application.port.out.RefreshSessionPersistencePort;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * B6 刷新会话生命周期语义测试：签发形态、一次性轮换、重用检测撤销 family、
 * verifier 不匹配的盗用响应、版本前进后的刷新终止。
 */
class RefreshSessionServiceTest {

    private static RefreshSessionService service(RefreshSessionPersistencePort sessions) {
        return service(sessions, 2L);
    }

    private static RefreshSessionService service(RefreshSessionPersistencePort sessions, long version) {
        var users = mock(com.eypasoft.euframe.user.identity.application.port.out.IdentityAccountPersistencePort.class);
        var user = new com.eypasoft.euframe.user.identity.domain.IdentityAccount();
        user.setId(42L);
        user.setStatus(1);
        user.setTokenVersion(version);
        when(sessions.findOwnerIdBySelector(any())).thenReturn(Optional.of(42L));
        when(users.lockById(42L)).thenReturn(Optional.of(user));
        return new RefreshSessionService(sessions, users, mock(ScheduledTaskRunner.class), 30);
    }

    private static RefreshSession openRow(String selector, String verifierHash, long userId, long familyId) {
        RefreshSession row = new RefreshSession();
        row.setId(familyId);
        row.setUserId(userId);
        row.setFamilyId(familyId);
        row.setRefreshSelector(selector);
        row.setRefreshVerifierHash(verifierHash);
        row.setTokenVersion(2L);
        row.setIssuedAt(Instant.now().minus(1, ChronoUnit.MINUTES));
        row.setExpiresAt(Instant.now().plus(29, ChronoUnit.DAYS));
        return row;
    }

    @Test
    void openSessionIssuesSelectorDotVerifierAndPersistsHashOnly() {
        RefreshSessionPersistencePort sessions = mock(RefreshSessionPersistencePort.class);
        when(sessions.nextFamilyId()).thenReturn(76L);
        when(sessions.save(any(RefreshSession.class))).thenAnswer(invocation -> {
            RefreshSession row = invocation.getArgument(0);
            row.setId(77L);
            return row;
        });

        RefreshSessionService.IssuedSession issued = service(sessions).openSession(42L, 2L);

        String token = issued.cookieValue();
        int dot = token.indexOf('.');
        assertTrue(dot > 0 && dot < token.length() - 1, "cookie must be selector.verifier");
        assertEquals(43, token.substring(0, dot).length(), "selector is 32-byte base64url");
        // 落库的是 SHA-256(verifier)，不是明文；family_id 在插入前已定且独立于行 id。
        verify(sessions).save(org.mockito.ArgumentMatchers.argThat(row ->
                row.getRefreshVerifierHash().matches("[0-9a-f]{64}")
                        && !token.contains(row.getRefreshVerifierHash())
                        && Long.valueOf(76L).equals(row.getFamilyId())));
        assertEquals(77L, issued.sessionId());
    }

    @Test
    void rotateIssuesReplacementAndMarksOldRowRotated() {
        RefreshSession oldRow = openRow("sel-old", sha256("ver-old"), 42L, 9L);
        RefreshSessionPersistencePort sessions = mock(RefreshSessionPersistencePort.class);
        when(sessions.findBySelectorForUpdate("sel-old")).thenReturn(Optional.of(oldRow));
        when(sessions.save(any(RefreshSession.class))).thenAnswer(invocation -> {
            RefreshSession row = invocation.getArgument(0);
            if (row.getId() == null) row.setId(100L);
            return row;
        });

        RefreshSessionService.RotatedSession rotated = service(sessions).rotate("sel-old.ver-old");

        assertEquals(42L, rotated.userId());
        assertEquals(2L, rotated.tokenVersion());
        assertNotEquals("sel-old", rotated.next().selector());
        assertNotNull(rotated.next().verifier());
        assertEquals(9L, oldRow.getFamilyId(), "rotation stays inside the login family");
        assertEquals(100L, oldRow.getReplacedById());
        assertTrue(oldRow.getRotatedAt() != null, "old row must be marked rotated");
        verify(sessions, never()).nextFamilyId(); // 轮换不开新族，继承旧 family
    }

    @Test
    void reusedRotatedTokenRevokesWholeFamily() {
        RefreshSession stolenRow = openRow("sel-old", sha256("ver-old"), 42L, 9L);
        stolenRow.setRotatedAt(Instant.now().minusSeconds(5));
        stolenRow.setReplacedById(100L);
        RefreshSessionPersistencePort sessions = mock(RefreshSessionPersistencePort.class);
        when(sessions.findBySelectorForUpdate("sel-old")).thenReturn(Optional.of(stolenRow));

        BusinessException error = assertThrows(BusinessException.class,
                () -> service(sessions).rotate("sel-old.ver-old"));

        assertEquals(FailureReason.REFRESH_REJECTED, error.getReason());
        verify(sessions).revokeFamily(eq(42L), eq(9L), any(Instant.class));
    }

    @Test
    void verifierMismatchIsTreatedAsTheftAndRevokesFamily() {
        RefreshSession row = openRow("sel", sha256("legit-verifier"), 42L, 9L);
        RefreshSessionPersistencePort sessions = mock(RefreshSessionPersistencePort.class);
        when(sessions.findBySelectorForUpdate("sel")).thenReturn(Optional.of(row));

        BusinessException error = assertThrows(BusinessException.class,
                () -> service(sessions).rotate("sel.forged-verifier"));

        assertEquals(FailureReason.REFRESH_REJECTED, error.getReason());
        verify(sessions).revokeFamily(eq(42L), eq(9L), any(Instant.class));
    }

    @Test
    void rotatedAwayTokenVersionBlocksRefreshAfterCredentialChange() {
        RefreshSession row = openRow("sel", sha256("ver"), 42L, 9L);
        RefreshSessionPersistencePort sessions = mock(RefreshSessionPersistencePort.class);
        when(sessions.findBySelectorForUpdate("sel")).thenReturn(Optional.of(row));

        // 用户改密后 token_version 从 2 前进到 3，旧会话的刷新资格终止。
        BusinessException error = assertThrows(BusinessException.class,
                () -> service(sessions, 3L).rotate("sel.ver"));

        assertEquals(FailureReason.REFRESH_REJECTED, error.getReason());
        verify(sessions, never()).revokeFamily(anyLong(), anyLong(), any(Instant.class));
    }

    @Test
    void expiredSessionCannotRotate() {
        RefreshSession row = openRow("sel", sha256("ver"), 42L, 9L);
        row.setExpiresAt(Instant.now().minusSeconds(1));
        RefreshSessionPersistencePort sessions = mock(RefreshSessionPersistencePort.class);
        when(sessions.findBySelectorForUpdate("sel")).thenReturn(Optional.of(row));

        BusinessException error = assertThrows(BusinessException.class,
                () -> service(sessions).rotate("sel.ver"));

        assertEquals(FailureReason.REFRESH_REJECTED, error.getReason());
    }

    @Test
    void malformedTokenIsRejectedWithoutDatabaseAccess() {
        RefreshSessionPersistencePort sessions = mock(RefreshSessionPersistencePort.class);

        for (String bad : new String[]{"", "nodot", ".leading", "trailing.", null}) {
            BusinessException error = assertThrows(BusinessException.class,
                    () -> service(sessions).rotate(bad));
            assertEquals(FailureReason.REFRESH_REJECTED, error.getReason());
        }
        verify(sessions, never()).findBySelectorForUpdate(any());
    }

    @Test
    void listActiveSessionsMarksCurrentFamilyEvenAfterRotation() {
        RefreshSession currentHead = openRow("sel-1", sha256("ver-1"), 42L, 9L);
        currentHead.setId(101L);
        currentHead.setClientChannel(SessionChannel.WEB);
        RefreshSession rotatedCaller = openRow("sel-0", sha256("ver-0"), 42L, 9L);
        rotatedCaller.setId(100L);
        rotatedCaller.setRotatedAt(Instant.now().minusSeconds(10));
        RefreshSession mobile = openRow("sel-2", sha256("ver-2"), 42L, 12L);
        mobile.setId(200L);
        mobile.setClientChannel(SessionChannel.NATIVE);

        RefreshSessionPersistencePort sessions = mock(RefreshSessionPersistencePort.class);
        when(sessions.findById(100L)).thenReturn(Optional.of(rotatedCaller));
        when(sessions.findActiveInteractiveSessions(eq(42L), any(Instant.class)))
                .thenReturn(List.of(currentHead, mobile));

        var listed = service(sessions).listActiveSessions(42L, 100L);

        assertEquals(2, listed.size());
        assertEquals(101L, listed.get(0).id());
        assertEquals(9L, listed.get(0).familyId());
        assertEquals(SessionChannel.WEB, listed.get(0).clientChannel());
        assertTrue(listed.get(0).current());
        assertEquals(200L, listed.get(1).id());
        assertEquals(12L, listed.get(1).familyId());
        assertEquals(SessionChannel.NATIVE, listed.get(1).clientChannel());
        assertFalse(listed.get(1).current());
    }

    @Test
    void revokeUserSessionRevokesOwnedInteractiveFamilyAndRejectsForeignOrPatSessions() {
        RefreshSession owned = openRow("sel-1", sha256("ver-1"), 42L, 9L);
        owned.setId(101L);
        RefreshSession foreign = openRow("sel-2", sha256("ver-2"), 99L, 15L);
        foreign.setId(202L);
        RefreshSession pat = openRow("sel-3", sha256("ver-3"), 42L, 16L);
        pat.setId(303L);

        RefreshSessionPersistencePort sessions = mock(RefreshSessionPersistencePort.class);
        when(sessions.findById(101L)).thenReturn(Optional.of(owned));
        when(sessions.findById(202L)).thenReturn(Optional.of(foreign));
        when(sessions.findById(303L)).thenReturn(Optional.of(pat));
        when(sessions.isPersonalAccessTokenSession(101L)).thenReturn(false);
        when(sessions.isPersonalAccessTokenSession(303L)).thenReturn(true);

        var svc = service(sessions);
        svc.revokeUserSession(42L, 101L);
        verify(sessions).revokeFamily(eq(42L), eq(9L), any(Instant.class));

        BusinessException foreignErr = assertThrows(BusinessException.class, () -> svc.revokeUserSession(42L, 202L));
        assertEquals(404, foreignErr.getStatus());

        BusinessException patErr = assertThrows(BusinessException.class, () -> svc.revokeUserSession(42L, 303L));
        assertEquals(404, patErr.getStatus());

        BusinessException missingErr = assertThrows(BusinessException.class, () -> svc.revokeUserSession(42L, 999L));
        assertEquals(404, missingErr.getStatus());
    }

    @Test
    void revokeOtherSessionsPreservesCurrentSessionFamily() {
        RefreshSession current = openRow("sel-1", sha256("ver-1"), 42L, 9L);
        current.setId(101L);
        RefreshSessionPersistencePort sessions = mock(RefreshSessionPersistencePort.class);
        when(sessions.findById(101L)).thenReturn(Optional.of(current));

        service(sessions).revokeOtherSessions(42L, 101L);

        verify(sessions).revokeOtherInteractiveSessions(eq(42L), eq(9L), any(Instant.class));
    }

    private static void assertNotNull(Object value) {
        assertTrue(value != null);
    }

    private static String sha256(String value) {
        try {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
            return java.util.HexFormat.of()
                    .formatHex(digest.digest(value.getBytes(java.nio.charset.StandardCharsets.US_ASCII)));
        } catch (java.security.NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
