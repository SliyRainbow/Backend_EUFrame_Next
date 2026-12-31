package com.eypasoft.euframe.common.utils;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** {@link SqlLikePatterns#escape(String)} 单元测试。 */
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
}
