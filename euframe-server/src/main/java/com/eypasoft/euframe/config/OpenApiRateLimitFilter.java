package com.eypasoft.euframe.config;

import com.eypasoft.euframe.server.exception.ApiErrorResponses;
import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.common.security.MediaTicketContext;
import com.eypasoft.euframe.common.service.RequestRateLimiter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.NonNull;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * 开放 API（外部 {@code Bearer} 令牌通道）按会话维度的滑动窗口速率保护。
 *
 * <p>媒体内容字节传输（{@link MediaTicketContext}）由下载配额独立监管，不占用常规 JSON 接口的调用预算，
 * 避免音视频 HTTP {@code Range} 分段播放被误伤。</p>
 */
final class OpenApiRateLimitFilter extends OncePerRequestFilter {

    static final int MAX_REQUESTS_PER_MINUTE = 300;
    private static final int WINDOW_SECONDS = 60;

    private final RequestRateLimiter rateLimiter;

    OpenApiRateLimitFilter(RequestRateLimiter rateLimiter) {
        this.rateLimiter = rateLimiter;
    }

    @Override
    protected void doFilterInternal(
            @NonNull HttpServletRequest request,
            @NonNull HttpServletResponse response,
            @NonNull FilterChain filterChain
    ) throws ServletException, IOException {
        if (rateLimiter != null
                && Boolean.TRUE.equals(request.getAttribute(JwtAuthenticationFilter.NATIVE_CLIENT_ATTRIBUTE))
                && request.getAttribute(MediaTicketContext.REQUEST_ATTRIBUTE) == null) {
            Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
            if (authentication != null && authentication.getPrincipal() instanceof AuthenticatedAccount account) {
                String bucketKey = account.getSessionId() != null
                        ? "open-api:session:" + account.getSessionId()
                        : "open-api:user:" + account.getId();
                if (!rateLimiter.tryAcquire(bucketKey, MAX_REQUESTS_PER_MINUTE, WINDOW_SECONDS)) {
                    response.setHeader(HttpHeaders.RETRY_AFTER, Integer.toString(WINDOW_SECONDS));
                    ApiErrorResponses.write(request, response, HttpStatus.TOO_MANY_REQUESTS, "开放接口调用频率超过限额，请稍后重试");
                    return;
                }
            }
        }
        filterChain.doFilter(request, response);
    }
}
