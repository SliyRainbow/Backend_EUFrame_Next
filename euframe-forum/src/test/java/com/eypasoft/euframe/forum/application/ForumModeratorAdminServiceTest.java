package com.eypasoft.euframe.forum.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.forum.application.port.out.ForumAuthorDirectoryPort;
import com.eypasoft.euframe.forum.application.port.out.ForumAuthorDirectoryPort.AuthorSummary;
import com.eypasoft.euframe.forum.application.port.out.ForumBoardPersistencePort;
import com.eypasoft.euframe.forum.application.port.out.ForumBoardPersistencePort.AdminBoardRecord;
import com.eypasoft.euframe.forum.application.port.out.ForumModerationAuditPort;
import com.eypasoft.euframe.forum.application.port.out.ForumModeratorApplicationPort;
import com.eypasoft.euframe.forum.application.port.out.ForumModeratorPersistencePort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 版主任免：目标账号必须存在、版块必须存在、成功才写审计、重复任命幂等。 */
class ForumModeratorAdminServiceTest {

    private static final long BOARD_ID = 5L;
    private static final long USER_ID = 7L;
    private static final long OPERATOR_ID = 1L;

    private ForumModeratorPersistencePort moderators;
    private ForumBoardPersistencePort boards;
    private ForumAuthorDirectoryPort people;
    private ForumModerationAuditPort audit;
    private ForumModeratorAdminService service;

    @BeforeEach
    void setUp() {
        moderators = mock(ForumModeratorPersistencePort.class);
        boards = mock(ForumBoardPersistencePort.class);
        people = mock(ForumAuthorDirectoryPort.class);
        audit = mock(ForumModerationAuditPort.class);
        when(boards.findAnyById(BOARD_ID)).thenReturn(Optional.of(
                new AdminBoardRecord(BOARD_ID, "water", "聊天灌水", "", "", 0, "ACTIVE", null, "", "", "PUBLIC", "SIGNIN", 0, 0, 0, Instant.EPOCH)));
        service = new ForumModeratorAdminService(moderators, boards, people, audit,
                mock(ForumModeratorApplicationPort.class));
    }

    @Test
    void grantWritesAudit() {
        when(people.findByIds(any())).thenReturn(Map.of(USER_ID, new AuthorSummary(USER_ID, "小马", "a.png")));
        when(moderators.grant(BOARD_ID, USER_ID, OPERATOR_ID)).thenReturn(true);

        assertTrue(service.grant(BOARD_ID, USER_ID, OPERATOR_ID));

        verify(audit).append("BOARD", BOARD_ID, OPERATOR_ID, "GRANT_MODERATOR", "user=" + USER_ID);
    }

    /** 已是版主时后端幂等返回 false，不该再写一条审计。 */
    @Test
    void repeatedGrantIsIdempotentAndNotAudited() {
        when(people.findByIds(any())).thenReturn(Map.of(USER_ID, new AuthorSummary(USER_ID, "小马", "a.png")));
        when(moderators.grant(BOARD_ID, USER_ID, OPERATOR_ID)).thenReturn(false);

        assertFalse(service.grant(BOARD_ID, USER_ID, OPERATOR_ID));

        verify(audit, never()).append(anyString(), anyLong(), anyLong(), anyString(), anyString());
    }

    @Test
    void grantRejectsUnknownAccount() {
        when(people.findByIds(any())).thenReturn(Map.of());

        assertEquals(404, assertThrows(BusinessException.class,
                () -> service.grant(BOARD_ID, USER_ID, OPERATOR_ID)).getCode());
        verify(moderators, never()).grant(anyLong(), anyLong(), anyLong());
    }

    @Test
    void grantRejectsUnknownBoard() {
        when(boards.findAnyById(404L)).thenReturn(Optional.empty());

        assertEquals(404, assertThrows(BusinessException.class,
                () -> service.grant(404L, USER_ID, OPERATOR_ID)).getCode());
    }

    @Test
    void revokeAuditsOnlyWhenSomethingRemoved() {
        when(moderators.revoke(BOARD_ID, USER_ID)).thenReturn(false);
        assertFalse(service.revoke(BOARD_ID, USER_ID, OPERATOR_ID));
        verify(audit, never()).append(anyString(), anyLong(), anyLong(), anyString(), anyString());

        when(moderators.revoke(BOARD_ID, USER_ID)).thenReturn(true);
        assertTrue(service.revoke(BOARD_ID, USER_ID, OPERATOR_ID));
        verify(audit).append("BOARD", BOARD_ID, OPERATOR_ID, "REVOKE_MODERATOR", "user=" + USER_ID);
    }
}
