package com.eypasoft.euframe.user.identity.application.port.out;

import java.time.Duration;
import java.util.Optional;

/** Expiring, single-use OAuth state and browser-bound tickets. */
public interface QqOAuthTicketStore {
    void save(String key, String payload, Duration lifetime);
    Optional<String> consume(String key);
    /** A mismatched browser must leave the ticket available to its owner. */
    Optional<String> consumeBound(String key, String browserState);
}
