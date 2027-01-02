package com.eypasoft.euframe.user.developer.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** 开发者资源名称规范化与长度边界单元测试。 */
class DeveloperNameRulesTest {

    @Test
    void rejectsNullAndBlankNamesWithExactErrorCodeAndMessage() {
        for (String blank : new String[]{null, "", "   ", "\t\r\n", "\u3000  \u3000"}) {
            BusinessException appEx = assertThrows(BusinessException.class,
                    () -> DeveloperNameRules.normalize(blank, "developer.invalid_name", "应用名称"));
            assertEquals(400, appEx.getStatus());
            assertEquals("developer.invalid_name", appEx.getReason().code());
            assertEquals("developer.invalid_name", appEx.getMessageKey());
            assertEquals("应用名称不能为空", appEx.getMessage());

            BusinessException tokenEx = assertThrows(BusinessException.class,
                    () -> DeveloperNameRules.normalize(blank, "developer.invalid_token_name", "令牌名称"));
            assertEquals(400, tokenEx.getStatus());
            assertEquals("developer.invalid_token_name", tokenEx.getReason().code());
            assertEquals("developer.invalid_token_name", tokenEx.getMessageKey());
            assertEquals("令牌名称不能为空", tokenEx.getMessage());
        }
    }

    @Test
    void stripsLeadingAndTrailingWhitespaceIncludingUnicodeSpaces() {
        assertEquals("My OAuth App",
                DeveloperNameRules.normalize("  My OAuth App  ", "developer.invalid_name", "应用名称"));
        assertEquals("CI Deploy Token",
                DeveloperNameRules.normalize("\u3000\tCI Deploy Token\n\u3000", "developer.invalid_token_name", "令牌名称"));
    }

    @Test
    void acceptsExactMaxLengthAfterStripping() {
        String maxLengthName = "a".repeat(DeveloperNameRules.MAX_LENGTH);
        assertEquals(maxLengthName,
                DeveloperNameRules.normalize(maxLengthName, "developer.invalid_name", "应用名称"));
        assertEquals(maxLengthName,
                DeveloperNameRules.normalize("  " + maxLengthName + "\u3000", "developer.invalid_token_name", "令牌名称"));
    }

    @Test
    void rejectsNamesExceedingMaxLengthWithExactErrorCodeAndMessage() {
        String tooLong = "a".repeat(DeveloperNameRules.MAX_LENGTH + 1);

        BusinessException appEx = assertThrows(BusinessException.class,
                () -> DeveloperNameRules.normalize(tooLong, "developer.invalid_name", "应用名称"));
        assertEquals(400, appEx.getStatus());
        assertEquals("developer.invalid_name", appEx.getReason().code());
        assertEquals("developer.invalid_name", appEx.getMessageKey());
        assertEquals("应用名称不能超过 80 个字符", appEx.getMessage());

        BusinessException tokenEx = assertThrows(BusinessException.class,
                () -> DeveloperNameRules.normalize(tooLong, "developer.invalid_token_name", "令牌名称"));
        assertEquals(400, tokenEx.getStatus());
        assertEquals("developer.invalid_token_name", tokenEx.getReason().code());
        assertEquals("developer.invalid_token_name", tokenEx.getMessageKey());
        assertEquals("令牌名称不能超过 80 个字符", tokenEx.getMessage());
    }
}
