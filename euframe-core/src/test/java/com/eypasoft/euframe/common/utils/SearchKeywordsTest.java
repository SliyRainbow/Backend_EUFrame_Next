package com.eypasoft.euframe.common.utils;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** {@link SearchKeywords} 单元测试。 */
class SearchKeywordsTest {

    @Test
    void returnsNullForNullAndBlankInputs() {
        assertNull(SearchKeywords.normalize(null));
        assertNull(SearchKeywords.normalize(""));
        assertNull(SearchKeywords.normalize("   "));
        assertNull(SearchKeywords.normalize("\t\n\r "));
        assertNull(SearchKeywords.normalize("\u3000"));
        assertNull(SearchKeywords.normalize("\u0000"));
    }

    @Test
    void trimsWhitespaceAroundNonBlankKeywords() {
        assertEquals("spring", SearchKeywords.normalize("spring"));
        assertEquals("spring", SearchKeywords.normalize("  spring  "));
        assertEquals("hello world", SearchKeywords.normalize("\t hello world \n"));
    }

    @Test
    void returnsNullForNullAndBlankInputsWithMaxLength() {
        assertNull(SearchKeywords.normalize(null, 10));
        assertNull(SearchKeywords.normalize("", 10));
        assertNull(SearchKeywords.normalize("            ", 5));
        assertNull(SearchKeywords.normalize("\u3000\u3000", 1));
    }

    @Test
    void truncatesOverLengthKeywordsAfterTrimming() {
        assertEquals("abc", SearchKeywords.normalize("abc", 5));
        assertEquals("abcde", SearchKeywords.normalize("  abcde  ", 5));
        assertEquals("abcde", SearchKeywords.normalize("  abcdefgh  ", 5));
        assertEquals("评论审核", SearchKeywords.normalize(" 评论审核关键词 ", 4));
    }

    @Test
    void rejectsNonPositiveMaxLength() {
        assertThrows(IllegalArgumentException.class, () -> SearchKeywords.normalize("abc", 0));
        assertThrows(IllegalArgumentException.class, () -> SearchKeywords.normalize("abc", -1));
        assertThrows(IllegalArgumentException.class, () -> SearchKeywords.normalize(null, 0));
    }
}
