package com.eypasoft.euframe.forum.application;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ForumMentionParserTest {

    @Test
    void extractsMentionIdsInDocumentOrderWithoutDuplicates() {
        String html = "<p><span data-mention=\"12\">@甲</span> 和 <span data-mention=\"7\">@乙</span>"
                + " 还有 <span data-mention=\"12\">@甲</span></p>";

        assertEquals(List.of(12L, 7L), List.copyOf(ForumMentionParser.extractUserIds(html)));
    }

    @Test
    void ignoresContentWithoutMentions() {
        assertTrue(ForumMentionParser.extractUserIds("<p>普通正文 @某人</p>").isEmpty(),
                "纯文本的 @ 不构成提及——迁移用户名含中文与空格，纯文本匹配有歧义");
        assertTrue(ForumMentionParser.extractUserIds(null).isEmpty());
        assertTrue(ForumMentionParser.extractUserIds("").isEmpty());
    }

    @Test
    void capsTheNumberOfMentionsPerContent() {
        StringBuilder html = new StringBuilder();
        for (int i = 1; i <= ForumMentionParser.MAX_MENTIONS + 5; i++) {
            html.append("<span data-mention=\"").append(i).append("\">@u</span>");
        }

        Set<Long> ids = ForumMentionParser.extractUserIds(html.toString());

        assertEquals(ForumMentionParser.MAX_MENTIONS, ids.size(), "一次 @ 全站会把通知表刷爆");
    }

    @Test
    void ignoresNonNumericOrOversizedIds() {
        String html = "<span data-mention=\"abc\">@x</span>"
                + "<span data-mention=\"99999999999999999999\">@y</span>"
                + "<span data-mention=\"0\">@z</span>";

        assertTrue(ForumMentionParser.extractUserIds(html).isEmpty());
    }
}
