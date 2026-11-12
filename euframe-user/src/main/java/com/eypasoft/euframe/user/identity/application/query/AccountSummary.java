package com.eypasoft.euframe.user.identity.application.query;

import com.eypasoft.euframe.user.identity.domain.IdentityAccount;
import com.eypasoft.euframe.common.utils.AvatarUrlNormalizer;

/** Browser-safe account summary; credentials never form part of this projection. */
public record AccountSummary(Long id, String username, String nickname, String avatar) {
    public static AccountSummary from(IdentityAccount account) {
        return new AccountSummary(account.getId(), account.getUsername(), account.getNickname(),
                AvatarUrlNormalizer.normalizeForResponse(account.getAvatar()));
    }
}
