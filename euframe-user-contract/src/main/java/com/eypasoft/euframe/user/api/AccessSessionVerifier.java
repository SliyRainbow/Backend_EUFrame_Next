package com.eypasoft.euframe.user.api;

import com.eypasoft.euframe.common.security.AuthenticatedAccount;

import java.util.Optional;

/**
 * 已签名会话令牌与不透明个人访问令牌的权威生命周期校验端口。
 *
 * <p>每次 HTTP 请求与实时帧校验均以此为准，确保会话撤销、应用解绑或账号改密立即生效。</p>
 */
public interface AccessSessionVerifier {

    /** 个人访问令牌（PAT）固定前缀，用于在不解析 JWT 的前提下分流鉴权路径。 */
    String PERSONAL_TOKEN_PREFIX = "efp_";

    boolean isActive(long userId, long sessionId);

    Optional<AuthenticatedAccount> authenticate(long userId, long sessionId, long tokenVersion);

    /**
     * 校验用户自签发的个人访问令牌（{@code efp_} 前缀）并返回对应的受限原生用户会话身份。
     */
    default Optional<AuthenticatedAccount> authenticatePersonalToken(String rawToken) {
        return Optional.empty();
    }
}
