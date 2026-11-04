package com.eypasoft.euframe.user.accesspass.domain;

import java.time.Instant;
import java.util.Objects;

/** 买下一档套餐会怎样：能买（新开、续期或升级，买完到什么时候），或者不能买以及为什么。 */
public sealed interface PlanOutcome {

    /**
     * @param expiresAt       买完之后的到期时刻，空为永久
     * @param shortensCurrent 升级之后反而比原来那张更早到期：买家会少一段原分级的时间，要他明确同意
     */
    record Available(PassChange change, Instant expiresAt, boolean shortensCurrent) implements PlanOutcome {
        public Available {
            Objects.requireNonNull(change, "change");
            if (shortensCurrent && change != PassChange.UPGRADE) {
                throw new IllegalArgumentException("only an upgrade can cut the current pass short");
            }
        }
    }

    record Unavailable(UnavailableReason reason) implements PlanOutcome {
        public Unavailable {
            Objects.requireNonNull(reason, "reason");
        }
    }
}
