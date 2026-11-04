package com.eypasoft.euframe.recommendation.engine.domain;

import com.eypasoft.euframe.recommendation.feedback.domain.NegativeFeedback;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 一个人的推荐输入：他的互动与关注（隐式），他选的兴趣与说过的不感兴趣（显式）。每次排推荐时现取，不落库。
 * 离线评估把其中一部分互动藏起来再喂给流水线，看它能不能把藏起来的找回来。
 *
 * @param declaredTagIds 他自己选的兴趣（规范标签）
 * @param feedback       他说过的不感兴趣
 */
public record UserSignals(long userId, List<Interaction> interactions, Set<Long> followedAuthorIds,
                          Set<Long> declaredTagIds, NegativeFeedback feedback) {

    /** 只有隐式信号：离线评估、以及还没表过态的人。 */
    public UserSignals(long userId, List<Interaction> interactions, Set<Long> followedAuthorIds) {
        this(userId, interactions, followedAuthorIds, Set.of(), NegativeFeedback.NONE);
    }

    public UserSignals {
        interactions = interactions == null ? List.of() : List.copyOf(interactions);
        followedAuthorIds = followedAuthorIds == null ? Set.of() : Set.copyOf(followedAuthorIds);
        declaredTagIds = declaredTagIds == null ? Set.of() : Set.copyOf(declaredTagIds);
        feedback = feedback == null ? NegativeFeedback.NONE : feedback;
    }

    /** 他互动过的全部作品：看过、赞过、收藏过的。 */
    public Set<Long> touchedArticleIds() {
        Set<Long> touched = new LinkedHashSet<>();
        interactions.forEach(interaction -> touched.add(interaction.articleId()));
        return touched;
    }

    /** 不再推给他的作品：互动过的，加上说过不感兴趣的。 */
    public Set<Long> excludedArticleIds() {
        Set<Long> excluded = touchedArticleIds();
        excluded.addAll(feedback.dismissedArticleIds());
        return excluded;
    }

    /** 同一份输入去掉他选的兴趣：用来区分画像里哪些标签是从行为推出来的。 */
    public UserSignals withoutDeclaredInterests() {
        return new UserSignals(userId, interactions, followedAuthorIds, Set.of(), feedback);
    }
}
