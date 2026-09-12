package com.eypasoft.euframe.user.identity.adapter.out.moderation;

import com.eypasoft.euframe.moderation.application.port.out.ReportTargetResolver;
import com.eypasoft.euframe.moderation.application.query.ReportTargetLinks;
import com.eypasoft.euframe.moderation.domain.ReportTargetType;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import org.springframework.stereotype.Component;

import java.util.Collection;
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
        return ReportTargetResolver.index(accounts.findByIds(targetIds).values().stream()
                .map(account -> new ReportTarget(account.id(), account.id(), account.displayName(),
                        ReportTargetLinks.user(account.id()))).toList());
    }
}
