package com.eypasoft.euframe.user.identity.adapter.in.web.dto;

import com.eypasoft.euframe.user.identity.application.port.in.RefreshSessionUseCase;
import com.eypasoft.euframe.user.identity.domain.SessionChannel;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;

import java.time.Instant;

/** Active interactive login session summary exposed to the authenticated owner. */
public record ActiveSessionResponse(
        @JsonSerialize(using = ToStringSerializer.class) long id,
        @JsonSerialize(using = ToStringSerializer.class) long familyId,
        SessionChannel clientChannel,
        Instant issuedAt,
        Instant expiresAt,
        boolean current
) {
    public static ActiveSessionResponse from(RefreshSessionUseCase.ActiveSession session) {
        return new ActiveSessionResponse(
                session.id(),
                session.familyId(),
                session.clientChannel(),
                session.issuedAt(),
                session.expiresAt(),
                session.current()
        );
    }
}
