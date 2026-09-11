package com.eypasoft.euframe.user.identity.adapter.out.moderation;

import com.eypasoft.euframe.moderation.application.port.out.ReportTargetResolver;
import com.eypasoft.euframe.moderation.domain.ReportTargetType;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

/**
 * identity 域的举报目标解析：用户本人（头像、简介、持续骚扰等）。
 *
 * 用户被举报时"作者"就是他自己，服务层据此拦下"举报自己"。
 * 这里走已有的只读投影 {@link IdentityAccountDirectory}，不直接碰用户表。
 */
@Component
public class UserReportTargetResolver implements ReportTargetResolver {

    private final IdentityAccountDirectory accounts;

    public UserReportTargetResolver(IdentityAccountDirectory accounts) {
        this.accounts = accounts;
    }

    @Override
    public ReportTargetType targetType() {
        return ReportTargetType.USER;
    }

    @Override
    public Map<Long, ReportTarget> resolve(Collection<Long> targetIds) {
        if (targetIds.isEmpty()) return Map.of();
        Map<Long, ReportTarget> result = new HashMap<>();
        for (IdentityAccountView account : accounts.findByIds(targetIds).values()) {
            long id = account.id();
            result.put(id, new ReportTarget(id, id, displayName(account, id), "/user/" + id));
        }
        return result;
    }

    private static String displayName(IdentityAccountView account, long fallbackId) {
        if (account.nickname() != null && !account.nickname().isBlank()) return account.nickname().trim();
        if (account.username() != null && !account.username().isBlank()) return account.username().trim();
        return "用户" + fallbackId;
    }
}
