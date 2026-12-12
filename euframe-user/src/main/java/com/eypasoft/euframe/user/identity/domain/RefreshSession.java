package com.eypasoft.euframe.user.identity.domain;

import lombok.Getter;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

/** Refresh credential state; raw verifiers are never retained in this model. */
@Getter
@Setter
public class RefreshSession {
    private Long id;
    private Long userId;
    private Long familyId;
    private UUID applicationId;
    private String refreshSelector;
    private SessionChannel clientChannel = SessionChannel.WEB;
    private String refreshVerifierHash;
    private Long tokenVersion;
    private Instant issuedAt;
    private Instant expiresAt;
    private Instant rotatedAt;
    private Instant revokedAt;
    private Long replacedById;
}
