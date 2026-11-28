package com.eypasoft.euframe.user.developer.application.port.in;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Owner-facing lifecycle of a registered confidential client. */
public interface ManageDeveloperApplications {
    record Application(UUID clientId, String name, Instant createdAt) { }
    record Credential(UUID clientId, String clientSecret) {
        @Override public String toString() { return "Credential[clientId=" + clientId + "]"; }
    }

    List<Application> list(long ownerId);
    Credential register(long ownerId, String name);
    Credential rotate(long ownerId, UUID clientId);
    void delete(long ownerId, UUID clientId);
}
