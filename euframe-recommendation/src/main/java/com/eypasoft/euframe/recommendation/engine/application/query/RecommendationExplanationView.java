package com.eypasoft.euframe.recommendation.engine.application.query;

import com.eypasoft.euframe.content.application.query.ContentTagView;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;

import java.util.List;

/** 给用户看的「推荐为什么这样」：他的兴趣画像，以及一张推荐卡片能对哪些东西说不感兴趣。 */
public final class RecommendationExplanationView {
    private RecommendationExplanationView() { }

    /**
     * 画像里的一个兴趣标签。
     *
     * @param weight   相对权重，最强的为 1
     * @param declared 他自己选的
     * @param inferred 从他的浏览、点赞、收藏里推出来的（两者可以同时成立）
     */
    public record InterestTag(@JsonSerialize(using = ToStringSerializer.class) long id, String name, double weight, boolean declared, boolean inferred) { }

    /** @param personalized 关掉个性化推荐时为 false：不推断他的兴趣，tags 为空 */
    public record InterestProfile(boolean personalized, List<InterestTag> tags) {
        public InterestProfile { tags = List.copyOf(tags); }
    }

    public record Author(@JsonSerialize(using = ToStringSerializer.class) long id, String displayName) { }

    /**
     * 「不感兴趣」菜单能选的：这部作品本身、它的作者、以及它和他的兴趣对上的那几个标签（最多三个）。
     * 只给对上兴趣的标签，不给「搬运」「Safe」这类人人都有的——屏蔽它们等于屏蔽了大半个站。
     *
     * @param author 作者是他本人时为 null（不能屏蔽自己）
     */
    public record FeedbackTargets(@JsonSerialize(using = ToStringSerializer.class) long articleId, Author author, List<ContentTagView.TagRef> tags) {
        public FeedbackTargets { tags = List.copyOf(tags); }
    }
}
