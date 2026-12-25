package com.eypasoft.euframe.user.developer.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.security.OpaqueCredentials;
import com.eypasoft.euframe.common.service.ScheduledTaskRunner;
import com.eypasoft.euframe.security.JwtUtil;
import com.eypasoft.euframe.user.api.OAuthProtocolAccess;
import com.eypasoft.euframe.user.developer.application.port.in.ManageOAuthAuthorizations;
import com.eypasoft.euframe.user.developer.application.port.out.DeveloperApplicationStore;
import com.eypasoft.euframe.user.developer.application.port.out.DeveloperApplicationStore.RegisteredClient;
import com.eypasoft.euframe.user.developer.application.port.out.OAuthGrantStore;
import com.eypasoft.euframe.user.developer.application.port.out.OAuthGrantStore.ActiveUserSnapshot;
import com.eypasoft.euframe.user.developer.application.port.out.OAuthGrantStore.StoredAuthorizationCode;
import com.eypasoft.euframe.user.developer.domain.PkceChallenge;
import com.eypasoft.euframe.user.identity.application.port.in.RefreshSessionUseCase;
import com.eypasoft.euframe.user.identity.application.port.in.RefreshSessionUseCase.IssuedSession;
import com.eypasoft.euframe.user.identity.application.port.in.RefreshSessionUseCase.RotatedSession;
import io.jsonwebtoken.JwtException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * OAuth 2.0 授权码 + PKCE（{@code S256}）同意签发、令牌交换、刷新轮换与撤销服务。
 */
@Service
public class OAuthAuthorizationService implements ManageOAuthAuthorizations, OAuthProtocolAccess {

    public static final String AUTHORIZATION_CODE_PREFIX = "efc_";
    private static final int AUTHORIZATION_CODE_LENGTH = AUTHORIZATION_CODE_PREFIX.length() + 43;
    private static final int SECRET_LENGTH = DeveloperApplicationService.SECRET_PREFIX.length() + 43;
    private static final Duration CODE_LIFETIME = Duration.ofMinutes(5);
    private static final int MAX_STATE_LENGTH = 512;

    private final DeveloperApplicationStore applications;
    private final OAuthGrantStore grants;
    private final RefreshSessionUseCase refreshSessions;
    private final JwtUtil jwtUtil;
    private final ScheduledTaskRunner taskRunner;

    public OAuthAuthorizationService(
            DeveloperApplicationStore applications,
            OAuthGrantStore grants,
            RefreshSessionUseCase refreshSessions,
            JwtUtil jwtUtil
    ) {
        this(applications, grants, refreshSessions, jwtUtil, Optional.empty());
    }

    @Autowired
    public OAuthAuthorizationService(
            DeveloperApplicationStore applications,
            OAuthGrantStore grants,
            RefreshSessionUseCase refreshSessions,
            JwtUtil jwtUtil,
            Optional<ScheduledTaskRunner> taskRunner
    ) {
        this.applications = applications;
        this.grants = grants;
        this.refreshSessions = refreshSessions;
        this.jwtUtil = jwtUtil;
        this.taskRunner = taskRunner.orElse(null);
    }

    @Override
    @Transactional(readOnly = true)
    public AuthorizationPrompt inspect(long userId, InspectQuery query) {
        if (query == null) throw invalidAuthorizationRequest("授权请求参数缺失");
        RegisteredClient client = verifyAuthorizationParameters(
                query.clientId(),
                query.redirectUri(),
                query.responseType(),
                query.codeChallenge(),
                query.codeChallengeMethod());
        boolean previouslyAuthorized = grants.hasUserGrant(userId, client.clientId());
        return new AuthorizationPrompt(
                client.clientId(),
                client.name(),
                client.ownerUsername(),
                client.ownerNickname(),
                query.redirectUri().strip(),
                previouslyAuthorized);
    }

    @Override
    @Transactional
    public DecisionResult decide(long userId, DecisionCommand command) {
        if (command == null) throw invalidAuthorizationRequest("授权确认参数缺失");
        RegisteredClient client = verifyAuthorizationParameters(
                command.clientId(),
                command.redirectUri(),
                command.responseType(),
                command.codeChallenge(),
                command.codeChallengeMethod());
        String state = validateState(command.state());
        String redirectUri = command.redirectUri().strip();

        Map<String, String> params = new LinkedHashMap<>();
        if (!command.approved()) {
            params.put("error", "access_denied");
            if (state != null) params.put("state", state);
            return new DecisionResult(appendQueryParameters(redirectUri, params));
        }

        String code = OpaqueCredentials.issue(AUTHORIZATION_CODE_PREFIX);
        grants.recordConsentAndIssueCode(
                userId,
                client.clientId(),
                OpaqueCredentials.digest(code),
                redirectUri,
                command.codeChallenge(),
                Instant.now().plus(CODE_LIFETIME));

        params.put("code", code);
        if (state != null) params.put("state", state);
        return new DecisionResult(appendQueryParameters(redirectUri, params));
    }

    @Override
    @Transactional(readOnly = true)
    public List<AuthorizedApplication> listAuthorized(long userId) {
        return grants.listAuthorizedApplications(userId);
    }

    @Override
    @Transactional
    public void revokeAuthorization(long userId, UUID clientId) {
        if (clientId == null) throw new BusinessException(404, "oauth.grant_not_found", "未找到该应用的授权记录");
        boolean existed = grants.deleteUserGrant(userId, clientId);
        refreshSessions.revokeByUserAndApplication(userId, clientId);
        if (!existed) {
            throw new BusinessException(404, "oauth.grant_not_found", "未找到该应用的授权记录");
        }
    }

    @Override
    @Transactional(noRollbackFor = ProtocolRejectionException.class)
    public TokenPair exchangeAuthorizationCode(CodeExchangeCommand command) {
        if (command == null || command.client() == null) throw reject(ProtocolErrorCode.INVALID_REQUEST);
        validateRequestedScope(command.requestedScope());
        RegisteredClient client = authenticateClient(command.client());

        String rawCode = command.code();
        if (rawCode == null || command.redirectUri() == null || command.codeVerifier() == null) {
            throw reject(ProtocolErrorCode.INVALID_REQUEST);
        }
        if (rawCode.length() != AUTHORIZATION_CODE_LENGTH || !rawCode.startsWith(AUTHORIZATION_CODE_PREFIX)) {
            throw reject(ProtocolErrorCode.INVALID_GRANT);
        }

        // 单次原子消费：即使后续 PKCE 或 redirect_uri 校验失败也提交删除，阻断针对单枚授权码的暴力重试。
        StoredAuthorizationCode stored = grants.consumeCode(OpaqueCredentials.digest(rawCode))
                .orElseThrow(() -> reject(ProtocolErrorCode.INVALID_GRANT));
        if (!stored.expiresAt().isAfter(Instant.now())) {
            throw reject(ProtocolErrorCode.INVALID_GRANT);
        }
        if (!client.clientId().equals(stored.applicationId())) {
            throw reject(ProtocolErrorCode.INVALID_GRANT);
        }
        if (!MessageDigest.isEqual(
                stored.redirectUri().getBytes(StandardCharsets.UTF_8),
                command.redirectUri().getBytes(StandardCharsets.UTF_8))) {
            throw reject(ProtocolErrorCode.INVALID_GRANT);
        }
        if (!PkceChallenge.matchesS256(command.codeVerifier(), stored.codeChallenge())) {
            throw reject(ProtocolErrorCode.INVALID_GRANT);
        }

        ActiveUserSnapshot user = grants.findActiveUserForGrant(stored.userId(), client.clientId())
                .orElseThrow(() -> reject(ProtocolErrorCode.INVALID_GRANT));
        IssuedSession refresh = refreshSessions.openApplicationSession(user.userId(), user.tokenVersion(), client.clientId());
        grants.touchUserGrant(user.userId(), client.clientId());
        String access = jwtUtil.generateNativeToken(user.userId(), user.tokenVersion(), refresh.sessionId());
        return new TokenPair(access, refresh.cookieValue(), JwtUtil.NATIVE_LIFETIME_SECONDS, USER_SCOPE);
    }

    @Override
    @Transactional(noRollbackFor = {ProtocolRejectionException.class, BusinessException.class})
    public TokenPair refreshAccessToken(RefreshGrantCommand command) {
        if (command == null || command.client() == null || command.refreshToken() == null || command.refreshToken().isBlank()) {
            throw reject(ProtocolErrorCode.INVALID_REQUEST);
        }
        validateRequestedScope(command.requestedScope());
        RegisteredClient client = authenticateClient(command.client());

        RotatedSession rotated;
        try {
            rotated = refreshSessions.rotateApplicationSession(command.refreshToken(), client.clientId());
        } catch (BusinessException invalidRefresh) {
            throw reject(ProtocolErrorCode.INVALID_GRANT);
        }

        if (grants.findActiveUserForGrant(rotated.userId(), client.clientId()).isEmpty()) {
            refreshSessions.revokeByUserAndApplication(rotated.userId(), client.clientId());
            throw reject(ProtocolErrorCode.INVALID_GRANT);
        }
        grants.touchUserGrant(rotated.userId(), client.clientId());
        String access = jwtUtil.generateNativeToken(rotated.userId(), rotated.tokenVersion(), rotated.next().sessionId());
        return new TokenPair(access, rotated.next().cookieValue(), JwtUtil.NATIVE_LIFETIME_SECONDS, USER_SCOPE);
    }

    @Override
    @Transactional
    public void revokeToken(ClientAuthentication clientAuth, String token) {
        if (clientAuth == null || token == null || token.isBlank()) {
            throw reject(ProtocolErrorCode.INVALID_REQUEST);
        }
        RegisteredClient client = authenticateClient(clientAuth);

        // RFC 7009 §2.2：已认证的客户端可提交 refresh_token 或 access_token；未知或已失效令牌按幂等成功返回。
        if (token.indexOf('.') > 0 && token.indexOf('.') == token.lastIndexOf('.')) {
            refreshSessions.revokeApplicationRefreshToken(token, client.clientId());
            return;
        }
        try {
            JwtUtil.VerifiedToken verified = jwtUtil.verifyToken(token);
            if (JwtUtil.NATIVE_SCOPE.equals(verified.scope())
                    && verified.userId() != null
                    && verified.sessionId() != null
                    && verified.sessionId() > 0) {
                refreshSessions.revokeApplicationAccessSession(verified.userId(), verified.sessionId(), client.clientId());
            }
        } catch (JwtException | IllegalArgumentException ignored) {
            // 过期或非 JWT 令牌按 RFC 7009 幂等忽略
        }
    }

    @Scheduled(fixedDelayString = "${app.oauth.token-cleanup-delay:PT1M}")
    public void purgeExpiredAuthorizationCodes() {
        if (taskRunner == null) {
            grants.purgeExpiredCodes(2000);
            return;
        }
        taskRunner.tryRun("oauth:purge-expired-codes", Duration.ofSeconds(45), () -> grants.purgeExpiredCodes(2000));
    }

    private RegisteredClient verifyAuthorizationParameters(
            UUID clientId,
            String redirectUri,
            String responseType,
            String codeChallenge,
            String codeChallengeMethod
    ) {
        if (clientId == null || redirectUri == null || redirectUri.isBlank()) {
            throw invalidAuthorizationRequest("缺少应用标识或回调地址");
        }
        if (!"code".equals(responseType)) {
            throw invalidAuthorizationRequest("仅支持授权码模式（response_type=code）");
        }
        if (!PkceChallenge.isValidMethod(codeChallengeMethod) || !PkceChallenge.isValidChallenge(codeChallenge)) {
            throw invalidAuthorizationRequest("必须提供有效的 PKCE S256 校验参数（code_challenge / code_challenge_method=S256）");
        }
        RegisteredClient client = applications.findActiveClient(clientId)
                .orElseThrow(() -> invalidAuthorizationRequest("目标应用不存在或已停用"));
        String normalizedRedirect = redirectUri.strip();
        if (!client.redirectUris().contains(normalizedRedirect)) {
            throw invalidAuthorizationRequest("回调地址未在目标应用的白名单中登记，已阻断跳转");
        }
        return client;
    }

    private RegisteredClient authenticateClient(ClientAuthentication auth) {
        if (auth.clientId() == null) throw reject(ProtocolErrorCode.INVALID_CLIENT);
        RegisteredClient client = applications.findActiveClient(auth.clientId())
                .orElseThrow(() -> reject(ProtocolErrorCode.INVALID_CLIENT));
        if (client.confidential()) {
            String secret = auth.clientSecret();
            if (secret == null
                    || secret.length() != SECRET_LENGTH
                    || !secret.startsWith(DeveloperApplicationService.SECRET_PREFIX)
                    || client.secretHash() == null
                    || !MessageDigest.isEqual(OpaqueCredentials.digest(secret), client.secretHash())) {
                throw reject(ProtocolErrorCode.INVALID_CLIENT);
            }
        } else if (auth.clientSecret() != null) {
            throw reject(ProtocolErrorCode.INVALID_CLIENT);
        }
        return client;
    }

    private static void validateRequestedScope(String scope) {
        if (scope != null && !scope.isBlank() && !USER_SCOPE.equals(scope)) {
            throw reject(ProtocolErrorCode.INVALID_SCOPE);
        }
    }

    private static String validateState(String state) {
        if (state == null || state.isEmpty()) return null;
        if (state.length() > MAX_STATE_LENGTH || state.indexOf('\r') >= 0 || state.indexOf('\n') >= 0) {
            throw invalidAuthorizationRequest("state 参数格式非法或超过长度限制");
        }
        return state;
    }

    private static String appendQueryParameters(String baseUri, Map<String, String> params) {
        StringBuilder builder = new StringBuilder(baseUri);
        boolean hasQuery = baseUri.indexOf('?') >= 0;
        for (Map.Entry<String, String> entry : params.entrySet()) {
            if (!hasQuery) {
                builder.append('?');
                hasQuery = true;
            } else if (builder.charAt(builder.length() - 1) != '?' && builder.charAt(builder.length() - 1) != '&') {
                builder.append('&');
            }
            builder.append(URLEncoder.encode(entry.getKey(), StandardCharsets.UTF_8))
                    .append('=')
                    .append(URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8));
        }
        return builder.toString();
    }

    private static BusinessException invalidAuthorizationRequest(String message) {
        return new BusinessException(400, "oauth.invalid_request", message);
    }

    private static ProtocolRejectionException reject(ProtocolErrorCode code) {
        return new ProtocolRejectionException(code);
    }
}
