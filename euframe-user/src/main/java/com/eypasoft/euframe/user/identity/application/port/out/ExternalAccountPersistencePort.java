package com.eypasoft.euframe.user.identity.application.port.out;

import java.util.Optional;
import java.util.Set;

/** External identities and their unique account bindings. */
public interface ExternalAccountPersistencePort {
    Optional<Long> findOwner(String provider, String providerUserId);
    boolean isBound(Long userId, String provider);
    Set<String> boundProviders(Long userId);
    void bind(Long userId, String provider, String providerUserId);
}
