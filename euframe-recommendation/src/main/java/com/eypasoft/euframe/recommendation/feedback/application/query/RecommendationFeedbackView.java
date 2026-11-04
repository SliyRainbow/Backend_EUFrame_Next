package com.eypasoft.euframe.recommendation.feedback.application.query;

import com.eypasoft.euframe.content.application.query.ContentFeedView;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;

import java.time.Instant;

/** 推荐设置里「不想看的内容」页三张列表的条目。 */
public final class RecommendationFeedbackView {
    private RecommendationFeedbackView() { }

    /** 标过不感兴趣的作品，卡片与首页信息流同一套。 */
    public record DismissedArticle(Instant dismissedAt, ContentFeedView.Item content) { }

    public record MutedAuthor(@JsonSerialize(using = ToStringSerializer.class) long id, String displayName, String avatarUrl, Instant mutedAt) { }

    /** 标签给的是规范标签：他屏蔽的那个后来被并成了同义词的，显示并入的那个。 */
    public record MutedTag(@JsonSerialize(using = ToStringSerializer.class) long id, String name, Instant mutedAt) { }
}
