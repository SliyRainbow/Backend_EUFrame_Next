package com.eypasoft.euframe.common.utils;

import com.eypasoft.euframe.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** {@link EnumQueryParams} 单元测试。 */
class EnumQueryParamsTest {

    enum SampleStatus {
        PENDING,
        IN_REVIEW,
        APPROVED
    }

    @Test
    void parseOptionalReturnsNullForNullAndBlank() {
        assertNull(EnumQueryParams.parseOptional(null, SampleStatus.class, "sample.invalid", "状态无效"));
        assertNull(EnumQueryParams.parseOptional("", SampleStatus.class, "sample.invalid", "状态无效"));
        assertNull(EnumQueryParams.parseOptional("   \t\n ", SampleStatus.class, "sample.invalid", "状态无效"));
    }

    @Test
    void parseOptionalTrimsAndMatchesCaseInsensitively() {
        assertEquals(SampleStatus.PENDING,
                EnumQueryParams.parseOptional("PENDING", SampleStatus.class, "sample.invalid", "状态无效"));
        assertEquals(SampleStatus.IN_REVIEW,
                EnumQueryParams.parseOptional("in_review", SampleStatus.class, "sample.invalid", "状态无效"));
        assertEquals(SampleStatus.APPROVED,
                EnumQueryParams.parseOptional("  ApPrOvEd \t", SampleStatus.class, "sample.invalid", "状态无效"));
    }

    @Test
    void parseOptionalThrows400BusinessExceptionOnInvalidValue() {
        BusinessException ex = assertThrows(BusinessException.class,
                () -> EnumQueryParams.parseOptional("unknown", SampleStatus.class, "sample.invalid_status", "状态无效"));
        assertEquals(400, ex.getStatus());
        assertEquals("sample.invalid_status", ex.getMessageKey());
        assertEquals("状态无效", ex.getMessage());
    }

    @Test
    void parseRequiredThrows400BusinessExceptionForNullAndBlank() {
        for (String raw : new String[] {null, "", "   \t\n "}) {
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> EnumQueryParams.parseRequired(raw, SampleStatus.class, "sample.invalid_status", "状态无效"));
            assertEquals(400, ex.getStatus());
            assertEquals("sample.invalid_status", ex.getMessageKey());
            assertEquals("状态无效", ex.getMessage());
        }
    }

    @Test
    void parseRequiredTrimsAndMatchesCaseInsensitively() {
        assertEquals(SampleStatus.PENDING,
                EnumQueryParams.parseRequired("PENDING", SampleStatus.class, "sample.invalid", "状态无效"));
        assertEquals(SampleStatus.IN_REVIEW,
                EnumQueryParams.parseRequired("in_review", SampleStatus.class, "sample.invalid", "状态无效"));
        assertEquals(SampleStatus.APPROVED,
                EnumQueryParams.parseRequired("  approved  ", SampleStatus.class, "sample.invalid", "状态无效"));
    }

    @Test
    void parseRequiredThrows400BusinessExceptionOnInvalidValue() {
        BusinessException ex = assertThrows(BusinessException.class,
                () -> EnumQueryParams.parseRequired("bad_value", SampleStatus.class, "sample.invalid_status", "状态无效"));
        assertEquals(400, ex.getStatus());
        assertEquals("sample.invalid_status", ex.getMessageKey());
        assertEquals("状态无效", ex.getMessage());
    }

    @Test
    void parseOptionalMessageOnlyReturnsNullForNullAndBlank() {
        assertNull(EnumQueryParams.parseOptional(null, SampleStatus.class, "状态无效"));
        assertNull(EnumQueryParams.parseOptional("", SampleStatus.class, "状态无效"));
        assertNull(EnumQueryParams.parseOptional("   \t\n ", SampleStatus.class, "状态无效"));
    }

    @Test
    void parseOptionalMessageOnlyTrimsAndMatchesCaseInsensitively() {
        assertEquals(SampleStatus.PENDING,
                EnumQueryParams.parseOptional("PENDING", SampleStatus.class, "状态无效"));
        assertEquals(SampleStatus.IN_REVIEW,
                EnumQueryParams.parseOptional("in_review", SampleStatus.class, "状态无效"));
        assertEquals(SampleStatus.APPROVED,
                EnumQueryParams.parseOptional("  ApPrOvEd \t", SampleStatus.class, "状态无效"));
    }

    @Test
    void parseOptionalMessageOnlyThrows400WithNullMessageKeyOnInvalidValue() {
        BusinessException ex = assertThrows(BusinessException.class,
                () -> EnumQueryParams.parseOptional("unknown", SampleStatus.class, "不支持的状态"));
        assertEquals(400, ex.getStatus());
        assertNull(ex.getMessageKey());
        assertEquals("不支持的状态", ex.getMessage());
    }

    @Test
    void parseRequiredWithMessagesThrowsBlankMessageWithNullMessageKeyForNullAndBlank() {
        for (String raw : new String[] {null, "", "   \t\n "}) {
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> EnumQueryParams.parseRequiredWithMessages(raw, SampleStatus.class, "必须指定状态", "不支持的状态"));
            assertEquals(400, ex.getStatus());
            assertNull(ex.getMessageKey());
            assertEquals("必须指定状态", ex.getMessage());
        }
    }

    @Test
    void parseRequiredWithMessagesTrimsAndMatchesCaseInsensitively() {
        assertEquals(SampleStatus.PENDING,
                EnumQueryParams.parseRequiredWithMessages("PENDING", SampleStatus.class, "必须指定状态", "不支持的状态"));
        assertEquals(SampleStatus.IN_REVIEW,
                EnumQueryParams.parseRequiredWithMessages("in_review", SampleStatus.class, "必须指定状态", "不支持的状态"));
        assertEquals(SampleStatus.APPROVED,
                EnumQueryParams.parseRequiredWithMessages("  approved  ", SampleStatus.class, "必须指定状态", "不支持的状态"));
    }

    @Test
    void parseRequiredWithMessagesThrowsInvalidMessageWithNullMessageKeyOnInvalidValue() {
        BusinessException ex = assertThrows(BusinessException.class,
                () -> EnumQueryParams.parseRequiredWithMessages("bad_value", SampleStatus.class, "必须指定状态", "不支持的状态"));
        assertEquals(400, ex.getStatus());
        assertNull(ex.getMessageKey());
        assertEquals("不支持的状态", ex.getMessage());
    }
}
