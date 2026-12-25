package com.eypasoft.euframe.user.accesspass.application.port.out;

import com.eypasoft.euframe.user.accesspass.domain.AccessPass;

import java.time.Instant;
import java.util.Optional;

/** 内容通行证的存储端口。只管未撤销的那一条；撤销之后的是历史，不再读回来。 */
public interface AccessPassPersistencePort {

    /**
     * 本事务内独占这个人的通行证，到事务结束为止。授予、撤销、购买都先拿它，读到的当前通行证总是最新的；
     * 同一个人的并发购买（包括带同一个幂等键的重试）在这里排队，后到的看得见先到的结果。
     */
    void lock(long userId);

    /** 未撤销的那一条，可能已到期。 */
    Optional<AccessPass> findCurrent(long userId);

    /** id 为 {@link AccessPass#UNSAVED_ID} 时新开，否则改原行。 */
    AccessPass save(AccessPass pass);

    /** 撤销：这一行成为历史，之后可以再授予新的。 */
    void revoke(long passId, long operatorId, Instant now);
}
