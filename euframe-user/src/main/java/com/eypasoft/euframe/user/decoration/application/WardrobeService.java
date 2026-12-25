package com.eypasoft.euframe.user.decoration.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.user.api.DecorationKind;
import com.eypasoft.euframe.user.decoration.application.port.out.DecorationCatalogPersistencePort;
import com.eypasoft.euframe.user.decoration.application.port.out.WardrobePersistencePort;
import com.eypasoft.euframe.user.decoration.domain.CatalogItem;
import com.eypasoft.euframe.user.decoration.domain.OwnedItem;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 衣柜：拥有哪些装扮、穿上哪件，以及别人看到的样子。 */
@Service
public class WardrobeService {

    /** 一次最多查几个人的装扮：评论区一页、关注列表一页都在这个数以内。 */
    public static final int MAX_APPEARANCE_BATCH = 100;

    private final DecorationCatalogPersistencePort catalog;
    private final WardrobePersistencePort wardrobe;
    private final Clock clock;

    @Autowired
    WardrobeService(DecorationCatalogPersistencePort catalog, WardrobePersistencePort wardrobe) {
        this(catalog, wardrobe, Clock.systemUTC());
    }

    WardrobeService(DecorationCatalogPersistencePort catalog, WardrobePersistencePort wardrobe, Clock clock) {
        this.catalog = catalog;
        this.wardrobe = wardrobe;
        this.clock = clock;
    }

    /** 自己拥有的全部装扮，含已到期的（好续费）。 */
    @Transactional(readOnly = true)
    public List<WardrobeItemView> wardrobeOf(long userId) {
        Instant now = clock.instant();
        return wardrobe.findWardrobe(userId).stream().map(entry -> WardrobeItemView.of(entry, now)).toList();
    }

    /** 穿上一件自己拥有、还没到期的装扮，替下同一种的那件。返回穿好之后的样子。 */
    @Transactional
    public Appearance equip(long userId, long itemId) {
        wardrobe.lock(userId);
        OwnedItem owned = wardrobe.findOwned(userId, itemId).orElseThrow(WardrobeService::notOwned);
        if (!owned.isActive(clock.instant())) {
            throw new BusinessException(409, "decoration.expired", "这件装扮已过期，续费后才能穿戴");
        }
        CatalogItem item = catalog.findById(itemId).orElseThrow(WardrobeService::notOwned);
        wardrobe.equip(userId, item.kind(), itemId);
        return appearanceOf(userId);
    }

    /** 把这一种的槽位空出来。本来就空着也算成功。 */
    @Transactional
    public Appearance unequip(long userId, DecorationKind kind) {
        if (kind == null) throw new BusinessException(400, "decoration.kind_required", "请选择装扮种类");
        wardrobe.lock(userId);
        wardrobe.unequip(userId, kind);
        return appearanceOf(userId);
    }

    /** 这个人此刻穿着的装扮。 */
    @Transactional(readOnly = true)
    public Appearance appearanceOf(long userId) {
        return Appearance.of(wardrobe.findWorn(List.of(userId), clock.instant()).getOrDefault(userId, List.of()));
    }

    /** 这些人此刻穿着的装扮；什么都没穿的人不在结果里。 */
    @Transactional(readOnly = true)
    public Map<Long, Appearance> appearancesOf(Collection<Long> userIds) {
        if (userIds == null || userIds.isEmpty()) return Map.of();
        if (userIds.size() > MAX_APPEARANCE_BATCH) {
            throw new BusinessException(400, "decoration.batch_too_large",
                    "一次最多查询 " + MAX_APPEARANCE_BATCH + " 位用户");
        }
        Map<Long, Appearance> appearances = new HashMap<>();
        wardrobe.findWorn(userIds, clock.instant()).forEach((userId, worn) -> {
            Appearance appearance = Appearance.of(worn);
            if (!appearance.isEmpty()) appearances.put(userId, appearance);
        });
        return appearances;
    }

    private static BusinessException notOwned() {
        return new BusinessException(404, "decoration.not_owned", "你还没有这件装扮");
    }
}
