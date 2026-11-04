package com.eypasoft.euframe.recommendation.interest.application.port.in;

import java.util.Set;

/** 推荐引擎读他选的兴趣。 */
public interface DeclaredInterestQuery {

    /** 规范标签 id。 */
    Set<Long> declaredTagIds(long userId);
}
