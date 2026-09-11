package com.eypasoft.euframe.user.identity.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.user.api.ContentAccessPassAdministration;
import com.eypasoft.euframe.user.api.ContentAccessPassQuery;
import com.eypasoft.euframe.user.identity.adapter.out.persistence.ContentAccessPass;
import com.eypasoft.euframe.user.identity.adapter.out.persistence.ContentAccessPassRepository;
import com.eypasoft.euframe.user.identity.adapter.out.persistence.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Optional;
import java.util.Set;

/**
 * 内容分级通行证。
 *
 * <p>{@link #activeMaxRating} 是热路径：内容侧每次解析查看者分级都会调用一次。
 * 刻意不加缓存——这是单行索引查找，而缓存一个授权判定需要在授予/撤销/到期三个时机
 * 保证失效，其中「到期」没有写事件可挂。先保证快而正确，量测到瓶颈再谈缓存。</p>
 */
@Service
public class ContentAccessPassService implements ContentAccessPassQuery, ContentAccessPassAdministration {

    /** 与 V35 的 ck_content_access_pass_rating 同步；GENERAL 无意义（站点默认已至少 GENERAL）。 */
    private static final Set<String> GRANTABLE_RATINGS = Set.of("TEEN", "MATURE", "ADULT");

    private final ContentAccessPassRepository passes;
    private final UserRepository users;

    public ContentAccessPassService(ContentAccessPassRepository passes, UserRepository users) {
        this.passes = passes;
        this.users = users;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<String> activeMaxRating(long userId) {
        if (userId <= 0) return Optional.empty();
        Instant now = Instant.now();
        return passes.findByUserIdAndRevokedAtIsNull(userId)
                .filter(pass -> pass.activeAt(now))
                .map(ContentAccessPass::getMaxRating);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<PassView> findCurrent(long userId) {
        return passes.findByUserIdAndRevokedAtIsNull(userId).map(this::view);
    }

    @Override
    @Transactional
    public PassView grant(long userId, GrantCommand command, AuthenticatedAccount operator) {
        requireAdmin(operator);
        if (command == null || command.maxRating() == null
                || !GRANTABLE_RATINGS.contains(command.maxRating())) {
            throw new BusinessException("通行证分级必须是 TEEN、MATURE 或 ADULT");
        }
        if (command.expiresAt() != null && !command.expiresAt().isAfter(Instant.now())) {
            throw new BusinessException("通行证到期时间必须晚于当前时间");
        }
        if (!users.existsById(userId)) throw new BusinessException("用户不存在");

        // 已有未撤销记录（含已到期的）时更新原行：uk_content_access_pass_active
        // 只允许一条未撤销记录，插入第二条会被数据库拒绝。
        ContentAccessPass pass = passes.findByUserIdAndRevokedAtIsNull(userId)
                .orElseGet(() -> {
                    ContentAccessPass created = new ContentAccessPass();
                    created.setUserId(userId);
                    return created;
                });
        pass.setMaxRating(command.maxRating());
        pass.setMethod("ADMIN_GRANT");
        pass.setGrantedBy(operator.getId());
        pass.setGrantedAt(Instant.now());
        pass.setExpiresAt(command.expiresAt());
        pass.setNote(normalizedNote(command.note()));
        return view(passes.save(pass));
    }

    @Override
    @Transactional
    public void revoke(long userId, AuthenticatedAccount operator) {
        requireAdmin(operator);
        ContentAccessPass pass = passes.findByUserIdAndRevokedAtIsNull(userId)
                .orElseThrow(() -> new BusinessException("该用户没有可撤销的通行证"));
        pass.setRevokedAt(Instant.now());
        pass.setRevokedBy(operator.getId());
        passes.save(pass);
    }

    private static void requireAdmin(AuthenticatedAccount operator) {
        if (operator == null || !"ADMIN".equals(operator.getRole())) {
            throw new BusinessException(403, "无权管理内容通行证");
        }
    }

    private static String normalizedNote(String note) {
        if (note == null || note.isBlank()) return null;
        String trimmed = note.trim();
        return trimmed.length() > 500 ? trimmed.substring(0, 500) : trimmed;
    }

    private PassView view(ContentAccessPass pass) {
        return new PassView(
                pass.getId(), pass.getUserId(), pass.getMaxRating(), pass.getMethod(),
                pass.getGrantedBy(), pass.getGrantedAt(), pass.getExpiresAt(),
                pass.getNote(), pass.activeAt(Instant.now())
        );
    }
}
