package com.eypasoft.euframe.user.api;

import java.util.Optional;
import java.util.UUID;

/** Credentials for service applications that read catalog metadata without assuming a user's identity. */
public interface ApplicationTokenAccess {
    String SCOPE = "catalog:read";
    String ACCESS_PREFIX = "efa_";
    int ACCESS_SECONDS = 900;

    Optional<String> issue(UUID clientId, String secret);
    Optional<UUID> identify(String accessToken);
    boolean withinReadQuota(UUID clientId);
    boolean revoke(UUID clientId, String secret, String accessToken);
}
