package com.eypasoft.euframe.user.developer.application.port.in;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 用户面向第三方或官方客户端的 OAuth 2.0 授权请求审查、同意签发与已授权应用管理端口。
 */
public interface ManageOAuthAuthorizations {

    record InspectQuery(
            UUID clientId,
            String redirectUri,
            String responseType,
            String codeChallenge,
            String codeChallengeMethod
    ) { }

    record AuthorizationPrompt(
            UUID clientId,
            String applicationName,
            String ownerUsername,
            String ownerNickname,
            String redirectUri,
            boolean previouslyAuthorized
    ) { }

    record DecisionCommand(
            UUID clientId,
            String redirectUri,
            String responseType,
            String codeChallenge,
            String codeChallengeMethod,
            String state,
            boolean approved
    ) { }

    record DecisionResult(String redirectTo) { }

    record AuthorizedApplication(
            UUID clientId,
            String applicationName,
            String ownerUsername,
            String ownerNickname,
            Instant authorizedAt,
            Instant lastUsedAt
    ) { }

    AuthorizationPrompt inspect(long userId, InspectQuery query);

    DecisionResult decide(long userId, DecisionCommand command);

    List<AuthorizedApplication> listAuthorized(long userId);

    void revokeAuthorization(long userId, UUID clientId);
}
