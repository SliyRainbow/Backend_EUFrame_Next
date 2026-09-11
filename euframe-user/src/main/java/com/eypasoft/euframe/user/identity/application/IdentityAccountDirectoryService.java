package com.eypasoft.euframe.user.identity.application;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.user.growth.application.UserGrowthService;
import com.eypasoft.euframe.common.utils.AvatarUrlNormalizer;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import com.eypasoft.euframe.user.identity.adapter.out.persistence.User;
import com.eypasoft.euframe.user.identity.adapter.out.persistence.UserRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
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

    private final UserRepository users;
    private final UserGrowthService growth;

    public IdentityAccountDirectoryService(
            UserRepository users,
            UserGrowthService growth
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

        Map<Long, UserGrowthService.GrowthAccountSnapshot> growthByUser =
                growth.getAccountSnapshots(ids);
        Map<Long, IdentityAccountView> result = new LinkedHashMap<>();
        for (User user : users.findAllById(ids)) {
            result.put(user.getId(), view(user, growthByUser
                    .getOrDefault(user.getId(), UserGrowthService.GrowthAccountSnapshot.empty())
                    .level()));
        }
        return Map.copyOf(result);
    }

    @Override
    public boolean exists(Long userId) {
        return userId != null && users.existsById(userId);
    }

    @Override
    public PageResult<IdentityAccountView> searchPublic(String keyword, int page, int size) {
        int safePage = Math.max(0, page);
        int safeSize = Math.min(Math.max(1, size), MAX_PAGE_SIZE);
        String normalized = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        Page<User> result = users.searchPublicUsers(
                normalized,
                PageRequest.of(safePage, safeSize, Sort.by(Sort.Direction.DESC, "id"))
        );
        Map<Long, UserGrowthService.GrowthAccountSnapshot> growthByUser =
                growth.getAccountSnapshots(result.getContent().stream().map(User::getId).toList());
        Page<IdentityAccountView> mapped = result.map(user -> view(user, growthByUser
                .getOrDefault(user.getId(), UserGrowthService.GrowthAccountSnapshot.empty())
                .level()));
        return new PageResult<>(mapped.getContent(), mapped.getTotalElements(), mapped.getTotalPages(),
                mapped.getNumber(), mapped.getSize(), mapped.isFirst(), mapped.isLast(), mapped.isEmpty(),
                mapped.getNumberOfElements());
    }

    @Override
    public long count() {
        return users.count();
    }

    private int levelOf(Long userId) {
        return growth.getAccountSnapshot(userId).level();
    }

    private IdentityAccountView view(User user, Integer level) {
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
