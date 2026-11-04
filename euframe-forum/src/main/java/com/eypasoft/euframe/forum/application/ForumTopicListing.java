package com.eypasoft.euframe.forum.application;

import com.eypasoft.euframe.forum.application.port.out.ForumContentSanitizerPort;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.TopicRecord;

import java.util.List;

/**
 * 帖子在列表类场景（帖子流、关注动态）里能露出多少正文：摘要与配图同一口径，
 * 放在一处，免得一处收紧了另一处还在漏。
 *
 * <p>帖子或所在版块不是公开阅读的，摘要为空串、配图为空：列表不做逐人的阅读权限判断，
 * 宁可少给，也不能把受限正文漏出去。公开帖子的摘要先剥掉隐藏块再截取，
 * 配图投影在写入时就已排除了隐藏块里的图。</p>
 */
final class ForumTopicListing {
    static final int EXCERPT_LENGTH = 160;

    private ForumTopicListing() {
    }

    static String excerpt(TopicRecord topic, ForumContentSanitizerPort sanitizer) {
        if (!publiclyReadable(topic)) return "";
        return sanitizer.toExcerpt(sanitizer.stripHiddenBlocks(topic.contentHtml()), EXCERPT_LENGTH);
    }

    static List<String> previewImages(TopicRecord topic) {
        return publiclyReadable(topic) ? topic.previewImages() : List.of();
    }

    /** 摘要与配图是否因阅读权限被隐去。 */
    static boolean withheld(TopicRecord topic) {
        return !publiclyReadable(topic);
    }

    private static boolean publiclyReadable(TopicRecord topic) {
        return "PUBLIC".equals(topic.viewAccess()) && "PUBLIC".equals(topic.boardViewAccess());
    }
}
