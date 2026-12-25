package com.eypasoft.euframe.user.developer.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.security.OpaqueCredentials;
import com.eypasoft.euframe.user.developer.application.port.in.ManageDeveloperApplications;
import com.eypasoft.euframe.user.developer.application.port.out.DeveloperApplicationStore;
import com.eypasoft.euframe.user.developer.application.port.out.DeveloperApplicationStore.RotateOutcome;
import com.eypasoft.euframe.user.developer.domain.RedirectUriPolicy;
import com.eypasoft.euframe.user.identity.application.port.in.RefreshSessionUseCase;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/**
 * 开发者 OAuth 2.0 应用生命周期编排服务。
 *
 * <p>支持机密客户端（带 {@code efs_} 密钥 + PKCE）与公开客户端（无密钥，仅 PKCE）；
 * 轮换密钥或删除应用时同步终止该应用下所有活跃的用户授权会话。</p>
 */
@Service
public class DeveloperApplicationService implements ManageDeveloperApplications {

    public static final String SECRET_PREFIX = "efs_";
    private static final int MAX_APPLICATIONS = 10;

    private final DeveloperApplicationStore store;
    private final RefreshSessionUseCase refreshSessions;

    public DeveloperApplicationService(DeveloperApplicationStore store, RefreshSessionUseCase refreshSessions) {
        this.store = store;
        this.refreshSessions = refreshSessions;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Application> list(long ownerId) {
        return store.list(ownerId);
    }

    @Override
    @Transactional
    public Credential register(long ownerId, RegisterCommand command) {
        if (command == null) throw new BusinessException(400, "应用注册参数无效");
        String normalizedName = normalizeName(command.name());
        List<String> redirectUris = RedirectUriPolicy.validateList(command.redirectUris());
        UUID clientId = UUID.randomUUID();
        String secret = command.confidential() ? OpaqueCredentials.issue(SECRET_PREFIX) : null;
        byte[] secretHash = secret == null ? null : OpaqueCredentials.digest(secret);

        Application created = store.register(ownerId, clientId, normalizedName, secretHash, redirectUris, MAX_APPLICATIONS)
                .orElseThrow(() -> new BusinessException(409, "developer.application_limit", "已达到每个账号的应用数量上限"));
        return new Credential(created.clientId(), created.name(), created.confidential(), secret, created.redirectUris(), created.createdAt());
    }

    @Override
    @Transactional
    public Application update(long ownerId, UUID clientId, UpdateCommand command) {
        if (clientId == null || command == null) throw new BusinessException(400, "应用更新参数无效");
        String normalizedName = normalizeName(command.name());
        List<String> redirectUris = RedirectUriPolicy.validateList(command.redirectUris());
        return store.update(ownerId, clientId, normalizedName, redirectUris).orElseThrow(DeveloperApplicationService::missing);
    }

    @Override
    @Transactional
    public Credential rotate(long ownerId, UUID clientId) {
        if (clientId == null) throw missing();
        String secret = OpaqueCredentials.issue(SECRET_PREFIX);
        RotateOutcome outcome = store.rotate(ownerId, clientId, OpaqueCredentials.digest(secret));
        if (outcome == RotateOutcome.NOT_FOUND) throw missing();
        if (outcome == RotateOutcome.PUBLIC_CLIENT) {
            throw new BusinessException(400, "developer.public_client_no_secret", "公开客户端（纯 PKCE 模式）不持有客户端密钥");
        }
        refreshSessions.revokeByApplication(clientId);
        Application app = store.findOwned(ownerId, clientId).orElseThrow(DeveloperApplicationService::missing);
        return new Credential(app.clientId(), app.name(), true, secret, app.redirectUris(), app.createdAt());
    }

    @Override
    @Transactional
    public void delete(long ownerId, UUID clientId) {
        if (clientId == null || store.findOwned(ownerId, clientId).isEmpty()) {
            throw missing();
        }
        refreshSessions.revokeByApplication(clientId);
        if (!store.delete(ownerId, clientId)) {
            throw missing();
        }
    }

    private static String normalizeName(String rawName) {
        if (rawName == null || rawName.isBlank()) {
            throw new BusinessException(400, "developer.invalid_name", "应用名称不能为空");
        }
        String trimmed = rawName.strip();
        if (trimmed.length() > 80) {
            throw new BusinessException(400, "developer.invalid_name", "应用名称不能超过 80 个字符");
        }
        return trimmed;
    }

    private static BusinessException missing() {
        return new BusinessException(404, "developer.application_not_found", "应用不存在");
    }
}
