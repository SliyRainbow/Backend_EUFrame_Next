package com.eypasoft.euframe.user.identity.application;

import com.eypasoft.euframe.user.api.UserBlockDirectory;
import com.eypasoft.euframe.user.identity.application.port.out.IdentityAccountPersistencePort;
import com.eypasoft.euframe.user.identity.application.port.out.UserBlockPersistencePort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 用户拉黑关系只读契约实现：先查拉黑表快路径，命中后再判断工作人员豁免（{@code ADMIN} / {@code EDITOR}）。
 */
@Service
public class UserBlockDirectoryService implements UserBlockDirectory {
    static final int MAX_LIMIT = 5000;

    private final UserBlockPersistencePort blocks;
    private final IdentityAccountPersistencePort accounts;

    public UserBlockDirectoryService(UserBlockPersistencePort blocks, IdentityAccountPersistencePort accounts) {
        this.blocks = blocks;
        this.accounts = accounts;
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isBlocked(long blockerId, long actorId) {
        if (blockerId <= 0 || actorId <= 0 || blockerId == actorId) {
            return false;
        }
        if (!blocks.exists(blockerId, actorId)) {
            return false;
        }
        return !isStaff(actorId);
    }

    @Override
    @Transactional(readOnly = true)
    public Set<Long> blockerIdsOf(Collection<Long> candidateBlockerIds, long actorId) {
        if (candidateBlockerIds == null || candidateBlockerIds.isEmpty() || actorId <= 0) {
            return Set.of();
        }
        Set<Long> candidates = new LinkedHashSet<>();
        for (Long blockerId : candidateBlockerIds) {
            if (blockerId != null && blockerId > 0 && blockerId != actorId) {
                candidates.add(blockerId);
            }
        }
        if (candidates.isEmpty()) {
            return Set.of();
        }
        Set<Long> blockers = blocks.findBlockerIdsForBlocked(candidates, actorId);
        if (blockers.isEmpty() || isStaff(actorId)) {
            return Set.of();
        }
        return Set.copyOf(blockers);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isBlockedBetween(long actorId, long targetId) {
        if (actorId <= 0 || targetId <= 0 || actorId == targetId) {
            return false;
        }
        if (!blocks.existsBetween(actorId, targetId)) {
            return false;
        }
        return !isStaff(actorId);
    }

    @Override
    @Transactional(readOnly = true)
    public Set<Long> blockedUserIdsForViewer(Long viewerId) {
        if (viewerId == null || viewerId <= 0) {
            return Set.of();
        }
        List<Long> blockedIds = blocks.findBlockedUserIds(viewerId, MAX_LIMIT);
        if (blockedIds.isEmpty()) {
            return Set.of();
        }
        if (isStaff(viewerId)) {
            return Set.of();
        }
        return Set.copyOf(blockedIds);
    }

    private boolean isStaff(long userId) {
        return accounts.findById(userId)
                .map(account -> "ADMIN".equals(account.getRole()) || "EDITOR".equals(account.getRole()))
                .orElse(false);
    }
}
