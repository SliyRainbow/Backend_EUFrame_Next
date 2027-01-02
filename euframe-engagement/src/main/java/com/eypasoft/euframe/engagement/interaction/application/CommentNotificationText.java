package com.eypasoft.euframe.engagement.interaction.application;

/**
 * 评论通知文本格式化工具：统一空值兜底与 60 字符摘要截断逻辑。
 */
final class CommentNotificationText {

    static final int EXCERPT_LENGTH = 60;

    private CommentNotificationText() {
    }

    static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    static String excerpt(String content) {
        String text = nullToEmpty(content);
        return text.length() <= EXCERPT_LENGTH ? text : text.substring(0, EXCERPT_LENGTH) + "…";
    }
}
