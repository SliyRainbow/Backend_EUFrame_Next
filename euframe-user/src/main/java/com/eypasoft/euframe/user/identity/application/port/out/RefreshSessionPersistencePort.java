package com.eypasoft.euframe.user.identity.application.port.out;

import com.eypasoft.euframe.user.identity.domain.RefreshSession;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Refresh session storage; account locks must be acquired before session locks or family writes. */
public interface RefreshSessionPersistencePort {
    long nextFamilyId();
    Optional<Long> findOwnerIdBySelector(String selector);
    Optional<RefreshSession> findBySelectorForUpdate(String selector);
    Optional<RefreshSession> findById(Long id);
    List<RefreshSession> findActiveInteractiveSessions(Long userId, Instant at);
    boolean isPersonalAccessTokenSession(Long sessionId);
    RefreshSession save(RefreshSession session);
    void revokeFamily(Long userId, Long familyId, Instant at);
    void revokeOtherInteractiveSessions(Long userId, Long excludedFamilyId, Instant at);
    default void revokeByUserAndApplication(Long userId, UUID applicationId, Instant at) { }
    default void revokeByApplication(UUID applicationId, Instant at) { }
    void revokeAllForUser(Long userId, Instant at);
    /** Each cleanup batch commits independently. */
    int deleteExpiredBatch(Instant cutoff, int limit);
}
