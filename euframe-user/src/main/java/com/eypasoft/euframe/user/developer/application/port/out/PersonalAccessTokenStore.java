package com.eypasoft.euframe.user.developer.application.port.out;

import com.eypasoft.euframe.user.developer.application.port.in.ManagePersonalAccessTokens.PersonalToken;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface PersonalAccessTokenStore {

    record ActiveOwner(long userId, long tokenVersion, int activeTokenCount) { }

    List<PersonalToken> listActive(long userId);

    Optional<ActiveOwner> lockActiveOwnerAndCountTokens(long userId);

    PersonalToken insert(
            long userId,
            long sessionId,
            String name,
            String tokenPrefix,
            byte[] tokenHash,
            Instant expiresAt
    );

    Optional<Long> deleteAndReturnSessionId(long userId, long tokenId);

    void purgeExpired(int limit);
}
