package com.eypasoft.euframe.user.developer.application.port.in;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 开发者 OAuth 2.0 应用注册、回调白名单维护与密钥轮换入站端口。
 */
public interface ManageDeveloperApplications {

    record Application(
            UUID clientId,
            String name,
            boolean confidential,
            List<String> redirectUris,
            Instant createdAt
    ) { }

    record Credential(
            UUID clientId,
            String name,
            boolean confidential,
            String clientSecret,
            List<String> redirectUris,
            Instant createdAt
    ) {
        @Override
        public String toString() {
            return "Credential[clientId=" + clientId + ", confidential=" + confidential + "]";
        }
    }

    record RegisterCommand(String name, boolean confidential, List<String> redirectUris) { }

    record UpdateCommand(String name, List<String> redirectUris) { }

    List<Application> list(long ownerId);

    Credential register(long ownerId, RegisterCommand command);

    Application update(long ownerId, UUID clientId, UpdateCommand command);

    Credential rotate(long ownerId, UUID clientId);

    void delete(long ownerId, UUID clientId);
}
