package com.eypasoft.euframe.user.accesspass.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.common.service.BusinessClock;
import com.eypasoft.euframe.user.accesspass.application.port.out.AccessPassStoragePort;
import com.eypasoft.euframe.user.accesspass.domain.AccessPass;
import com.eypasoft.euframe.user.accesspass.domain.PassRating;
import com.eypasoft.euframe.user.api.ContentAccessPassAdministration;
import com.eypasoft.euframe.user.api.ContentAccessPassQuery;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Optional;

/**
 * 内容分级通行证：内容侧的热路径查询，以及管理员的授予与撤销。用户自己买在 {@link ContentPassShopService}。
 *
 * <p>{@link #activeMaxRating} 是热路径：内容侧每次解析查看者分级都会调用一次。
 * 刻意不加缓存——这是单行索引查找，而缓存一个授权判定需要在授予/撤销/到期三个时机
 * 保证失效，其中「到期」没有写事件可挂。先保证快而正确，量测到瓶颈再谈缓存。</p>
 *
 * <p>授予与撤销先拿这个人的通行证锁（与购买同一把），不会与一次正在进行的购买互相覆盖。</p>
 */
@Service
public class ContentAccessPassService implements ContentAccessPassQuery, ContentAccessPassAdministration {

    private final AccessPassStoragePort passes;
    private final IdentityAccountDirectory accounts;
    private final BusinessClock clock;

    public ContentAccessPassService(AccessPassStoragePort passes, IdentityAccountDirectory accounts, BusinessClock clock) {
        this.passes = passes;
        this.accounts = accounts;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<String> activeMaxRating(long userId) {
        if (userId <= 0) return Optional.empty();
        Instant now = clock.now();
        return passes.findCurrent(userId)
                .filter(pass -> pass.activeAt(now))
                .filter(pass -> pass.rating() == PassRating.ADULT)
                .map(pass -> pass.rating().name());
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<PassView> findCurrent(long userId) {
        Instant now = clock.now();
        return passes.findCurrent(userId).map(pass -> view(pass, now));
    }

    @Override
    @Transactional
    public PassView grant(long userId, GrantCommand command, AuthenticatedAccount operator) {
        requireAdmin(operator);
        PassRating rating = Optional.ofNullable(command).flatMap(given -> PassRating.parse(given.maxRating()))
                .filter(value -> value == PassRating.ADULT)
                .orElseThrow(() -> new BusinessException(400, "content_pass.rating_invalid", "仅可授予高级通行证"));
        Instant now = clock.now();
        if (command.expiresAt() != null && !command.expiresAt().isAfter(now)) {
            throw new BusinessException(400, "content_pass.expiry_invalid", "通行证到期时间必须晚于当前时间");
        }
        if (accounts.findById(userId).isEmpty()) {
            throw new BusinessException(400, "content_pass.user_not_found", "用户不存在");
        }
        passes.lock(userId);
        AccessPass current = passes.findCurrent(userId).orElse(null);
        AccessPass granted = AccessPass.grantedByAdmin(current, userId, rating, command.expiresAt(), operator.getId(),
                command.note(), now);
        return view(passes.save(granted), now);
    }

    @Override
    @Transactional
    public void revoke(long userId, AuthenticatedAccount operator) {
        requireAdmin(operator);
        passes.lock(userId);
        AccessPass current = passes.findCurrent(userId)
                .orElseThrow(() -> new BusinessException(400, "content_pass.nothing_to_revoke", "该用户没有可撤销的通行证"));
        passes.revoke(current.id(), operator.getId(), clock.now());
    }

    private static void requireAdmin(AuthenticatedAccount operator) {
        if (operator == null || operator.getId() == null || !"ADMIN".equals(operator.getRole())) {
            throw new BusinessException(403, "content_pass.forbidden", "无权管理内容通行证");
        }
    }

    private static PassView view(AccessPass pass, Instant now) {
        return new PassView(pass.id(), pass.userId(), pass.rating().name(), pass.method().name(),
                pass.grantedBy(), pass.grantedAt(), pass.expiresAt(), pass.note(), pass.activeAt(now));
    }
}
