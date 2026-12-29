package com.eypasoft.euframe.user.identity.adapter.out.persistence;

import com.eypasoft.euframe.user.identity.application.port.out.RefreshSessionPersistencePort;
import com.eypasoft.euframe.user.identity.domain.RefreshSession;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class JpaRefreshSessionAdapter implements RefreshSessionPersistencePort {
    private final AuthSessionRepository repository;

    public JpaRefreshSessionAdapter(AuthSessionRepository repository) {
        this.repository = repository;
    }

    @Override public long nextFamilyId() { return repository.nextFamilyId(); }
    @Override public Optional<Long> findOwnerIdBySelector(String selector) { return repository.findOwnerIdBySelector(selector); }
    @Override public Optional<RefreshSession> findBySelectorForUpdate(String selector) {
        return repository.findBySelectorForUpdate(selector).map(JpaRefreshSessionAdapter::toSession);
    }
    @Override public Optional<RefreshSession> findById(Long id) { return repository.findById(id).map(JpaRefreshSessionAdapter::toSession); }
    @Override public List<RefreshSession> findActiveInteractiveSessions(Long userId, Instant at) {
        return repository.findActiveInteractiveSessions(userId, at).stream()
                .map(JpaRefreshSessionAdapter::toSession)
                .toList();
    }
    @Override public boolean isPersonalAccessTokenSession(Long sessionId) {
        return repository.isPersonalAccessTokenSession(sessionId);
    }
    @Override public RefreshSession save(RefreshSession session) { return toSession(repository.saveAndFlush(toEntity(session))); }
    @Override public void revokeFamily(Long userId, Long familyId, Instant at) { repository.revokeFamily(userId, familyId, at); }
    @Override public void revokeOtherInteractiveSessions(Long userId, Long excludedFamilyId, Instant at) {
        repository.revokeOtherInteractiveSessions(userId, excludedFamilyId, at);
    }
    @Override public void revokeByUserAndApplication(Long userId, UUID applicationId, Instant at) {
        repository.revokeByUserAndApplication(userId, applicationId, at);
    }
    @Override public void revokeByApplication(UUID applicationId, Instant at) {
        repository.revokeByApplication(applicationId, at);
    }
    @Override public void revokeAllForUser(Long userId, Instant at) { repository.revokeAllForUser(userId, at); }
    @Override public int deleteExpiredBatch(Instant cutoff, int limit) { return repository.deleteExpiredBatch(cutoff, limit); }

    private static RefreshSession toSession(AuthSession source) {
        RefreshSession target = new RefreshSession();
        target.setId(source.getId());
        target.setUserId(source.getUserId());
        target.setFamilyId(source.getFamilyId());
        target.setApplicationId(source.getApplicationId());
        target.setClientChannel(source.getClientChannel());
        target.setRefreshSelector(source.getRefreshSelector());
        target.setRefreshVerifierHash(source.getRefreshVerifierHash());
        target.setTokenVersion(source.getTokenVersion());
        target.setIssuedAt(source.getIssuedAt());
        target.setExpiresAt(source.getExpiresAt());
        target.setRotatedAt(source.getRotatedAt());
        target.setRevokedAt(source.getRevokedAt());
        target.setReplacedById(source.getReplacedById());
        return target;
    }

    private static AuthSession toEntity(RefreshSession source) {
        AuthSession target = new AuthSession();
        target.setId(source.getId());
        target.setUserId(source.getUserId());
        target.setFamilyId(source.getFamilyId());
        target.setApplicationId(source.getApplicationId());
        target.setClientChannel(source.getClientChannel());
        target.setRefreshSelector(source.getRefreshSelector());
        target.setRefreshVerifierHash(source.getRefreshVerifierHash());
        target.setTokenVersion(source.getTokenVersion());
        target.setIssuedAt(source.getIssuedAt());
        target.setExpiresAt(source.getExpiresAt());
        target.setRotatedAt(source.getRotatedAt());
        target.setRevokedAt(source.getRevokedAt());
        target.setReplacedById(source.getReplacedById());
        return target;
    }
}
