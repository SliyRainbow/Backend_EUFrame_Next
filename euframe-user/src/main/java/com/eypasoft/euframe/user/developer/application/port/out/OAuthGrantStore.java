package com.eypasoft.euframe.user.developer.application.port.out;

import com.eypasoft.euframe.user.developer.application.port.in.ManageOAuthAuthorizations.AuthorizedApplication;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * OAuth 2.0 用户授权同意记录与单次消费授权码（Authorization Code + PKCE）持久化出站端口。
 */
public interface OAuthGrantStore {

    record StoredAuthorizationCode(
            UUID applicationId,
            long userId,
            String redirectUri,
            String codeChallenge,
            Instant expiresAt
    ) { }

    record ActiveUserSnapshot(long userId, long tokenVersion) { }

    boolean hasUserGrant(long userId, UUID applicationId);

    void recordConsentAndIssueCode(
            long userId,
            UUID applicationId,
            byte[] codeHash,
            String redirectUri,
            String codeChallenge,
            Instant expiresAt
    );

    Optional<StoredAuthorizationCode> consumeCode(byte[] codeHash);

    Optional<ActiveUserSnapshot> findActiveUserForGrant(long userId, UUID applicationId);

    void touchUserGrant(long userId, UUID applicationId);

    List<AuthorizedApplication> listAuthorizedApplications(long userId);

    boolean deleteUserGrant(long userId, UUID applicationId);

    void purgeExpiredCodes(int limit);
}
