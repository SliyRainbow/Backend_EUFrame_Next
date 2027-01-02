package com.eypasoft.euframe.moderation.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.moderation.application.port.out.UserSanctionPersistencePort;
import com.eypasoft.euframe.moderation.application.port.out.UserSanctionPersistencePort.Subject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 处罚与申诉管理权限校验的公共守卫单元测试。 */
class SanctionPermissionGuardTest {

    private static final long TARGET = 42L;
    private static final long OPERATOR = 7L;
    private static final String UNAUTHORIZED_MSG = "无权执行测试操作";

    private UserSanctionPersistencePort sanctions;

    @BeforeEach
    void setUp() {
        sanctions = mock(UserSanctionPersistencePort.class);
    }

    @Test
    void allowsActiveEditorAndAdminAgainstRegularUserAndAdminAgainstEditor() {
        when(sanctions.lockSubjects(TARGET, OPERATOR)).thenReturn(Map.of(
                TARGET, new Subject("USER", true),
                OPERATOR, new Subject("EDITOR", true)));
        assertDoesNotThrow(() -> SanctionPermissionGuard.requireManagementPermission(sanctions, TARGET, OPERATOR, UNAUTHORIZED_MSG));

        when(sanctions.lockSubjects(TARGET, OPERATOR)).thenReturn(Map.of(
                TARGET, new Subject("USER", true),
                OPERATOR, new Subject("ADMIN", true)));
        assertDoesNotThrow(() -> SanctionPermissionGuard.requireManagementPermission(sanctions, TARGET, OPERATOR, UNAUTHORIZED_MSG));

        when(sanctions.lockSubjects(TARGET, OPERATOR)).thenReturn(Map.of(
                TARGET, new Subject("EDITOR", true),
                OPERATOR, new Subject("ADMIN", true)));
        assertDoesNotThrow(() -> SanctionPermissionGuard.requireManagementPermission(sanctions, TARGET, OPERATOR, UNAUTHORIZED_MSG));
    }

    @Test
    void rejectsMissingInactiveOrUnprivilegedActorWithCustomMessage() {
        when(sanctions.lockSubjects(TARGET, OPERATOR)).thenReturn(Map.of(
                TARGET, new Subject("USER", true)));
        BusinessException missingActor = assertThrows(BusinessException.class,
                () -> SanctionPermissionGuard.requireManagementPermission(sanctions, TARGET, OPERATOR, UNAUTHORIZED_MSG));
        assertEquals(403, missingActor.getStatus());
        assertEquals(UNAUTHORIZED_MSG, missingActor.getMessage());

        when(sanctions.lockSubjects(TARGET, OPERATOR)).thenReturn(Map.of(
                TARGET, new Subject("USER", true),
                OPERATOR, new Subject("ADMIN", false)));
        BusinessException inactiveActor = assertThrows(BusinessException.class,
                () -> SanctionPermissionGuard.requireManagementPermission(sanctions, TARGET, OPERATOR, UNAUTHORIZED_MSG));
        assertEquals(403, inactiveActor.getStatus());
        assertEquals(UNAUTHORIZED_MSG, inactiveActor.getMessage());

        when(sanctions.lockSubjects(TARGET, OPERATOR)).thenReturn(Map.of(
                TARGET, new Subject("USER", true),
                OPERATOR, new Subject("USER", true)));
        BusinessException regularUserActor = assertThrows(BusinessException.class,
                () -> SanctionPermissionGuard.requireManagementPermission(sanctions, TARGET, OPERATOR, UNAUTHORIZED_MSG));
        assertEquals(403, regularUserActor.getStatus());
        assertEquals(UNAUTHORIZED_MSG, regularUserActor.getMessage());

        when(sanctions.lockSubjects(TARGET, OPERATOR)).thenReturn(Map.of(
                TARGET, new Subject("USER", true),
                OPERATOR, new Subject(null, true)));
        BusinessException nullRoleActor = assertThrows(BusinessException.class,
                () -> SanctionPermissionGuard.requireManagementPermission(sanctions, TARGET, OPERATOR, UNAUTHORIZED_MSG));
        assertEquals(403, nullRoleActor.getStatus());
        assertEquals(UNAUTHORIZED_MSG, nullRoleActor.getMessage());
    }

    @Test
    void rejectsMissingTargetWithNotFound() {
        when(sanctions.lockSubjects(TARGET, OPERATOR)).thenReturn(Map.of(
                OPERATOR, new Subject("ADMIN", true)));
        BusinessException missingTarget = assertThrows(BusinessException.class,
                () -> SanctionPermissionGuard.requireManagementPermission(sanctions, TARGET, OPERATOR, UNAUTHORIZED_MSG));
        assertEquals(404, missingTarget.getStatus());
        assertEquals("用户不存在", missingTarget.getMessage());
    }

    @Test
    void protectsAdminsFromEveryoneAndEditorsFromOtherEditors() {
        when(sanctions.lockSubjects(TARGET, OPERATOR)).thenReturn(Map.of(
                TARGET, new Subject("ADMIN", true),
                OPERATOR, new Subject("ADMIN", true)));
        BusinessException adminVsAdmin = assertThrows(BusinessException.class,
                () -> SanctionPermissionGuard.requireManagementPermission(sanctions, TARGET, OPERATOR, UNAUTHORIZED_MSG));
        assertEquals(403, adminVsAdmin.getStatus());
        assertEquals("不能处置受保护的管理账号", adminVsAdmin.getMessage());

        when(sanctions.lockSubjects(TARGET, OPERATOR)).thenReturn(Map.of(
                TARGET, new Subject("ADMIN", true),
                OPERATOR, new Subject("EDITOR", true)));
        BusinessException editorVsAdmin = assertThrows(BusinessException.class,
                () -> SanctionPermissionGuard.requireManagementPermission(sanctions, TARGET, OPERATOR, UNAUTHORIZED_MSG));
        assertEquals(403, editorVsAdmin.getStatus());
        assertEquals("不能处置受保护的管理账号", editorVsAdmin.getMessage());

        when(sanctions.lockSubjects(TARGET, OPERATOR)).thenReturn(Map.of(
                TARGET, new Subject("EDITOR", true),
                OPERATOR, new Subject("EDITOR", true)));
        BusinessException editorVsEditor = assertThrows(BusinessException.class,
                () -> SanctionPermissionGuard.requireManagementPermission(sanctions, TARGET, OPERATOR, UNAUTHORIZED_MSG));
        assertEquals(403, editorVsEditor.getStatus());
        assertEquals("不能处置受保护的管理账号", editorVsEditor.getMessage());
    }
}
