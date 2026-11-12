package com.eypasoft.euframe.user.identity.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.common.utils.JwtUtil;
import com.eypasoft.euframe.user.identity.application.port.in.QqOAuthUseCase;
import com.eypasoft.euframe.user.identity.application.port.in.RefreshSessionUseCase;
import com.eypasoft.euframe.user.identity.application.port.out.ExternalAccountPersistencePort;
import com.eypasoft.euframe.user.identity.application.port.out.IdentityAccountPersistencePort;
import com.eypasoft.euframe.user.identity.application.port.out.QqIdentityProvider;
import com.eypasoft.euframe.user.identity.application.port.out.QqOAuthTicketStore;
import com.eypasoft.euframe.user.identity.application.query.AccountSummary;
import com.eypasoft.euframe.user.identity.domain.IdentityAccount;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class QqOAuthService implements QqOAuthUseCase {
    private static final String PROVIDER = "QQ";

    private final RuntimeSettingsProvider settings;
    private final QqOAuthTicketStore tickets;
    private final IdentityAccountPersistencePort users;
    private final ExternalAccountPersistencePort externalAccounts;
    private final PasswordEncoder passwords;
    private final JwtUtil jwt;
    private final RefreshSessionUseCase refreshSessions;
    private final QqIdentityProvider identities;

    public QqOAuthService(RuntimeSettingsProvider settings,
                          QqOAuthTicketStore tickets,
                          IdentityAccountPersistencePort users,
                          ExternalAccountPersistencePort externalAccounts,
                          PasswordEncoder passwords,
                          JwtUtil jwt,
                          RefreshSessionUseCase refreshSessions,
                          QqIdentityProvider identities) {
        this.settings = settings;
        this.tickets = tickets;
        this.users = users;
        this.externalAccounts = externalAccounts;
        this.passwords = passwords;
        this.jwt = jwt;
        this.refreshSessions = refreshSessions;
        this.identities = identities;
    }

    @Override
    public String authorizationUrl(String returnTo) {
        RuntimeSettingsProvider.QqOAuthSettings qq = requireConfig();
        String state = opaque();
        tickets.save("oauth:qq:state:" + state, safeReturn(returnTo), Duration.ofMinutes(5));
        return "https://graph.qq.com/oauth2.0/authorize?response_type=code&client_id="
                + encode(qq.appId()) + "&redirect_uri=" + encode(qq.redirectUri()) + "&state=" + encode(state);
    }

    @Override
    public CallbackResult callback(String code, String state) {
        RuntimeSettingsProvider.QqOAuthSettings qq = requireConfig();
        String returnTo = consume("oauth:qq:state:" + state);
        if (returnTo == null || code == null || code.isBlank()) throw authError();
        String openId = identities.exchangeCode(qq, code);
        Long bindingOwner = externalAccounts.findOwner(PROVIDER, openId).orElse(null);
        if (bindingOwner != null) {
            IdentityAccount user = users.findById(bindingOwner).orElseThrow(QqOAuthService::authError);
            if (!Integer.valueOf(1).equals(user.getStatus())) throw authError();
            String handoff = opaque();
            long version = user.getTokenVersion() == null ? 0L : user.getTokenVersion();
            tickets.save("oauth:qq:handoff:" + handoff,
                    state + ":" + user.getId() + ":" + version, Duration.ofMinutes(2));
            return new CallbackResult(returnTo, null, handoff);
        }
        String ticket = opaque();
        tickets.save("oauth:qq:ticket:" + ticket, state + ":" + openId, Duration.ofMinutes(10));
        return new CallbackResult(returnTo, ticket, null);
    }

    /** Exchange under the browser's cookie-mutation lock; the redirect itself never writes session cookies. */
    @Transactional
    @Override
    public LoginResult completeLogin(String ticket, String browserState) {
        requireConfig();
        String[] parts = consumeBoundTicket("oauth:qq:handoff:", ticket, browserState).split(":", -1);
        if (parts.length != 2) throw authError();
        IdentityAccount user = users.lockById(Long.parseLong(parts[0])).orElseThrow(QqOAuthService::authError);
        long version = user.getTokenVersion() == null ? 0L : user.getTokenVersion();
        if (!Integer.valueOf(1).equals(user.getStatus()) || version != Long.parseLong(parts[1])) throw authError();
        return login(user);
    }

    @Transactional
    @Override
    public LoginResult bind(String ticket, String browserState, String account, String password) {
        requireConfig();
        String openId = consumeBoundTicket("oauth:qq:ticket:", ticket, browserState);
        IdentityAccount user = users.lockByLogin(account).orElse(null);
        boolean validPassword = user != null && passwords.matches(password, user.getPassword());
        if (user == null) {
            passwords.matches(password,
                    "$2a$10$0000000000000000000000.0000000000000000000000000000000000000");
        }
        if (!validPassword || !Integer.valueOf(1).equals(user.getStatus())
                || externalAccounts.findOwner(PROVIDER, openId).isPresent()
                || externalAccounts.isBound(user.getId(), PROVIDER)) {
            throw authError();
        }
        try {
            externalAccounts.bind(user.getId(), PROVIDER, openId);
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

    private LoginResult login(IdentityAccount user) {
        long tokenVersion = user.getTokenVersion() == null ? 0L : user.getTokenVersion();
        // QQ 登录/绑定与密码登录同样打开刷新会话（B6）。
        var refresh = refreshSessions.openSession(user.getId(), tokenVersion);
        return new LoginResult(jwt.generateToken(user.getId(), tokenVersion, refresh.sessionId()), AccountSummary.from(user), refresh);
    }

    private String consume(String key) {
        return tickets.consume(key).orElse(null);
    }

    /** Only the initiating browser may consume a ticket; concurrent exchanges have a single winner. */
    private String consumeBoundTicket(String prefix, String ticket, String browserState) {
        if (ticket == null || !ticket.matches("[a-f0-9]{64}") || browserState == null || browserState.isBlank()) throw authError();
        return tickets.consumeBound(prefix + ticket, browserState).orElseThrow(QqOAuthService::authError);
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

}
