package com.eypasoft.euframe.user.developer.application.port.out;

import com.eypasoft.euframe.user.developer.application.port.in.ManageDeveloperApplications.Application;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * OAuth 2.0 开发者应用注册档案与密钥哈希持久化出站端口。
 */
public interface DeveloperApplicationStore {

    enum RotateOutcome {
        ROTATED,
        PUBLIC_CLIENT,
        NOT_FOUND
    }

    record RegisteredClient(
            UUID clientId,
            String name,
            String ownerUsername,
            String ownerNickname,
            boolean confidential,
            byte[] secretHash,
            List<String> redirectUris
    ) { }

    List<Application> list(long ownerId);

    Optional<Application> register(
            long ownerId,
            UUID clientId,
            String name,
            byte[] secretHash,
            List<String> redirectUris,
            int maximum
    );

    Optional<Application> update(long ownerId, UUID clientId, String name, List<String> redirectUris);

    RotateOutcome rotate(long ownerId, UUID clientId, byte[] newSecretHash);

    Optional<Application> findOwned(long ownerId, UUID clientId);

    Optional<RegisteredClient> findActiveClient(UUID clientId);

    boolean delete(long ownerId, UUID clientId);
}
