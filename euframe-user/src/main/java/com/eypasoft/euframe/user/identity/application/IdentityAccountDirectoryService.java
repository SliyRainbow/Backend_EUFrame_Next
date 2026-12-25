package com.eypasoft.euframe.user.identity.application;

import com.eypasoft.euframe.user.growth.application.query.GrowthAccountSnapshot;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.user.growth.application.port.in.UserGrowthUseCase;
import com.eypasoft.euframe.common.utils.AvatarUrlNormalizer;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import com.eypasoft.euframe.user.identity.domain.IdentityAccount;
import com.eypasoft.euframe.user.identity.application.port.out.IdentityAccountPersistencePort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

@Service
@Transactional(readOnly = true)
public class IdentityAccountDirectoryService implements IdentityAccountDirectory {
    private static final int MAX_PAGE_SIZE = 100;

    private final IdentityAccountPersistencePort users;
    private final UserGrowthUseCase growth;

    public IdentityAccountDirectoryService(
            IdentityAccountPersistencePort users,
            UserGrowthUseCase growth
    ) {
        this.users = users;
        this.growth = growth;
    }

    @Override
    public Optional<IdentityAccountView> findById(Long userId) {
        if (userId == null) return Optional.empty();
        return users.findById(userId).map(user -> view(user, levelOf(userId)));
    }

    @Override
    public Map<Long, IdentityAccountView> findByIds(Collection<Long> userIds) {
        if (userIds == null || userIds.isEmpty()) return Map.of();
        List<Long> ids = userIds.stream().filter(java.util.Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) return Map.of();

        Map<Long, GrowthAccountSnapshot> growthByUser =
                growth.getAccountSnapshots(ids);
        Map<Long, IdentityAccountView> result = new LinkedHashMap<>();
        for (IdentityAccount user : users.findAllById(ids)) {
            result.put(user.getId(), view(user, growthByUser
                    .getOrDefault(user.getId(), GrowthAccountSnapshot.empty())
                    .level()));
        }
        return Map.copyOf(result);
    }

    @Override
    public boolean exists(Long userId) {
        return userId != null && users.existsById(userId);
    }

    @Override
    public boolean isActive(Long userId) {
        return userId != null && users.findById(userId)
                .map(user -> Integer.valueOf(1).equals(user.getStatus()))
                .orElse(false);
    }

    @Override
    public PageResult<IdentityAccountView> searchPublic(String keyword, int page, int size) {
        int safePage = Math.max(0, page);
        int safeSize = Math.min(Math.max(1, size), MAX_PAGE_SIZE);
        String normalized = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        PageResult<IdentityAccount> result = users.searchPublicUsers(
                normalized,
                new PageWindow(safePage, safeSize)
        );
        Map<Long, GrowthAccountSnapshot> growthByUser =
                growth.getAccountSnapshots(result.content().stream().map(IdentityAccount::getId).toList());
        PageResult<IdentityAccountView> mapped = result.map(user -> view(user, growthByUser
                .getOrDefault(user.getId(), GrowthAccountSnapshot.empty())
                .level()));
        return mapped;
    }

    @Override
    public long count() {
        return users.count();
    }

    private int levelOf(Long userId) {
        return growth.getAccountSnapshot(userId).level();
    }

    private IdentityAccountView view(IdentityAccount user, Integer level) {
        return new IdentityAccountView(
                user.getId(),
                user.getUsername(),
                user.getNickname(),
                AvatarUrlNormalizer.normalizeForResponse(user.getAvatar()),
                user.getBio(),
                user.getRole(),
                user.getStatus(),
                user.getTokenVersion(),
                level == null ? 1 : level
        );
    }
}
