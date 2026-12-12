package com.eypasoft.euframe.user.developer.application.port.in;

import java.time.Instant;
import java.util.List;

/**
 * 用户个人访问令牌（Personal Access Token）查询、签发与吊销入站端口。
 *
 * <p>令牌主键在对外投影中统一使用十进制字符串，避免 JavaScript 整型精度溢出；
 * 完整明文令牌仅在创建时回显一次。</p>
 */
public interface ManagePersonalAccessTokens {

    record PersonalToken(
            String id,
            String name,
            String tokenPrefix,
            Instant createdAt,
            Instant expiresAt,
            Instant lastUsedAt
    ) { }

    record IssuedPersonalToken(
            String id,
            String name,
            String token,
            String tokenPrefix,
            Instant createdAt,
            Instant expiresAt
    ) {
        @Override
        public String toString() {
            return "IssuedPersonalToken[id=" + id + ", tokenPrefix=" + tokenPrefix + "]";
        }
    }

    record IssueCommand(String name, int expiresInDays) { }

    List<PersonalToken> list(long userId);

    IssuedPersonalToken issue(long userId, IssueCommand command);

    void revoke(long userId, long tokenId);
}
