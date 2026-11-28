package com.eypasoft.euframe.user.developer.application.port.out;

import com.eypasoft.euframe.user.developer.application.port.in.ManageDeveloperApplications.Application;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DeveloperApplicationStore {
    List<Application> list(long ownerId);
    Optional<Application> register(long ownerId, UUID clientId, String name, byte[] secretHash, int maximum);
    boolean rotate(long ownerId, UUID clientId, byte[] newSecretHash);
    boolean delete(long ownerId, UUID clientId);
    boolean issue(UUID clientId, byte[] secretHash, byte[] accessHash, Instant expiresAt);
    Optional<UUID> identify(byte[] accessHash);
    boolean revoke(UUID clientId, byte[] secretHash, byte[] tokenHash);
    void purgeExpired(int limit);
}
