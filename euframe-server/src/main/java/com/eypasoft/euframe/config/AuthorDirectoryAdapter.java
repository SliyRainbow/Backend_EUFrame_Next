package com.eypasoft.euframe.config;

import com.eypasoft.euframe.common.model.AuthorSummary;
import com.eypasoft.euframe.content.application.port.out.ArticleAuthorPort;
import com.eypasoft.euframe.forum.application.port.out.ForumAuthorDirectoryPort;
import com.eypasoft.euframe.engagement.interaction.application.port.out.CommentAuthorDirectoryPort;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/** One identity projection supplies the three domain-owned author ports. */
@Component
public class AuthorDirectoryAdapter implements ArticleAuthorPort, ForumAuthorDirectoryPort, CommentAuthorDirectoryPort {
    private final IdentityAccountDirectory accounts;

    public AuthorDirectoryAdapter(IdentityAccountDirectory accounts) { this.accounts = accounts; }

    @Override
    public Optional<AuthorSummary> findById(long id) {
        return accounts.findById(id).map(AuthorDirectoryAdapter::summary);
    }

    @Override
    public Map<Long, AuthorSummary> findByIds(Set<Long> ids) {
        if (ids == null || ids.isEmpty()) return Map.of();
        return accounts.findByIds(ids).values().stream()
                .map(AuthorDirectoryAdapter::summary)
                .collect(Collectors.toUnmodifiableMap(AuthorSummary::id, author -> author));
    }

    private static AuthorSummary summary(IdentityAccountView account) {
        return new AuthorSummary(account.id(), account.displayName(), account.avatar(), account.level());
    }
}
