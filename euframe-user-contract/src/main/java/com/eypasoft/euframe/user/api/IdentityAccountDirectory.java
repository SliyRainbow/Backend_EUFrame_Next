package com.eypasoft.euframe.user.api;

import com.eypasoft.euframe.common.model.PageResult;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;

/**
 * Read-only identity boundary for search, messaging, security and composition adapters.
 * Consumers must not depend on identity persistence entities or repositories.
 */
public interface IdentityAccountDirectory {
    Optional<IdentityAccountView> findById(Long userId);
    Map<Long, IdentityAccountView> findByIds(Collection<Long> userIds);
    boolean exists(Long userId);
    default boolean isActive(Long userId) {
        return findById(userId).map(IdentityAccountView::active).orElseGet(() -> exists(userId));
    }
    PageResult<IdentityAccountView> searchPublic(String keyword, int page, int size);
    long count();
}
