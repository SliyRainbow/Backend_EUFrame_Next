package com.eypasoft.euframe.user.accesspass.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.common.service.BusinessClock;
import com.eypasoft.euframe.user.accesspass.application.port.out.AccessPassPersistencePort;
import com.eypasoft.euframe.user.accesspass.application.port.out.AccountBirthdayPort;
import com.eypasoft.euframe.user.accesspass.domain.AccessPass;
import com.eypasoft.euframe.user.accesspass.domain.PassRating;
import com.eypasoft.euframe.user.api.ContentAccessPassAdministration;
import com.eypasoft.euframe.user.api.ContentAccessPassQuery;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.Period;
import java.util.Optional;

/**
 * 内容与会员通行证：内容侧的热路径查询，以及管理员的授予与撤销。用户自己买在 {@link ContentPassShopService}。
 *
 * <p>{@link #activeMaxRating} 同时识别 {@link PassRating#TEEN}（全年龄会员权益）与 {@link PassRating#ADULT}（成人与会员权益）；
 * 若持证人后续在个人资料中登记了未满 18 周岁的生日，成人权益将在读取时自动降级为 {@code TEEN}，确保未成年人无法访问成人内容。</p>
 */
@Service
public class ContentAccessPassService implements ContentAccessPassQuery, ContentAccessPassAdministration {

    private static final int ADULT_AGE = 18;

    private final AccessPassPersistencePort passes;
    private final IdentityAccountDirectory accounts;
    private final BusinessClock clock;
    private final AccountBirthdayPort birthdays;

    public ContentAccessPassService(AccessPassPersistencePort passes, IdentityAccountDirectory accounts, BusinessClock clock) {
        this(passes, accounts, clock, userId -> Optional.empty());
    }

    @Autowired
    public ContentAccessPassService(
            AccessPassPersistencePort passes,
            IdentityAccountDirectory accounts,
            BusinessClock clock,
            AccountBirthdayPort birthdays
    ) {
        this.passes = passes;
        this.accounts = accounts;
        this.clock = clock;
        this.birthdays = birthdays == null ? (userId -> Optional.empty()) : birthdays;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<String> activeMaxRating(long userId) {
        if (userId <= 0) return Optional.empty();
        Instant now = clock.now();
        return passes.findCurrent(userId)
                .filter(pass -> pass.activeAt(now))
                .map(pass -> {
                    if (pass.rating() == PassRating.ADULT && isKnownMinor(userId)) {
                        return PassRating.TEEN.name();
                    }
                    return pass.rating().name();
                });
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
                .orElseThrow(() -> new BusinessException(400, "content_pass.rating_invalid", "请选择有效的通行证分级（TEEN 或 ADULT）"));
        if (rating.adultsOnly() && isKnownMinor(userId)) {
            throw new BusinessException(403, "content_pass.under_age", "该用户未满 18 周岁，不能授予成人通行证");
        }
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

    private boolean isKnownMinor(long userId) {
        return birthdays.birthdayOf(userId)
                .map(birthday -> Period.between(birthday, clock.today()).getYears() < ADULT_AGE)
                .orElse(false);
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
