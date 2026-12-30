package com.eypasoft.euframe.user.identity.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.user.api.UserBlockDirectory;
import com.eypasoft.euframe.user.identity.application.port.out.FollowChangePort;
import com.eypasoft.euframe.user.identity.application.port.out.FollowPersistencePort;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 关注关系的写操作：{@link #follow} / {@link #unfollow} 表达的是意图，重复调用结果不变。
 *
 * <p>没有翻转：翻转依赖调用方看到的状态是最新的，页面稍一过时（比如在另一个标签页里改过），
 * 「取消关注」就会变成重新关注。</p>
 *
 * <p>关注变了要告诉推荐（{@link FollowChangePort}）：取消只在真的删掉了一条时说；关注分不清是新关注还是重复点，
 * 一律说——多作废一次暂存的推荐，代价只是下次翻页重排一份。</p>
 */
@Service
public class FollowRelationService {
    private final FollowPersistencePort follows;
    private final FollowChangePort followChanges;
    private final UserBlockDirectory userBlocks;

    public FollowRelationService(FollowPersistencePort follows, FollowChangePort followChanges) {
        this(follows, followChanges, UserBlockDirectory.NONE);
    }

    @Autowired
    public FollowRelationService(
            FollowPersistencePort follows,
            FollowChangePort followChanges,
            UserBlockDirectory userBlocks
    ) {
        this.follows = follows;
        this.followChanges = followChanges;
        this.userBlocks = userBlocks == null ? UserBlockDirectory.NONE : userBlocks;
    }

    @Transactional
    public void follow(long followerId, long followingId) {
        if (followerId == followingId) throw new BusinessException("不能关注自己");
        if (userBlocks.isBlockedBetween(followerId, followingId)) {
            throw new BusinessException(403, "user.follow_blocked", "存在拉黑关系，无法关注该用户");
        }
        if (!follows.follow(followerId, followingId)) throw new BusinessException(404, "用户不存在或不能被关注");
        followChanges.followingChanged(followerId);
    }

    @Transactional
    public void unfollow(long followerId, long followingId) {
        if (follows.unfollow(followerId, followingId)) followChanges.followingChanged(followerId);
    }
}
