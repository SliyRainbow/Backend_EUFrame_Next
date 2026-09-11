package com.eypasoft.euframe.config;

import com.eypasoft.euframe.interaction.application.port.out.CommentAuthorDirectoryPort;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

@Component
public class InteractionCommentAuthorAdapter implements CommentAuthorDirectoryPort {
    private final IdentityAccountDirectory accounts;

    public InteractionCommentAuthorAdapter(IdentityAccountDirectory accounts) {
        this.accounts = accounts;
    }

    @Override
    public Map<Long, AuthorSummary> findByIds(Set<Long> userIds) {
        if (userIds == null || userIds.isEmpty()) return Map.of();
        Map<Long, AuthorSummary> result = new LinkedHashMap<>();
        for (IdentityAccountView user : accounts.findByIds(userIds).values()) {
            String displayName = firstNonBlank(user.nickname(), user.username(), "用户" + user.id());
            result.put(user.id(), new AuthorSummary(user.id(), displayName, user.avatar()));
        }
        return Map.copyOf(result);
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) return value.trim();
        }
        return "";
    }
}
