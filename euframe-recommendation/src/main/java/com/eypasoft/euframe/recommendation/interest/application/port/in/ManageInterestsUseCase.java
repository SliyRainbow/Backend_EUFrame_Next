package com.eypasoft.euframe.recommendation.interest.application.port.in;

import com.eypasoft.euframe.recommendation.interest.application.query.InterestView;

import java.util.List;

/**
 * 他自己选的兴趣：首页的兴趣引导、推荐设置的「兴趣标签」页里改选。
 * 《互联网信息服务算法推荐管理规定》第十七条说的「选择用户标签」就是这里。
 */
public interface ManageInterestsUseCase {

    int MAX_DECLARED = 30;

    InterestView.Overview overview(long userId);

    /**
     * 把他选的兴趣整份改成这些，并记下引导已答过。只收当前可选的兴趣和他本来就选着的，
     * 别的 id 忽略（不能借它把任意标签塞进画像）；超过 {@link #MAX_DECLARED} 个的部分忽略。
     * 新选上的兴趣如果之前屏蔽过，一并恢复——最新的表态为准。
     */
    InterestView.Overview declare(long userId, List<Long> tagIds);

    /** 跳过引导：记下答过，选的兴趣不变。 */
    void skipOnboarding(long userId);

    /** 删掉一个选过的兴趣（给的可以是规范标签，并进它的别名一并删）。 */
    void removeDeclared(long userId, long tagId);
}
