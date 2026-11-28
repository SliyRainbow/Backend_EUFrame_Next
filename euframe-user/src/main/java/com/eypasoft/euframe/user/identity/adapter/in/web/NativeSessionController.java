package com.eypasoft.euframe.user.identity.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.ClientIpResolver;
import com.eypasoft.euframe.common.utils.JwtUtil;
import com.eypasoft.euframe.common.utils.RateLimiter;
import com.eypasoft.euframe.user.identity.application.port.in.AuthenticationUseCase;
import com.eypasoft.euframe.user.identity.application.port.in.RefreshSessionUseCase;
import com.eypasoft.euframe.user.identity.domain.SessionChannel;
import com.eypasoft.euframe.user.identity.adapter.in.web.dto.LoginRequest;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Password-authenticated first-party sessions. Browser cookies are never exchanged for native credentials. */
@RestController
@RequestMapping(value = "/api/v1/auth/native/sessions", consumes = MediaType.APPLICATION_JSON_VALUE)
public class NativeSessionController {
    private final AuthenticationUseCase authentication;
    private final RefreshSessionUseCase sessions;
    private final ClientIpResolver ips;
    private final RateLimiter limiter;
    private final JwtUtil jwt;

    public NativeSessionController(AuthenticationUseCase authentication, RefreshSessionUseCase sessions,
                                   ClientIpResolver ips, RateLimiter limiter, JwtUtil jwt) {
        this.authentication = authentication;
        this.sessions = sessions;
        this.ips = ips;
        this.limiter = limiter;
        this.jwt = jwt;
    }

    public record Tokens(String tokenType, String accessToken, String refreshToken, int expiresIn) {
        @Override public String toString() { return "NativeSessionTokens"; }
    }

    public record Refresh(@NotBlank @Size(max = 129) String refreshToken) {
        @Override public String toString() { return "NativeRefresh"; }
    }

    @PostMapping(produces = "application/json")
    public ResponseEntity<ApiData<Tokens>> login(@Valid @RequestBody LoginRequest request, HttpServletRequest http) {
        PasswordLoginLimit.check(limiter, ips.resolve(http), request.getAccount());
        var login = authentication.loginNative(request.toCommand());
        return tokens(login.token(), login.refresh());
    }

    @PostMapping(value = "/refresh", produces = "application/json")
    public ResponseEntity<ApiData<Tokens>> refresh(@Valid @RequestBody Refresh request, HttpServletRequest http) {
        limitSessionOperation(http);
        var rotated = sessions.rotate(request.refreshToken(), SessionChannel.NATIVE);
        return tokens(jwt.generateNativeToken(rotated.userId(), rotated.tokenVersion(), rotated.next().sessionId()), rotated.next());
    }

    @PostMapping("/revoke")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public ResponseEntity<Void> revoke(@Valid @RequestBody Refresh request, HttpServletRequest http) {
        limitSessionOperation(http);
        sessions.revokeByRefreshToken(request.refreshToken(), SessionChannel.NATIVE);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    private void limitSessionOperation(HttpServletRequest http) {
        if (!limiter.tryAcquire("auth:native:session:" + ips.resolve(http), 60, 60)) throw new BusinessException(429, "会话请求过于频繁");
    }

    private ResponseEntity<ApiData<Tokens>> tokens(String access, RefreshSessionUseCase.IssuedSession refresh) {
        var value = new Tokens("Bearer", access, refresh.cookieValue(), JwtUtil.NATIVE_LIFETIME_SECONDS);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new ApiData<>(value));
    }
}
