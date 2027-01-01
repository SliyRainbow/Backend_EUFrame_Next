package com.eypasoft.euframe.common.security;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.exception.FailureReason;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AuthenticatedPrincipalsTest {

    private record StubUser(Long id) implements AuthenticatedUser {
        @Override
        public Long getId() {
            return id;
        }

        @Override
        public String getUsername() {
            return "user-" + id;
        }

        @Override
        public String getNickname() {
            return "User " + id;
        }
    }

    private record StubAccount(Long id) implements AuthenticatedAccount {
        @Override
        public Long getId() {
            return id;
        }

        @Override
        public String getUsername() {
            return "account-" + id;
        }

        @Override
        public String getNickname() {
            return "Account " + id;
        }

        @Override
        public String getRole() {
            return "USER";
        }

        @Override
        public Integer getStatus() {
            return 1;
        }

        @Override
        public Long getTokenVersion() {
            return 1L;
        }
    }

    @Test
    void requireUserIdAcceptsValidAndNonPositiveIdsForNullOnlyChecks() {
        assertEquals(42L, AuthenticatedPrincipals.requireUserId(new StubUser(42L), "请先登录"));
        assertEquals(42L, AuthenticatedPrincipals.requireUserId(new StubAccount(42L), "auth.login_required", "请先登录"));
        assertEquals(0L, AuthenticatedPrincipals.requireUserId(new StubUser(0L), "请先登录"));
        assertEquals(-5L, AuthenticatedPrincipals.requireUserId(new StubAccount(-5L), "auth.login_required", "请先登录"));
    }

    @Test
    void requireUserIdRejectsNullPrincipalOrNullIdWithPlainMessage() {
        BusinessException nullPrincipal = assertThrows(BusinessException.class,
                () -> AuthenticatedPrincipals.requireUserId(null, "请先登录"));
        assertPlainUnauthorized(nullPrincipal, "请先登录");

        BusinessException nullId = assertThrows(BusinessException.class,
                () -> AuthenticatedPrincipals.requireUserId(new StubUser(null), "未登录"));
        assertPlainUnauthorized(nullId, "未登录");
    }

    @Test
    void requireUserIdRejectsNullPrincipalOrNullIdWithMessageKey() {
        BusinessException nullPrincipal = assertThrows(BusinessException.class,
                () -> AuthenticatedPrincipals.requireUserId(null, "commerce.order.login_required", "请先登录"));
        assertKeyedUnauthorized(nullPrincipal, "commerce.order.login_required", "请先登录");

        BusinessException nullId = assertThrows(BusinessException.class,
                () -> AuthenticatedPrincipals.requireUserId(new StubAccount(null), "theme.login_required", "请先登录"));
        assertKeyedUnauthorized(nullId, "theme.login_required", "请先登录");
    }

    @Test
    void requirePositiveUserIdAcceptsPositiveIdsAndRejectsNullZeroOrNegativeIds() {
        assertEquals(7L, AuthenticatedPrincipals.requirePositiveUserId(new StubUser(7L), "请先登录"));
        assertEquals(9L, AuthenticatedPrincipals.requirePositiveUserId(new StubAccount(9L), "api.authentication_required", "未登录"));

        assertPlainUnauthorized(
                assertThrows(BusinessException.class, () -> AuthenticatedPrincipals.requirePositiveUserId(null, "请先登录")),
                "请先登录");
        assertPlainUnauthorized(
                assertThrows(BusinessException.class, () -> AuthenticatedPrincipals.requirePositiveUserId(new StubUser(null), "请先登录")),
                "请先登录");
        assertPlainUnauthorized(
                assertThrows(BusinessException.class, () -> AuthenticatedPrincipals.requirePositiveUserId(new StubUser(0L), "authentication required")),
                "authentication required");
        assertPlainUnauthorized(
                assertThrows(BusinessException.class, () -> AuthenticatedPrincipals.requirePositiveUserId(new StubUser(-1L), "请先登录")),
                "请先登录");

        assertKeyedUnauthorized(
                assertThrows(BusinessException.class,
                        () -> AuthenticatedPrincipals.requirePositiveUserId(new StubUser(0L), "api.authentication_required", "未登录")),
                "api.authentication_required", "未登录");
        assertKeyedUnauthorized(
                assertThrows(BusinessException.class,
                        () -> AuthenticatedPrincipals.requirePositiveUserId(new StubAccount(-3L), "api.authentication_required", "未登录")),
                "api.authentication_required", "未登录");
    }

    @Test
    void requireUserAndRequirePositiveUserReturnValidatedPrincipal() {
        AuthenticatedUser valid = new StubUser(15L);
        assertSame(valid, AuthenticatedPrincipals.requireUser(valid, "请先登录"));
        assertSame(valid, AuthenticatedPrincipals.requireUser(valid, "auth.login_required", "请先登录"));
        assertSame(valid, AuthenticatedPrincipals.requirePositiveUser(valid, "请先登录"));
        assertSame(valid, AuthenticatedPrincipals.requirePositiveUser(valid, "auth.login_required", "请先登录"));

        AuthenticatedUser zeroId = new StubUser(0L);
        assertSame(zeroId, AuthenticatedPrincipals.requireUser(zeroId, "请先登录"));

        assertPlainUnauthorized(
                assertThrows(BusinessException.class, () -> AuthenticatedPrincipals.requireUser(null, "请先登录")),
                "请先登录");
        assertKeyedUnauthorized(
                assertThrows(BusinessException.class, () -> AuthenticatedPrincipals.requireUser(new StubUser(null), "auth.login_required", "请先登录")),
                "auth.login_required", "请先登录");
        assertPlainUnauthorized(
                assertThrows(BusinessException.class, () -> AuthenticatedPrincipals.requirePositiveUser(zeroId, "请先登录")),
                "请先登录");
        assertKeyedUnauthorized(
                assertThrows(BusinessException.class,
                        () -> AuthenticatedPrincipals.requirePositiveUser(new StubUser(-2L), "auth.login_required", "请先登录")),
                "auth.login_required", "请先登录");
    }

    @Test
    void requireAccountAndRequirePositiveAccountReturnValidatedAccount() {
        AuthenticatedAccount valid = new StubAccount(21L);
        assertSame(valid, AuthenticatedPrincipals.requireAccount(valid, "请先登录"));
        assertSame(valid, AuthenticatedPrincipals.requireAccount(valid, "auth.login_required", "请先登录"));
        assertSame(valid, AuthenticatedPrincipals.requirePositiveAccount(valid, "请先登录"));
        assertSame(valid, AuthenticatedPrincipals.requirePositiveAccount(valid, "auth.login_required", "请先登录"));

        AuthenticatedAccount zeroId = new StubAccount(0L);
        assertSame(zeroId, AuthenticatedPrincipals.requireAccount(zeroId, "请先登录"));

        assertPlainUnauthorized(
                assertThrows(BusinessException.class, () -> AuthenticatedPrincipals.requireAccount(null, "未登录")),
                "未登录");
        assertKeyedUnauthorized(
                assertThrows(BusinessException.class,
                        () -> AuthenticatedPrincipals.requireAccount(new StubAccount(null), "auth.login_required", "请先登录")),
                "auth.login_required", "请先登录");
        assertPlainUnauthorized(
                assertThrows(BusinessException.class, () -> AuthenticatedPrincipals.requirePositiveAccount(zeroId, "请先登录")),
                "请先登录");
        assertKeyedUnauthorized(
                assertThrows(BusinessException.class,
                        () -> AuthenticatedPrincipals.requirePositiveAccount(new StubAccount(-1L), "auth.login_required", "请先登录")),
                "auth.login_required", "请先登录");
    }

    @Test
    void requireActorIdPrimitiveAcceptsPositiveAndRejectsZeroOrNegative() {
        assertEquals(1L, AuthenticatedPrincipals.requireActorId(1L));
        assertEquals(42L, AuthenticatedPrincipals.requireActorId(42L));

        assertPlainUnauthorized(
                assertThrows(BusinessException.class, () -> AuthenticatedPrincipals.requireActorId(0L)),
                "请先登录");
        assertPlainUnauthorized(
                assertThrows(BusinessException.class, () -> AuthenticatedPrincipals.requireActorId(-1L)),
                "请先登录");
        assertPlainUnauthorized(
                assertThrows(BusinessException.class, () -> AuthenticatedPrincipals.requireActorId(Long.MIN_VALUE)),
                "请先登录");
    }

    @Test
    void requireActorIdKeyedAcceptsPositiveAndRejectsNullZeroOrNegative() {
        assertEquals(1L, AuthenticatedPrincipals.requireActorId(1L, "api.authentication_required", "请先登录"));
        assertEquals(99L, AuthenticatedPrincipals.requireActorId(99L, "api.authentication_required", "请先登录"));

        assertKeyedUnauthorized(
                assertThrows(BusinessException.class,
                        () -> AuthenticatedPrincipals.requireActorId(null, "api.authentication_required", "请先登录")),
                "api.authentication_required", "请先登录");
        assertKeyedUnauthorized(
                assertThrows(BusinessException.class,
                        () -> AuthenticatedPrincipals.requireActorId(0L, "api.authentication_required", "请先登录")),
                "api.authentication_required", "请先登录");
        assertKeyedUnauthorized(
                assertThrows(BusinessException.class,
                        () -> AuthenticatedPrincipals.requireActorId(-7L, "api.authentication_required", "请先登录")),
                "api.authentication_required", "请先登录");
    }

    private static void assertPlainUnauthorized(BusinessException ex, String expectedMessage) {
        assertEquals(401, ex.getStatus());
        assertEquals(FailureReason.forStatus(401), ex.getReason());
        assertNull(ex.getMessageKey());
        assertEquals(expectedMessage, ex.getMessage());
    }

    private static void assertKeyedUnauthorized(BusinessException ex, String expectedKey, String expectedMessage) {
        assertEquals(401, ex.getStatus());
        assertEquals(new FailureReason(401, expectedKey), ex.getReason());
        assertEquals(expectedKey, ex.getMessageKey());
        assertEquals(expectedMessage, ex.getMessage());
    }
}
