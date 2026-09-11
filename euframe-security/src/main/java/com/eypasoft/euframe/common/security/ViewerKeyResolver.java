package com.eypasoft.euframe.common.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * 把一次请求归约成一个稳定的「访问者标识」，供浏览计数之类的按日去重使用。
 *
 * <p>登录用户直接用账号 ID；游客退化为客户端 IP 的哈希前缀。</p>
 *
 * <p><b>为什么必须经过 {@link ClientIpResolver}</b>：去重 key 决定「这次访问算不算数」，
 * 因此它同时是一道防刷闸门。早先两个 Controller 各自内联读取 {@code X-Forwarded-For}
 * 的第一段，没有任何可信代理校验 —— 任何匿名客户端每次请求换一个伪造头就能得到全新的
 * key，从而把同一篇作品或帖子的浏览量刷到任意值。论坛热度排序又直接消费浏览量，
 * 于是这个缺口可以被用来操纵首页热榜。这里统一改走 {@code ClientIpResolver}：
 * 只有当请求的直连地址本身在 {@code app.security.trusted-proxies} 名单内时才采信转发头，
 * 否则一律使用 socket 地址。</p>
 *
 * <p><b>为什么哈希而不是存明文 IP</b>：去重标记会落库（{@code content.article_view_dedup}、
 * {@code forum.topic_view_dedup}）并保留两天。明文 IP 属于个人信息，为一个计数功能留存
 * 没有必要。取 SHA-256 的前 32 个十六进制字符（128 位）足以避免碰撞，且不可逆。</p>
 *
 * <p>注意哈希未加盐：同一个 IP 在两张去重表里得到相同的 key。这是有意的取舍 ——
 * 加盐会让轮换密钥时全部已有标记失效，而这些标记的存活期本来就只有两天，
 * 且内容里不含任何可直接识别个人的信息。</p>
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
        return "ip:" + sha256Hex(clientIp).substring(0, HASH_PREFIX_LENGTH);
    }

    private static String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            // SHA-256 是 JDK 必须提供的算法，这里不可能发生。
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }
}
