package com.eypasoft.euframe.user.identity.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** 共享密码、用户名与邮箱校验策略的边界长度、区间钳制与字符集单元测试。 */
class CredentialPolicyTest {

    @Test
    void passwordPolicyUsesDefaultMinimumWhenUnconfiguredOrNonPositive() {
        assertDoesNotThrow(() -> PasswordPolicy.requireAcceptable("Abcdef12", "alice"));
        assertDoesNotThrow(() -> PasswordPolicy.requireAcceptable("Abcdef12", "alice", 0));
        assertDoesNotThrow(() -> PasswordPolicy.requireAcceptable("Abcdef12", "alice", -5));

        BusinessException tooShortDefault = assertThrows(BusinessException.class,
                () -> PasswordPolicy.requireAcceptable("Abcde12", "alice"));
        assertEquals(400, tooShortDefault.getStatus());
        assertEquals("密码至少 8 位", tooShortDefault.getMessage());

        BusinessException tooShortZero = assertThrows(BusinessException.class,
                () -> PasswordPolicy.requireAcceptable("Abcde12", "alice", 0));
        assertEquals(400, tooShortZero.getStatus());
        assertEquals("密码至少 8 位", tooShortZero.getMessage());
    }

    @Test
    void passwordPolicyClampsConfiguredMinLengthBetweenSixAndThirtyTwo() {
        // 小于 6 钳制到 6
        assertDoesNotThrow(() -> PasswordPolicy.requireAcceptable("Abcd12", "alice", 2));
        BusinessException belowFloor = assertThrows(BusinessException.class,
                () -> PasswordPolicy.requireAcceptable("Abc12", "alice", 2));
        assertEquals(400, belowFloor.getStatus());
        assertEquals("密码至少 6 位", belowFloor.getMessage());

        // 区间内生效
        assertDoesNotThrow(() -> PasswordPolicy.requireAcceptable("Abcdefgh12", "alice", 10));
        BusinessException belowConfigured = assertThrows(BusinessException.class,
                () -> PasswordPolicy.requireAcceptable("Abcdefg12", "alice", 10));
        assertEquals(400, belowConfigured.getStatus());
        assertEquals("密码至少 10 位", belowConfigured.getMessage());

        // 大于 32 钳制到 32
        String len32 = "a".repeat(31) + "1";
        String len31 = "a".repeat(30) + "1";
        assertDoesNotThrow(() -> PasswordPolicy.requireAcceptable(len32, "alice", 50));
        BusinessException belowCeiling = assertThrows(BusinessException.class,
                () -> PasswordPolicy.requireAcceptable(len31, "alice", 50));
        assertEquals(400, belowCeiling.getStatus());
        assertEquals("密码至少 32 位", belowCeiling.getMessage());
    }

    @Test
    void passwordPolicyEnforcesNullAndMaxLengthBoundaries() {
        BusinessException nullPassword = assertThrows(BusinessException.class,
                () -> PasswordPolicy.requireAcceptable(null, "alice", 8));
        assertEquals(400, nullPassword.getStatus());
        assertEquals("密码至少 8 位", nullPassword.getMessage());

        String len64 = "a".repeat(63) + "1";
        String len65 = "a".repeat(64) + "1";
        assertDoesNotThrow(() -> PasswordPolicy.requireAcceptable(len64, "alice", 8));

        BusinessException tooLong = assertThrows(BusinessException.class,
                () -> PasswordPolicy.requireAcceptable(len65, "alice", 8));
        assertEquals(400, tooLong.getStatus());
        assertEquals("密码长度不超过 64 位", tooLong.getMessage());
    }

    @Test
    void passwordPolicyRequiresLettersDigitsAndDisallowsMatchingUsername() {
        BusinessException lettersOnly = assertThrows(BusinessException.class,
                () -> PasswordPolicy.requireAcceptable("OnlyLetters", "alice", 8));
        assertEquals(400, lettersOnly.getStatus());
        assertEquals("密码必须同时包含字母和数字", lettersOnly.getMessage());

        BusinessException digitsOnly = assertThrows(BusinessException.class,
                () -> PasswordPolicy.requireAcceptable("12345678", "alice", 8));
        assertEquals(400, digitsOnly.getStatus());
        assertEquals("密码必须同时包含字母和数字", digitsOnly.getMessage());

        BusinessException symbolsOnly = assertThrows(BusinessException.class,
                () -> PasswordPolicy.requireAcceptable("!@#$%^&*", "alice", 8));
        assertEquals(400, symbolsOnly.getStatus());
        assertEquals("密码必须同时包含字母和数字", symbolsOnly.getMessage());

        BusinessException sameAsUsername = assertThrows(BusinessException.class,
                () -> PasswordPolicy.requireAcceptable("Alice123", "alice123", 8));
        assertEquals(400, sameAsUsername.getStatus());
        assertEquals("密码不能与用户名相同", sameAsUsername.getMessage());

        assertDoesNotThrow(() -> PasswordPolicy.requireAcceptable("Alice123", null, 8));
    }

    @Test
    void usernamePolicyClampsConfiguredMinLengthBetweenThreeAndTwenty() {
        // 小于 3（包含 0、负数）钳制到 3
        assertDoesNotThrow(() -> UsernamePolicy.requireAcceptable("a_1", 0));
        assertDoesNotThrow(() -> UsernamePolicy.requireAcceptable("a-1", -4));
        BusinessException belowFloor = assertThrows(BusinessException.class,
                () -> UsernamePolicy.requireAcceptable("ab", 1));
        assertEquals(400, belowFloor.getStatus());
        assertEquals("用户名仅支持字母、数字、下划线、短横线，长度 3–30", belowFloor.getMessage());

        // 区间内生效
        assertDoesNotThrow(() -> UsernamePolicy.requireAcceptable("user_1", 6));
        BusinessException belowConfigured = assertThrows(BusinessException.class,
                () -> UsernamePolicy.requireAcceptable("user1", 6));
        assertEquals(400, belowConfigured.getStatus());
        assertEquals("用户名仅支持字母、数字、下划线、短横线，长度 6–30", belowConfigured.getMessage());

        // 大于 20 钳制到 20
        assertDoesNotThrow(() -> UsernamePolicy.requireAcceptable("u".repeat(20), 25));
        BusinessException belowCeiling = assertThrows(BusinessException.class,
                () -> UsernamePolicy.requireAcceptable("u".repeat(19), 25));
        assertEquals(400, belowCeiling.getStatus());
        assertEquals("用户名仅支持字母、数字、下划线、短横线，长度 20–30", belowCeiling.getMessage());
    }

    @Test
    void usernamePolicyEnforcesNullMaxLengthAndAllowedCharacters() {
        BusinessException nullUsername = assertThrows(BusinessException.class,
                () -> UsernamePolicy.requireAcceptable(null, 3));
        assertEquals(400, nullUsername.getStatus());
        assertEquals("用户名仅支持字母、数字、下划线、短横线，长度 3–30", nullUsername.getMessage());

        assertDoesNotThrow(() -> UsernamePolicy.requireAcceptable("A_z-09", 3));
        assertDoesNotThrow(() -> UsernamePolicy.requireAcceptable("u".repeat(30), 3));

        BusinessException tooLong = assertThrows(BusinessException.class,
                () -> UsernamePolicy.requireAcceptable("u".repeat(31), 3));
        assertEquals(400, tooLong.getStatus());
        assertEquals("用户名仅支持字母、数字、下划线、短横线，长度 3–30", tooLong.getMessage());

        for (String invalid : new String[]{"user name", "user.name", "user@name", "中文名", "   "}) {
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> UsernamePolicy.requireAcceptable(invalid, 3));
            assertEquals(400, ex.getStatus());
            assertEquals("用户名仅支持字母、数字、下划线、短横线，长度 3–30", ex.getMessage());
        }
    }

    @Test
    void emailPolicyEnforcesNullMaxLengthAndSyntax() {
        BusinessException nullEmail = assertThrows(BusinessException.class,
                () -> EmailPolicy.requireAcceptable(null));
        assertEquals(400, nullEmail.getStatus());
        assertEquals("邮箱格式不正确", nullEmail.getMessage());

        assertDoesNotThrow(() -> EmailPolicy.requireAcceptable("user.name+tag_1-2@sub.example-domain.test"));
        assertDoesNotThrow(() -> EmailPolicy.requireAcceptable("a".repeat(88) + "@example.com"));

        BusinessException tooLong = assertThrows(BusinessException.class,
                () -> EmailPolicy.requireAcceptable("a".repeat(89) + "@example.com"));
        assertEquals(400, tooLong.getStatus());
        assertEquals("邮箱格式不正确", tooLong.getMessage());

        for (String invalid : new String[]{
                "", "   ", "not-an-email", "user@localhost", "@example.com",
                "user@", "user name@example.com", "user@example..com",
                "user@.example.com", "user@example.com."
        }) {
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> EmailPolicy.requireAcceptable(invalid));
            assertEquals(400, ex.getStatus());
            assertEquals("邮箱格式不正确", ex.getMessage());
        }
    }
}
