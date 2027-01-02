package com.eypasoft.euframe.engagement.interaction.application;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 验证评论通知文本工具的空值兜底与 60 字符摘要截断边界。 */
class CommentNotificationTextTest {

    @Test
    void nullToEmptyNormalizesNullAndPreservesNonNullValues() {
        assertEquals("", CommentNotificationText.nullToEmpty(null));
        assertEquals("", CommentNotificationText.nullToEmpty(""));
        assertEquals("  ", CommentNotificationText.nullToEmpty("  "));
        assertEquals("小马的故事", CommentNotificationText.nullToEmpty("小马的故事"));
    }

    @Test
    void excerptHandlesNullAndEmptyStrings() {
        assertEquals("", CommentNotificationText.excerpt(null));
        assertEquals("", CommentNotificationText.excerpt(""));
    }

    @Test
    void excerptLeavesShortAndExactBoundaryStringsUnchanged() {
        String shortText = "这是一条短评论";
        String exact60 = "a".repeat(CommentNotificationText.EXCERPT_LENGTH);

        assertEquals(shortText, CommentNotificationText.excerpt(shortText));
        assertEquals(exact60, CommentNotificationText.excerpt(exact60));
    }

    @Test
    void excerptTruncatesStringsLongerThan60CharactersWithEllipsis() {
        String sixtyOne = "a".repeat(CommentNotificationText.EXCERPT_LENGTH) + "b";
        String longerCjk = "评".repeat(CommentNotificationText.EXCERPT_LENGTH + 15);

        assertEquals("a".repeat(CommentNotificationText.EXCERPT_LENGTH) + "…", CommentNotificationText.excerpt(sixtyOne));
        assertEquals("评".repeat(CommentNotificationText.EXCERPT_LENGTH) + "…", CommentNotificationText.excerpt(longerCjk));
    }
}
