package com.eypasoft.euframe.user.identity.application.privacy;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.user.identity.application.port.in.ManageUserBlockUseCase;
import com.eypasoft.euframe.user.identity.application.port.out.FollowChangePort;
import com.eypasoft.euframe.user.identity.application.port.out.FollowPersistencePort;
import com.eypasoft.euframe.user.identity.application.port.out.IdentityAccountPersistencePort;
import com.eypasoft.euframe.user.identity.application.port.out.UserBlockPersistencePort;
import com.eypasoft.euframe.user.identity.domain.IdentityAccount;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class UserBlockService implements ManageUserBlockUseCase {

    private final UserBlockPersistencePort blocks;
    private final IdentityAccountPersistencePort accounts;
    private final FollowPersistencePort follows;
    private final FollowChangePort followChanges;

    public UserBlockService(
            UserBlockPersistencePort blocks,
            IdentityAccountPersistencePort accounts,
            FollowPersistencePort follows,
            FollowChangePort followChanges
    ) {
        this.blocks = blocks;
        this.accounts = accounts;
        this.follows = follows;
        this.followChanges = followChanges;
    }

    @Override
    @Transactional(readOnly = true)
    public List<BlockedUserView> listBlocked(long blockerId) {
        requireUserId(blockerId, 401, "请先登录");
        return blocks.listBlocked(blockerId);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isBlocked(long blockerId, long targetUserId) {
        requireUserId(blockerId, 401, "请先登录");
        requireUserId(targetUserId, 400, "目标用户无效");
        if (blockerId == targetUserId) return false;
        return blocks.exists(blockerId, targetUserId);
    }

    @Override
    @Transactional
    public void block(long blockerId, long targetUserId) {
        requireUserId(blockerId, 401, "请先登录");
        requireUserId(targetUserId, 400, "目标用户无效");
        if (blockerId == targetUserId) {
            throw new BusinessException(400, "user.block_self", "不能拉黑自己");
        }
        IdentityAccount target = accounts.findById(targetUserId)
                .orElseThrow(() -> new BusinessException(404, "user.not_found", "用户不存在"));
        if ("ADMIN".equals(target.getRole()) || "EDITOR".equals(target.getRole())) {
            throw new BusinessException(400, "user.cannot_block_staff", "不能拉黑站点工作人员");
        }
        blocks.insert(blockerId, targetUserId);
        if (follows.unfollow(blockerId, targetUserId)) {
            followChanges.followingChanged(blockerId);
        }
        if (follows.unfollow(targetUserId, blockerId)) {
            followChanges.followingChanged(targetUserId);
        }
    }

    @Override
    @Transactional
    public void unblock(long blockerId, long targetUserId) {
        requireUserId(blockerId, 401, "请先登录");
        requireUserId(targetUserId, 400, "目标用户无效");
        blocks.delete(blockerId, targetUserId);
    }

    private static void requireUserId(long userId, int status, String message) {
        if (userId <= 0) {
            throw new BusinessException(status, message);
        }
    }
}
