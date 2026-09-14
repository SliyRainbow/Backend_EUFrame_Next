package com.eypasoft.euframe.user.identity.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.common.utils.AvatarUrlNormalizer;
import com.eypasoft.euframe.common.utils.JwtUtil;
import com.eypasoft.euframe.user.identity.adapter.in.web.dto.LoginResponse;
import com.eypasoft.euframe.user.identity.adapter.out.persistence.ExternalAccount;
import com.eypasoft.euframe.user.identity.adapter.out.persistence.User;
import com.eypasoft.euframe.user.identity.adapter.out.persistence.ExternalAccountRepository;
import com.eypasoft.euframe.user.identity.adapter.out.persistence.UserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import org.springframework.beans.BeanUtils;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@Service
public class QqOAuthService {
    private static final String PROVIDER = "QQ";

    private final RuntimeSettingsProvider settings;
    private final StringRedisTemplate redis;
    private final UserRepository users;
    private final ExternalAccountRepository externalAccounts;
    private final PasswordEncoder passwords;
    private final JwtUtil jwt;
    private final RefreshSessionService refreshSessions;
    private final OkHttpClient http;
    private final ObjectMapper json;

    public QqOAuthService(RuntimeSettingsProvider settings,
                          StringRedisTemplate redis,
                          UserRepository users,
                          ExternalAccountRepository externalAccounts,
                          PasswordEncoder passwords,
                          JwtUtil jwt,
                          RefreshSessionService refreshSessions) {
        this.settings = settings;
        this.redis = redis;
        this.users = users;
        this.externalAccounts = externalAccounts;
        this.passwords = passwords;
        this.jwt = jwt;
        this.refreshSessions = refreshSessions;
        this.http = new OkHttpClient();
        this.json = new ObjectMapper();
    }

    public String authorizationUrl(String returnTo) {
        RuntimeSettingsProvider.QqOAuthSettings qq = requireConfig();
        String state = opaque();
        redis.opsForValue().set("oauth:qq:state:" + state, safeReturn(returnTo), Duration.ofMinutes(5));
        return "https://graph.qq.com/oauth2.0/authorize?response_type=code&client_id="
                + encode(qq.appId()) + "&redirect_uri=" + encode(qq.redirectUri()) + "&state=" + encode(state);
    }

    public CallbackResult callback(String code, String state) {
        RuntimeSettingsProvider.QqOAuthSettings qq = requireConfig();
        String returnTo = consume("oauth:qq:state:" + state);
        if (returnTo == null || code == null || code.isBlank()) throw authError();
        String accessToken = fetchToken(qq, code);
        String openId = fetchOpenId(accessToken);
        ExternalAccount binding = externalAccounts.findByProviderAndProviderUserId(PROVIDER, openId).orElse(null);
        if (binding != null) {
            User user = users.findById(binding.getUserId()).orElseThrow(QqOAuthService::authError);
            if (!Integer.valueOf(1).equals(user.getStatus())) throw authError();
            return new CallbackResult(returnTo, null, login(user));
        }
        String ticket = opaque();
        redis.opsForValue().set("oauth:qq:ticket:" + ticket, openId, Duration.ofMinutes(10));
        return new CallbackResult(returnTo, ticket, null);
    }

    @Transactional
    public LoginResult bind(String ticket, String account, String password) {
        requireConfig();
        String openId = consume("oauth:qq:ticket:" + ticket);
        if (openId == null) throw authError();
        User user = users.findByEmail(account).orElseGet(() -> users.findByUsername(account).orElse(null));
        boolean validPassword = user != null && passwords.matches(password, user.getPassword());
        if (user == null) {
            passwords.matches(password,
                    "$2a$10$0000000000000000000000.0000000000000000000000000000000000000");
        }
        if (!validPassword || !Integer.valueOf(1).equals(user.getStatus())
                || externalAccounts.existsByProviderAndProviderUserId(PROVIDER, openId)
                || externalAccounts.existsByUserIdAndProvider(user.getId(), PROVIDER)) {
            throw authError();
        }
        try {
            externalAccounts.saveAndFlush(ExternalAccount.bind(user.getId(), PROVIDER, openId));
        } catch (DataIntegrityViolationException exception) {
            throw authError();
        }
        return login(user);
    }

    private RuntimeSettingsProvider.QqOAuthSettings requireConfig() {
        RuntimeSettingsProvider.QqOAuthSettings qq = settings.qqOAuth();
        if (!qq.configured()) throw new BusinessException(503, "QQ 登录暂不可用");
        return qq;
    }

    private String fetchToken(RuntimeSettingsProvider.QqOAuthSettings qq, String code) {
        HttpUrl url = Objects.requireNonNull(HttpUrl.parse("https://graph.qq.com/oauth2.0/token"))
                .newBuilder()
                .addQueryParameter("grant_type", "authorization_code")
                .addQueryParameter("client_id", qq.appId())
                .addQueryParameter("client_secret", qq.appKey())
                .addQueryParameter("code", code)
                .addQueryParameter("redirect_uri", qq.redirectUri())
                .build();
        String token = parseQuery(get(url)).get("access_token");
        if (token == null || token.isBlank()) throw authError();
        return token;
    }

    private String fetchOpenId(String token) {
        String body = get(Objects.requireNonNull(HttpUrl.parse("https://graph.qq.com/oauth2.0/me"))
                .newBuilder().addQueryParameter("access_token", token).build());
        try {
            int start = body.indexOf('{');
            int end = body.lastIndexOf('}');
            String openId = json.readTree(body.substring(start, end + 1)).path("openid").asText();
            if (openId.isBlank()) throw authError();
            return openId;
        } catch (Exception exception) {
            throw authError();
        }
    }

    private String get(HttpUrl url) {
        try (Response response = http.newCall(new Request.Builder().url(url).get().build()).execute()) {
            if (!response.isSuccessful() || response.body() == null) throw authError();
            return response.body().string();
        } catch (Exception exception) {
            throw authError();
        }
    }

    private LoginResult login(User user) {
        LoginResponse response = new LoginResponse();
        BeanUtils.copyProperties(user, response);
        response.setAvatar(AvatarUrlNormalizer.normalizeForResponse(user.getAvatar()));
        long tokenVersion = user.getTokenVersion() == null ? 0L : user.getTokenVersion();
        // QQ 登录/绑定与密码登录同样打开刷新会话（B6）。
        return new LoginResult(jwt.generateToken(user.getId(), tokenVersion), response,
                refreshSessions.openSession(user.getId(), tokenVersion));
    }

    private String consume(String key) {
        return redis.opsForValue().getAndDelete(key);
    }

    private static String safeReturn(String path) {
        return path != null && path.startsWith("/") && !path.startsWith("//") && !path.contains("\\")
                ? path : "/";
    }

    private static String opaque() {
        return UUID.randomUUID().toString().replace("-", "")
                + UUID.randomUUID().toString().replace("-", "");
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static Map<String, String> parseQuery(String value) {
        Map<String, String> result = new HashMap<>();
        for (String part : value.split("&")) {
            int separator = part.indexOf('=');
            if (separator > 0) {
                result.put(URLDecoder.decode(part.substring(0, separator), StandardCharsets.UTF_8),
                        URLDecoder.decode(part.substring(separator + 1), StandardCharsets.UTF_8));
            }
        }
        return result;
    }

    private static BusinessException authError() {
        return new BusinessException("QQ 登录验证失败，请重试");
    }

    public record CallbackResult(String returnTo, String ticket, LoginResult login) {}
}
