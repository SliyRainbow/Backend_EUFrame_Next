package com.eypasoft.euframe.user.developer.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.security.OpaqueCredentials;
import com.eypasoft.euframe.common.service.RequestRateLimiter;
import com.eypasoft.euframe.user.developer.application.port.out.DeveloperApplicationStore;
import com.eypasoft.euframe.user.developer.application.port.in.ManageDeveloperApplications;
import com.eypasoft.euframe.user.api.ApplicationTokenAccess;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Owner-managed, read-only applications. Machine credentials never carry the owner's identity or roles. */
@Service
public class DeveloperApplicationService implements ManageDeveloperApplications, ApplicationTokenAccess {
    private static final int MAX_APPLICATIONS = 10;
    private static final String SECRET_PREFIX = "efs_";

    private final DeveloperApplicationStore store;

    private final RequestRateLimiter limiter;

    public DeveloperApplicationService(DeveloperApplicationStore store, RequestRateLimiter limiter) {
        this.store = store;
        this.limiter = limiter;
    }

    @Override
    public boolean withinReadQuota(UUID id) {
        return limiter.tryAcquire("catalog:client:" + id, 120, 60);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Application> list(long ownerId) { return store.list(ownerId); }

    @Override
    @Transactional
    public Credential register(long ownerId, String name) {
        if (name == null || name.isBlank() || name.strip().length() > 80) throw new BusinessException(400, "应用名称无效");
        UUID id = UUID.randomUUID();
        String secret = OpaqueCredentials.issue(SECRET_PREFIX);
        store.register(ownerId, id, name.strip(), OpaqueCredentials.digest(secret), MAX_APPLICATIONS)
                .orElseThrow(() -> new BusinessException(409, "developer.application_limit", "已达到每个账号的应用数量上限"));
        return new Credential(id, secret);
    }

    @Override
    @Transactional
    public Credential rotate(long ownerId, UUID id) {
        String secret = OpaqueCredentials.issue(SECRET_PREFIX);
        if (!store.rotate(ownerId, id, OpaqueCredentials.digest(secret))) throw missing();
        return new Credential(id, secret);
    }

    @Override
    @Transactional
    public void delete(long ownerId, UUID id) {
        if (!store.delete(ownerId, id)) throw missing();
    }

    @Override
    @Transactional
    public Optional<String> issue(UUID id, String secret) {
        String token = OpaqueCredentials.issue(ACCESS_PREFIX);
        return store.issue(id, OpaqueCredentials.digest(secret), OpaqueCredentials.digest(token), Instant.now().plusSeconds(ACCESS_SECONDS))
                ? Optional.of(token) : Optional.empty();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UUID> identify(String token) {
        if (token.length() != ACCESS_PREFIX.length() + 43) return Optional.empty();
        return store.identify(OpaqueCredentials.digest(token));
    }

    @Override
    @Transactional
    public boolean revoke(UUID id, String secret, String token) {
        return store.revoke(id, OpaqueCredentials.digest(secret), OpaqueCredentials.digest(token));
    }

    /** The storage adapter claims a bounded batch with SKIP LOCKED across instances. */
    @Scheduled(fixedDelayString = "${app.oauth.token-cleanup-delay:PT1M}")
    @Transactional
    public void purgeExpired() { store.purgeExpired(2000); }

    private static BusinessException missing() {
        return new BusinessException(404, "developer.application_not_found", "应用不存在");
    }
}
