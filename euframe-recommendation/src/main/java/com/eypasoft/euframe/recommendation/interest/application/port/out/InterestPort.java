package com.eypasoft.euframe.recommendation.interest.application.port.out;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

/** 兴趣引导的选项、他选的兴趣、引导答过没有。标签 id 原样存取，换规范标签由调用方做。 */
public interface InterestPort {

    /** 按展示顺序。 */
    List<Long> findOptionTagIds();

    /** 整份替换，列表顺序即展示顺序。 */
    void replaceOptions(List<Long> tagIds);

    List<Long> findDeclaredTagIds(long userId);

    /** 改成恰好这些：不在其中的删掉，新增的记下时间，本来就有的保留原来的时间。 */
    void replaceDeclared(long userId, Collection<Long> tagIds, Instant at);

    void deleteDeclared(long userId, Collection<Long> tagIds);

    boolean isOnboardingAnswered(long userId);

    void markOnboardingAnswered(long userId, Instant at);
}
