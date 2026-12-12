package com.eypasoft.euframe.user.api;

import java.util.UUID;

/**
 * 标准 OAuth 2.0 协议（RFC 6749 / RFC 7636 / RFC 7009）跨模块令牌交换、刷新与吊销契约。
 *
 * <p>协议传输层（HTTP Basic / 表单编码与错误状态码映射）由服务模块控制器负责；
 * 本接口仅定义与 Web 框架无关的认证入参、签发产物与协议级拒绝原因。</p>
 */
public interface OAuthProtocolAccess {

    String USER_SCOPE = "site:user";

    /**
     * 客户端身份凭据：机密客户端携带 {@code clientSecret}（来自 HTTP Basic），公开客户端仅携带 {@code clientId}。
     */
    record ClientAuthentication(UUID clientId, String clientSecret) {
        @Override
        public String toString() {
            return "ClientAuthentication[clientId=" + clientId + ", confidential=" + (clientSecret != null) + "]";
        }
    }

    record CodeExchangeCommand(
            ClientAuthentication client,
            String code,
            String redirectUri,
            String codeVerifier,
            String requestedScope
    ) { }

    record RefreshGrantCommand(
            ClientAuthentication client,
            String refreshToken,
            String requestedScope
    ) { }

    record TokenPair(
            String accessToken,
            String refreshToken,
            int expiresIn,
            String scope
    ) {
        @Override
        public String toString() {
            return "OAuthTokenPair[expiresIn=" + expiresIn + ", scope=" + scope + "]";
        }
    }

    enum ProtocolErrorCode {
        INVALID_REQUEST,
        INVALID_CLIENT,
        INVALID_GRANT,
        INVALID_SCOPE
    }

    final class ProtocolRejectionException extends RuntimeException {
        private final ProtocolErrorCode errorCode;

        public ProtocolRejectionException(ProtocolErrorCode errorCode) {
            super(errorCode.name());
            this.errorCode = errorCode;
        }

        public ProtocolErrorCode errorCode() {
            return errorCode;
        }
    }

    TokenPair exchangeAuthorizationCode(CodeExchangeCommand command);

    TokenPair refreshAccessToken(RefreshGrantCommand command);

    void revokeToken(ClientAuthentication client, String token);
}
