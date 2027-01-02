package com.eypasoft.euframe.security;

import com.eypasoft.euframe.common.utils.Sha256;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;

/**
 * 生成用于短期浏览去重的访问者标识。
 *
 * <p>已登录用户使用账号 ID；游客使用 {@link ClientIpResolver} 校验可信代理后得到的客户端地址摘要。
 * 摘要避免直接保存原始 IP，同一地址在不同业务域生成相同标识；该标识仅用于去重，不提供身份认证。</p>
 */
@Component
public class ViewerKeyResolver {

    /** 128 位前缀：碰撞概率可忽略，同时让存储列保持短小。 */
    private static final int HASH_PREFIX_LENGTH = 32;

    private final ClientIpResolver clientIpResolver;

    public ViewerKeyResolver(ClientIpResolver clientIpResolver) {
        this.clientIpResolver = clientIpResolver;
    }

    /**
     * @param userId  已登录用户的 ID；游客传 {@code null}
     * @param request 当前请求
     * @return 去重 key；当访问者既未登录、又无法确定客户端地址时返回 {@code null}，
     *         调用方应据此跳过计数而不是退化成「所有人共用一个 key」
     */
    public String resolve(Long userId, HttpServletRequest request) {
        if (userId != null && userId > 0) return "u" + userId;
        if (request == null) return null;

        String clientIp = clientIpResolver.resolve(request);
        if (clientIp == null || clientIp.isBlank()) return null;
        return "ip:" + Sha256.hex(clientIp).substring(0, HASH_PREFIX_LENGTH);
    }
}
