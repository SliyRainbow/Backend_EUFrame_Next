package com.eypasoft.euframe.recommendation.feedback.domain;

import java.util.Set;

/**
 * 他对推荐说过的「不感兴趣」，推荐引擎排序时的输入。
 *
 * @param dismissedArticleIds 不想再看的作品：整部排除
 * @param mutedAuthorIds      不想看的作者：他的作品整部排除
 * @param mutedTagIds         不想看、或在兴趣管理里删掉的标签（已换成规范标签）：画像不再用它，带它的作品往后排
 */
public record NegativeFeedback(Set<Long> dismissedArticleIds, Set<Long> mutedAuthorIds, Set<Long> mutedTagIds) {
    public static final NegativeFeedback NONE = new NegativeFeedback(Set.of(), Set.of(), Set.of());

    public NegativeFeedback {
        dismissedArticleIds = dismissedArticleIds == null ? Set.of() : Set.copyOf(dismissedArticleIds);
        mutedAuthorIds = mutedAuthorIds == null ? Set.of() : Set.copyOf(mutedAuthorIds);
        mutedTagIds = mutedTagIds == null ? Set.of() : Set.copyOf(mutedTagIds);
    }
}
