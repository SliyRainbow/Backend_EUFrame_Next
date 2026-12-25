package com.eypasoft.euframe.user.decoration.application.port.out;

import com.eypasoft.euframe.user.api.DecorationKind;
import com.eypasoft.euframe.user.decoration.domain.CatalogItem;
import com.eypasoft.euframe.user.decoration.domain.OwnedItem;
import com.eypasoft.euframe.user.decoration.domain.WardrobeEntry;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** 拥有与穿戴的存储端口。 */
public interface WardrobePersistencePort {

    /**
     * 本事务内独占这个人的衣柜，到事务结束为止。购买与穿戴都先拿它：同一个人的并发购买
     * （包括带同一个幂等键的重试）在这里排队，后到的能看见先到的结果。
     */
    void lock(long userId);

    Optional<OwnedItem> findOwned(long userId, long itemId);

    /** 新建或覆盖（按 userId + itemId）。 */
    void saveOwned(OwnedItem owned);

    /** 这个人拥有的全部装扮（含已到期的），按种类、得到时刻从新到旧。 */
    List<WardrobeEntry> findWardrobe(long userId);

    /** 把这件装扮穿到它那一种的槽位上，替下原来那件。 */
    void equip(long userId, DecorationKind kind, long itemId);

    void unequip(long userId, DecorationKind kind);

    /**
     * 这些人此刻穿着、且没有到期的装扮。封禁账号的不返回：他们名下的东西整体不展示。
     * 没穿任何装扮的人不在结果里。
     */
    Map<Long, List<CatalogItem>> findWorn(Collection<Long> userIds, Instant now);
}
