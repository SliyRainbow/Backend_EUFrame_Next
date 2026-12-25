package com.eypasoft.euframe.user.decoration.application;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.user.api.DecorationKind;
import com.eypasoft.euframe.user.decoration.application.port.out.DecorationCatalogPersistencePort;
import com.eypasoft.euframe.user.decoration.application.port.out.PurchasePersistencePort;
import com.eypasoft.euframe.user.decoration.application.port.out.WardrobePersistencePort;
import com.eypasoft.euframe.user.decoration.domain.CatalogItem;
import com.eypasoft.euframe.user.decoration.domain.OwnedItem;
import com.eypasoft.euframe.user.decoration.domain.Purchase;
import com.eypasoft.euframe.user.decoration.domain.WardrobeEntry;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * 装扮三个存储端口的内存实现，共享同一份数据（拥有引用目录、穿戴引用拥有）。
 * 不模拟事务与锁：并发与回滚由真实库上的集成测试覆盖。
 */
final class InMemoryDecorations implements DecorationCatalogPersistencePort, WardrobePersistencePort, PurchasePersistencePort {

    private final Map<Long, CatalogItem> items = new LinkedHashMap<>();
    private final Map<String, OwnedItem> owned = new LinkedHashMap<>();
    private final Map<String, Long> equipped = new HashMap<>();
    private final List<Purchase> purchases = new ArrayList<>();
    private final List<Long> locks = new ArrayList<>();
    private long nextItemId = 1;
    private long nextPurchaseId = 1;

    // ---- 目录

    @Override
    public Optional<CatalogItem> findById(long itemId) {
        return Optional.ofNullable(items.get(itemId));
    }

    @Override
    public PageResult<CatalogItem> findListed(DecorationKind kind, PageWindow page) {
        return page(item -> item.listed() && (kind == null || item.kind() == kind), page);
    }

    @Override
    public PageResult<CatalogItem> findAll(DecorationKind kind, PageWindow page) {
        return page(item -> kind == null || item.kind() == kind, page);
    }

    @Override
    public CatalogItem save(CatalogItem item) {
        CatalogItem saved = item.id() == CatalogItem.UNSAVED_ID ? item.withId(nextItemId++) : item;
        items.put(saved.id(), saved);
        return saved;
    }

    @Override
    public Map<Long, Long> countOwners(Collection<Long> itemIds) {
        Map<Long, Long> counts = new HashMap<>();
        owned.values().stream().filter(item -> itemIds.contains(item.itemId()))
                .forEach(item -> counts.merge(item.itemId(), 1L, Long::sum));
        return counts;
    }

    @Override
    public boolean isReferenced(long itemId) {
        return owned.values().stream().anyMatch(item -> item.itemId() == itemId)
                || purchases.stream().anyMatch(purchase -> purchase.itemId() == itemId);
    }

    @Override
    public void delete(long itemId) {
        items.remove(itemId);
    }

    // ---- 衣柜

    @Override
    public void lock(long userId) {
        locks.add(userId);
    }

    @Override
    public Optional<OwnedItem> findOwned(long userId, long itemId) {
        return Optional.ofNullable(owned.get(key(userId, itemId)));
    }

    @Override
    public void saveOwned(OwnedItem item) {
        owned.put(key(item.userId(), item.itemId()), item);
    }

    @Override
    public List<WardrobeEntry> findWardrobe(long userId) {
        return owned.values().stream().filter(item -> item.userId() == userId)
                .map(item -> new WardrobeEntry(item, items.get(item.itemId()),
                        Long.valueOf(item.itemId()).equals(equipped.get(slot(userId, items.get(item.itemId()).kind())))))
                .sorted(Comparator.comparing((WardrobeEntry entry) -> entry.item().kind())
                        .thenComparing(entry -> entry.owned().acquiredAt(), Comparator.reverseOrder()))
                .toList();
    }

    @Override
    public void equip(long userId, DecorationKind kind, long itemId) {
        if (!owned.containsKey(key(userId, itemId)) || items.get(itemId).kind() != kind) {
            throw new IllegalStateException("equipped item must be owned and fit the slot");
        }
        equipped.put(slot(userId, kind), itemId);
    }

    @Override
    public void unequip(long userId, DecorationKind kind) {
        equipped.remove(slot(userId, kind));
    }

    @Override
    public Map<Long, List<CatalogItem>> findWorn(Collection<Long> userIds, Instant now) {
        Map<Long, List<CatalogItem>> worn = new HashMap<>();
        for (long userId : userIds) {
            for (DecorationKind kind : DecorationKind.values()) {
                Long itemId = equipped.get(slot(userId, kind));
                if (itemId == null || !owned.get(key(userId, itemId)).isActive(now)) continue;
                worn.computeIfAbsent(userId, id -> new ArrayList<>()).add(items.get(itemId));
            }
        }
        return worn;
    }

    // ---- 购买记录

    @Override
    public Optional<Purchase> findByIdempotencyKey(long userId, String idempotencyKey) {
        return purchases.stream()
                .filter(purchase -> purchase.userId() == userId && purchase.idempotencyKey().equals(idempotencyKey))
                .findFirst();
    }

    @Override
    public Purchase save(Purchase purchase) {
        Purchase saved = new Purchase(nextPurchaseId++, purchase.purchaseNo(), purchase.userId(), purchase.itemId(),
                purchase.charge(), purchase.durationDays(), purchase.expiresAt(), purchase.idempotencyKey(),
                purchase.createdAt());
        purchases.add(saved);
        return saved;
    }

    // ---- 断言用

    List<Purchase> purchases() {
        return List.copyOf(purchases);
    }

    List<Long> locks() {
        return List.copyOf(locks);
    }

    Optional<Long> equippedItem(long userId, DecorationKind kind) {
        return Optional.ofNullable(equipped.get(slot(userId, kind)));
    }

    private PageResult<CatalogItem> page(Predicate<CatalogItem> filter, PageWindow page) {
        List<CatalogItem> matching = items.values().stream().filter(filter)
                .sorted(Comparator.comparing(CatalogItem::kind).thenComparingInt(CatalogItem::sortOrder)
                        .thenComparingLong(CatalogItem::id))
                .toList();
        List<CatalogItem> content = matching.stream().skip(page.offset()).limit(page.size()).toList();
        return PageResult.of(content, page, matching.size());
    }

    private static String key(long userId, long itemId) {
        return userId + ":" + itemId;
    }

    private static String slot(long userId, DecorationKind kind) {
        return userId + ":" + kind;
    }
}
