package com.eypasoft.euframe.user.decoration.adapter.out.persistence;

import com.eypasoft.euframe.user.api.AccountStandingSql;
import com.eypasoft.euframe.user.api.DecorationKind;
import com.eypasoft.euframe.user.decoration.application.port.out.WardrobePersistencePort;
import com.eypasoft.euframe.user.decoration.domain.CatalogItem;
import com.eypasoft.euframe.user.decoration.domain.DecorationLook;
import com.eypasoft.euframe.user.decoration.domain.OwnedItem;
import com.eypasoft.euframe.user.decoration.domain.WardrobeEntry;
import com.eypasoft.euframe.user.ledger.domain.WalletPrice;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 拥有与穿戴的存储端口。写走 JPA；「谁穿着什么」要拼进账号状态判定，用 JDBC。
 */
@Component
class JpaWardrobeStorageAdapter implements WardrobePersistencePort {

    /** 事务级咨询锁，按人分；前缀与别的模块的咨询锁区分开。 */
    private static final String LOCK_SQL = "SELECT 1 FROM pg_advisory_xact_lock(hashtextextended(:key, 0))";
    private static final String LOCK_KEY_PREFIX = "euframe:decoration:wardrobe:";

    /**
     * 穿着且没到期的；封禁账号的整体不展示（判定写在用户契约里，各处共用一份）。
     * 穿戴表按主键 (user_id, kind) 的前缀取，拥有表按主键回查到期时刻。
     */
    private static final String WORN_SQL = """
            SELECT e.user_id,
                   c.id,
                   c.kind,
                   c.name,
                   c.description,
                   c.image_url,
                   c.title_text,
                   c.color,
                   c.price_points,
                   c.price_amount,
                   c.duration_days,
                   c.listed,
                   c.sort_order
            FROM decoration.equipped_item e
            JOIN decoration.owned_item o ON o.user_id = e.user_id AND o.item_id = e.item_id
            JOIN decoration.catalog_item c ON c.id = e.item_id
            WHERE e.user_id IN (:userIds)
              AND (o.expires_at IS NULL OR o.expires_at > :now)
              AND %s
            """.formatted(AccountStandingSql.inGoodStanding("e.user_id"));

    /** 衣柜里的顺序：按种类，同一种里新得到的在前。 */
    private static final Comparator<WardrobeEntry> WARDROBE_ORDER =
            Comparator.comparing((WardrobeEntry entry) -> entry.item().kind())
                    .thenComparing(entry -> entry.owned().acquiredAt(), Comparator.reverseOrder())
                    .thenComparing(entry -> entry.item().id(), Comparator.reverseOrder());

    private final OwnedItemRepository owned;
    private final EquippedItemRepository equipped;
    private final CatalogItemRepository items;
    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;

    @Autowired
    JpaWardrobeStorageAdapter(OwnedItemRepository owned, EquippedItemRepository equipped,
                              CatalogItemRepository items, NamedParameterJdbcTemplate jdbc) {
        this(owned, equipped, items, jdbc, Clock.systemUTC());
    }

    JpaWardrobeStorageAdapter(OwnedItemRepository owned, EquippedItemRepository equipped,
                              CatalogItemRepository items, NamedParameterJdbcTemplate jdbc, Clock clock) {
        this.owned = owned;
        this.equipped = equipped;
        this.items = items;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Override
    public void lock(long userId) {
        jdbc.queryForObject(LOCK_SQL, Map.of("key", LOCK_KEY_PREFIX + userId), Integer.class);
    }

    @Override
    public Optional<OwnedItem> findOwned(long userId, long itemId) {
        return owned.findById(new OwnedItemEntity.OwnedItemId(userId, itemId)).map(OwnedItemEntity::toDomain);
    }

    @Override
    public void saveOwned(OwnedItem item) {
        OwnedItemEntity.OwnedItemId id = new OwnedItemEntity.OwnedItemId(item.userId(), item.itemId());
        OwnedItemEntity entity = owned.findById(id).orElseGet(() -> new OwnedItemEntity(id, item.acquiredAt()));
        entity.apply(item, clock.instant());
        owned.save(entity);
    }

    @Override
    public List<WardrobeEntry> findWardrobe(long userId) {
        List<OwnedItemEntity> rows = owned.findByUser(userId);
        if (rows.isEmpty()) return List.of();
        Map<Long, CatalogItem> catalog = itemsById(rows.stream().map(OwnedItemEntity::getItemId).toList());
        Set<Long> worn = equipped.findByUser(userId).stream()
                .map(EquippedItemEntity::getItemId).collect(Collectors.toSet());
        return rows.stream()
                .map(row -> new WardrobeEntry(row.toDomain(), catalog.get(row.getItemId()), worn.contains(row.getItemId())))
                .sorted(WARDROBE_ORDER)
                .toList();
    }

    @Override
    public void equip(long userId, DecorationKind kind, long itemId) {
        EquippedItemEntity.SlotId slot = new EquippedItemEntity.SlotId(userId, kind);
        EquippedItemEntity entity = equipped.findById(slot).orElseGet(() -> new EquippedItemEntity(slot));
        entity.wear(itemId, clock.instant());
        // The use case reads its resulting appearance via JDBC before committing.
        // JDBC does not trigger Hibernate's AUTO flush; publish the slot change in this transaction.
        equipped.saveAndFlush(entity);
    }

    @Override
    public void unequip(long userId, DecorationKind kind) {
        equipped.deleteById(new EquippedItemEntity.SlotId(userId, kind));
        equipped.flush();
    }

    @Override
    public Map<Long, List<CatalogItem>> findWorn(Collection<Long> userIds, Instant now) {
        if (userIds.isEmpty()) return Map.of();
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("userIds", userIds.stream().distinct().toList())
                .addValue("now", Timestamp.from(now));
        Map<Long, List<CatalogItem>> worn = new HashMap<>();
        jdbc.query(WORN_SQL, params, rs -> {
            long userId = rs.getLong("user_id");
            DecorationKind kind = DecorationKind.valueOf(rs.getString("kind"));
            Long pricePoints = rs.getObject("price_points", Long.class);
            Integer durationDays = rs.getObject("duration_days", Integer.class);
            CatalogItem item = new CatalogItem(
                    rs.getLong("id"),
                    kind,
                    rs.getString("name"),
                    rs.getString("description"),
                    DecorationLook.of(kind, rs.getString("image_url"), rs.getString("title_text"), rs.getString("color")),
                    new WalletPrice(pricePoints, rs.getBigDecimal("price_amount")),
                    durationDays,
                    rs.getBoolean("listed"),
                    rs.getInt("sort_order")
            );
            worn.computeIfAbsent(userId, id -> new ArrayList<>()).add(item);
        });
        return worn;
    }

    private Map<Long, CatalogItem> itemsById(Collection<Long> itemIds) {
        return items.findAllById(itemIds).stream()
                .collect(Collectors.toMap(CatalogItemEntity::getId, CatalogItemEntity::toDomain, (left, right) -> left));
    }
}
