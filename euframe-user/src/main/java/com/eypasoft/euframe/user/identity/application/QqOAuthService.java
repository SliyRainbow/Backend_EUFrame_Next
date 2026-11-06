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
import com.eypasoft.euframe.user.identity.application.port.out.QqIdentityProvider;
import org.springframework.beans.BeanUtils;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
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
    private final QqIdentityProvider identities;

    public QqOAuthService(RuntimeSettingsProvider settings,
                          StringRedisTemplate redis,
                          UserRepository users,
                          ExternalAccountRepository externalAccounts,
                          PasswordEncoder passwords,
                          JwtUtil jwt,
                          RefreshSessionService refreshSessions,
                          QqIdentityProvider identities) {
        this.settings = settings;
        this.redis = redis;
        this.users = users;
        this.externalAccounts = externalAccounts;
        this.passwords = passwords;
        this.jwt = jwt;
        this.refreshSessions = refreshSessions;
        this.identities = identities;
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
        String openId = identities.exchangeCode(qq, code);
        ExternalAccount binding = externalAccounts.findByProviderAndProviderUserId(PROVIDER, openId).orElse(null);
        if (binding != null) {
            User user = users.findById(binding.getUserId()).orElseThrow(QqOAuthService::authError);
            if (!Integer.valueOf(1).equals(user.getStatus())) throw authError();
            String handoff = opaque();
            long version = user.getTokenVersion() == null ? 0L : user.getTokenVersion();
            redis.opsForValue().set("oauth:qq:handoff:" + handoff,
                    state + ":" + user.getId() + ":" + version, Duration.ofMinutes(2));
            return new CallbackResult(returnTo, null, handoff);
        }
        String ticket = opaque();
        redis.opsForValue().set("oauth:qq:ticket:" + ticket, state + ":" + openId, Duration.ofMinutes(10));
        return new CallbackResult(returnTo, ticket, null);
    }

    /** Exchange under the browser's cookie-mutation lock; the redirect itself never writes session cookies. */
    public LoginResult completeLogin(String ticket, String browserState) {
        requireConfig();
        String[] parts = consumeBoundTicket("oauth:qq:handoff:", ticket, browserState).split(":", -1);
        if (parts.length != 2) throw authError();
        User user = users.findById(Long.parseLong(parts[0])).orElseThrow(QqOAuthService::authError);
        long version = user.getTokenVersion() == null ? 0L : user.getTokenVersion();
        if (!Integer.valueOf(1).equals(user.getStatus()) || version != Long.parseLong(parts[1])) throw authError();
        return login(user);
    }

    @Transactional
    public LoginResult bind(String ticket, String browserState, String account, String password) {
        requireConfig();
        String openId = consumeBoundTicket("oauth:qq:ticket:", ticket, browserState);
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

    private LoginResult login(User user) {
        LoginResponse response = new LoginResponse();
        BeanUtils.copyProperties(user, response);
        response.setAvatar(AvatarUrlNormalizer.normalizeForResponse(user.getAvatar()));
        long tokenVersion = user.getTokenVersion() == null ? 0L : user.getTokenVersion();
        // QQ 登录/绑定与密码登录同样打开刷新会话（B6）。
        var refresh = refreshSessions.openSession(user.getId(), tokenVersion);
        return new LoginResult(jwt.generateToken(user.getId(), tokenVersion, refresh.sessionId()), response, refresh);
    }

    private String consume(String key) {
        return redis.opsForValue().getAndDelete(key);
    }

    /** Only the initiating browser may consume a ticket; concurrent exchanges have a single winner. */
    private String consumeBoundTicket(String prefix, String ticket, String browserState) {
        if (ticket == null || !ticket.matches("[a-f0-9]{64}") || browserState == null || browserState.isBlank()) throw authError();
        String key = prefix + ticket;
        String saved = redis.opsForValue().get(key);
        if (saved == null) throw authError();
        int separator = saved.indexOf(':');
        if (separator <= 0 || separator == saved.length() - 1 || !java.security.MessageDigest.isEqual(
                saved.substring(0, separator).getBytes(StandardCharsets.UTF_8), browserState.getBytes(StandardCharsets.UTF_8))) {
            throw authError();
        }
        Long consumed = redis.execute(new org.springframework.data.redis.core.script.DefaultRedisScript<>(
                "if redis.call('get',KEYS[1])==ARGV[1] then return redis.call('del',KEYS[1]) else return 0 end", Long.class),
                java.util.List.of(key), saved);
        if (!Long.valueOf(1).equals(consumed)) throw authError();
        return saved.substring(separator + 1);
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

    private static BusinessException authError() {
        return new BusinessException("QQ 登录验证失败，请重试");
    }

    public record CallbackResult(String returnTo, String ticket, String loginTicket) {}
}
