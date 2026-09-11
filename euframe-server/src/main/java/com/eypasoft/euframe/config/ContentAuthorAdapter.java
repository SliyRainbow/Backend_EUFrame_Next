package com.eypasoft.euframe.config;

import com.eypasoft.euframe.content.application.port.out.ArticleAuthorPort;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Composition-root projection from the user module into the content public contract. */
@Component
public class ContentAuthorAdapter implements ArticleAuthorPort {
    private final IdentityAccountDirectory accounts;

    public ContentAuthorAdapter(IdentityAccountDirectory accounts) {
        this.accounts = accounts;
    }

    @Override
    public Optional<AuthorSummary> findById(long authorId) {
        return accounts.findById(authorId).map(this::summary);
    }

    @Override
    public Map<Long, AuthorSummary> findByIds(Set<Long> authorIds) {
        if (authorIds == null || authorIds.isEmpty()) return Map.of();
        Map<Long, AuthorSummary> result = new LinkedHashMap<>();
        for (IdentityAccountView user : accounts.findByIds(authorIds).values()) {
            AuthorSummary summary = summary(user);
            result.put(summary.id(), summary);
        }
        return Map.copyOf(result);
    }

    private AuthorSummary summary(IdentityAccountView user) {
        return new AuthorSummary(
                user.id(),
                firstNonBlank(user.nickname(), user.username(), "用户" + user.id()),
                user.avatar()
        );
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) return value.trim();
        }
        return "";
    }
}
