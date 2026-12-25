package com.eypasoft.euframe.user.identity.application;

import com.eypasoft.euframe.user.api.FollowDirectory;
import com.eypasoft.euframe.user.identity.application.port.out.FollowPersistencePort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class FollowDirectoryService implements FollowDirectory {
    /** 单次最多取这么多：调用方会把结果整批带进 IN 条件，上限护住 SQL 的参数个数与计划成本。 */
    static final int MAX_LIMIT = 5000;

    private final FollowPersistencePort follows;

    public FollowDirectoryService(FollowPersistencePort follows) {
        this.follows = follows;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Long> followedAccountIds(long followerId, int limit) {
        if (limit <= 0) return List.of();
        return follows.findFollowedActiveAccountIds(followerId, Math.min(limit, MAX_LIMIT));
    }
}
