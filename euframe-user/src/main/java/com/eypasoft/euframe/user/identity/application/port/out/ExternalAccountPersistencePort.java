package com.eypasoft.euframe.user.identity.application.port.out;

import java.util.Optional;

/** External identities and their unique account bindings. */
public interface ExternalAccountPersistencePort {
    Optional<Long> findOwner(String provider, String providerUserId);
    boolean isBound(Long userId, String provider);
    void bind(Long userId, String provider, String providerUserId);
}
