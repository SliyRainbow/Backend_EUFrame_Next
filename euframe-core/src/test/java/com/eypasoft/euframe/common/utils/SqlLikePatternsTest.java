package com.eypasoft.euframe.common.utils;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** {@link SqlLikePatterns} 单元测试。 */
class SqlLikePatternsTest {

    @Test
    void returnsEmptyForNullAndEmpty() {
        assertEquals("", SqlLikePatterns.escape(null));
        assertEquals("", SqlLikePatterns.escape(""));
    }

    @Test
    void leavesPlainTextAndExclamationUnchanged() {
        assertEquals("hello world", SqlLikePatterns.escape("hello world"));
        assertEquals("!", SqlLikePatterns.escape("!"));
        assertEquals("rainbow!special", SqlLikePatterns.escape("rainbow!special"));
    }

    @Test
    void escapesBackslashPercentAndUnderscore() {
        assertEquals("\\\\", SqlLikePatterns.escape("\\"));
        assertEquals("\\%", SqlLikePatterns.escape("%"));
        assertEquals("\\_", SqlLikePatterns.escape("_"));
    }

    @Test
    void escapesCombinedSpecialCharacters() {
        assertEquals("100\\%", SqlLikePatterns.escape("100%"));
        assertEquals("50\\%\\_!shop", SqlLikePatterns.escape("50%_!shop"));
        assertEquals("starlight\\_cut\\\\final", SqlLikePatterns.escape("starlight_cut\\final"));
        assertEquals("\\\\\\_\\%!\\%\\_\\\\", SqlLikePatterns.escape("\\_%!%_\\"));
    }

    @Test
    void containsLowerReturnsNullForNullAndBlank() {
        assertNull(SqlLikePatterns.containsLower(null));
        assertNull(SqlLikePatterns.containsLower(""));
        assertNull(SqlLikePatterns.containsLower("   "));
        assertNull(SqlLikePatterns.containsLower("\t\n "));
    }

    @Test
    void containsLowerTrimsAndLowercases() {
        assertEquals("%hello world%", SqlLikePatterns.containsLower("  Hello World  "));
        assertEquals("%order-2026%", SqlLikePatterns.containsLower("ORDER-2026"));
    }

    @Test
    void containsLowerEscapesWildcardsAndBackslash() {
        assertEquals("%100\\%%", SqlLikePatterns.containsLower(" 100% "));
        assertEquals("%50\\%\\_\\\\final%", SqlLikePatterns.containsLower(" 50%_\\Final\t"));
        assertEquals("%\\\\\\_\\%!\\%\\_\\\\%", SqlLikePatterns.containsLower("\\_%!%_\\"));
    }
}
