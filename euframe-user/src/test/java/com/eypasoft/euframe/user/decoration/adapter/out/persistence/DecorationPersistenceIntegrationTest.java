package com.eypasoft.euframe.user.decoration.adapter.out.persistence;

import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import com.eypasoft.euframe.user.api.DecorationKind;
import com.eypasoft.euframe.user.decoration.domain.CatalogItem;
import com.eypasoft.euframe.user.decoration.domain.DecorationLook;
import com.eypasoft.euframe.user.decoration.domain.OwnedItem;
import com.eypasoft.euframe.user.decoration.domain.Purchase;
import com.eypasoft.euframe.user.decoration.domain.WardrobeEntry;
import com.eypasoft.euframe.user.ledger.domain.WalletCharge;
import com.eypasoft.euframe.user.ledger.domain.WalletPrice;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/**
 * 装扮在真实 PostgreSQL 上的持久化语义：目录按种类分页、外观与种类的 CHECK、
 * 一人一件一行的拥有记录、只能穿自己拥有且合槽位的（复合外键）、穿戴查询跳过到期与封禁账号、
 * 购买记录同一个幂等键只一行、卖出过的装扮删不掉。
 */
class DecorationPersistenceIntegrationTest {

    private static final Instant NOW = Instant.parse("2026-10-04T08:00:00Z");
    private static final long WEARER = 9201L;
    private static final long BANNED = 9202L;

    private DecorationPersistence persistence;
    private final List<Long> itemIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        persistence = DecorationPersistence.open(PostgresIntegrationDatabase.dataSource(), Clock.fixed(NOW, ZoneOffset.UTC));
        persistence.createAccount(WEARER, 1);
        persistence.createAccount(BANNED, 0);
    }

    @AfterEach
    void tearDown() {
        persistence.drop(List.of(WEARER, BANNED), itemIds);
        persistence.close();
    }

    @Test
    void theCatalogPagesByKindAndOrderAndKeepsTheKindOnUpdate() {
        CatalogItem second = save(frame("樱花", 2, true));
        CatalogItem first = save(frame("星河", 1, true));
        CatalogItem hidden = save(frame("草稿", 0, false));
        CatalogItem title = save(new CatalogItem(CatalogItem.UNSAVED_ID, DecorationKind.USER_TITLE, "元老", "老朋友",
                new DecorationLook.Title("元老", "#c27c00"), new WalletPrice(100L, new BigDecimal("6.00")), 30, true, 0));

        assertThat(persistence.catalog().findListed(DecorationKind.AVATAR_FRAME, new PageWindow(0, 10)).content())
                .extracting(CatalogItem::id).containsExactly(first.id(), second.id());
        assertThat(persistence.catalog().findAll(DecorationKind.AVATAR_FRAME, new PageWindow(0, 10)).totalElements())
                .isEqualTo(3);
        assertThat(persistence.catalog().findById(title.id())).contains(title);

        CatalogItem revised = persistence.catalog().save(new CatalogItem(hidden.id(), hidden.kind(), "草稿·改", null,
                new DecorationLook.AvatarFrame("https://cdn.example.com/frames/new.png"),
                new WalletPrice(null, new BigDecimal("3.50")), null, true, 5));
        assertThat(persistence.catalog().findById(hidden.id())).contains(revised);
    }

    @Test
    void theTableRefusesALookThatDoesNotFitTheKind() {
        String insert = "INSERT INTO decoration.catalog_item (kind, name, image_url, title_text, color, price_points)"
                + " VALUES (%s, 100)";
        assertThatThrownBy(() -> persistence.jdbc().update(insert.formatted("'USER_TITLE', '头衔', '/api/content/media-assets/9001/content', '元老', '#123456'")))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_catalog_item_look");
        assertThatThrownBy(() -> persistence.jdbc().update(insert.formatted("'USER_TITLE', '头衔', NULL, '元老', '#ABCDEF'")))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_catalog_item_color");
        assertThatThrownBy(() -> persistence.jdbc().update(insert.formatted("'AVATAR_FRAME', '框', 'javascript:alert(1)', NULL, NULL")))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_catalog_item_image_url");
        assertThatThrownBy(() -> persistence.jdbc().update("INSERT INTO decoration.catalog_item (kind, name, title_text, color)"
                + " VALUES ('USER_TITLE', '头衔', '元老', '#123456')"))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_catalog_item_price");
        // 主题不再是装扮（V94）：整站外观由用户自己做，商城只卖头像框与头衔
        assertThatThrownBy(() -> persistence.jdbc().update(insert.formatted("'THEME', '主题', NULL, NULL, '#123456'")))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_catalog_item_kind");
    }

    @Test
    void ownershipIsOneRowPerPersonAndItemAndARenewalUpdatesIt() {
        CatalogItem sakura = save(frame("樱花", 0, true));
        OwnedItem granted = OwnedItem.grant(WEARER, sakura.id(), 30, NOW);
        persistence.wardrobe().saveOwned(granted);
        OwnedItem renewed = granted.renew(30, NOW);
        persistence.wardrobe().saveOwned(renewed);

        assertThat(persistence.wardrobe().findOwned(WEARER, sakura.id())).contains(renewed);
        assertThat(persistence.jdbc().queryForObject("SELECT count(*) FROM decoration.owned_item WHERE user_id = ?",
                Long.class, WEARER)).isEqualTo(1L);
        assertThat(persistence.catalog().countOwners(List.of(sakura.id()))).containsEntry(sakura.id(), 1L);
    }

    @Test
    void theDatabaseOnlyLetsYouWearWhatYouOwnInItsOwnSlot() {
        CatalogItem sakura = save(frame("樱花", 0, true));
        assertThatThrownBy(() -> persistence.jdbc().update("INSERT INTO decoration.equipped_item (user_id, kind, item_id)"
                + " VALUES (?, 'AVATAR_FRAME', ?)", WEARER, sakura.id()))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("fk_equipped_item_owned_item");

        persistence.wardrobe().saveOwned(OwnedItem.grant(WEARER, sakura.id(), null, NOW));
        assertThatThrownBy(() -> persistence.jdbc().update("INSERT INTO decoration.equipped_item (user_id, kind, item_id)"
                + " VALUES (?, 'USER_TITLE', ?)", WEARER, sakura.id()))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("fk_equipped_item_catalog_item");
    }

    @Test
    void wearingReplacesTheSlotAndTakingOffEmptiesIt() {
        CatalogItem sakura = own(save(frame("樱花", 0, true)), WEARER, null);
        CatalogItem stars = own(save(frame("星河", 1, true)), WEARER, null);

        persistence.wardrobe().equip(WEARER, DecorationKind.AVATAR_FRAME, sakura.id());
        persistence.wardrobe().equip(WEARER, DecorationKind.AVATAR_FRAME, stars.id());
        assertThat(persistence.wardrobe().findWorn(List.of(WEARER), NOW).get(WEARER)).containsExactly(stars);

        persistence.wardrobe().unequip(WEARER, DecorationKind.AVATAR_FRAME);
        persistence.wardrobe().unequip(WEARER, DecorationKind.AVATAR_FRAME);
        assertThat(persistence.wardrobe().findWorn(List.of(WEARER), NOW)).isEmpty();
    }

    @Test
    void appearanceProjectionSeesEquipAndUnequipBeforeTheUseCaseTransactionCommits() {
        CatalogItem sakura = own(save(frame("樱花", 0, true)), WEARER, null);
        CatalogItem stars = own(save(frame("星河", 1, true)), WEARER, null);
        var transaction = new TransactionTemplate(persistence.transactions());

        transaction.executeWithoutResult(status -> {
            persistence.wardrobe().lock(WEARER);
            persistence.wardrobe().equip(WEARER, DecorationKind.AVATAR_FRAME, sakura.id());
            assertThat(persistence.wardrobe().findWorn(List.of(WEARER), NOW).get(WEARER)).containsExactly(sakura);
            persistence.wardrobe().equip(WEARER, DecorationKind.AVATAR_FRAME, stars.id());
            assertThat(persistence.wardrobe().findWorn(List.of(WEARER), NOW).get(WEARER)).containsExactly(stars);
        });
        transaction.executeWithoutResult(status -> {
            persistence.wardrobe().lock(WEARER);
            persistence.wardrobe().unequip(WEARER, DecorationKind.AVATAR_FRAME);
            assertThat(persistence.wardrobe().findWorn(List.of(WEARER), NOW)).isEmpty();
            status.setRollbackOnly();
        });
        assertThat(persistence.wardrobe().findWorn(List.of(WEARER), NOW).get(WEARER)).containsExactly(stars);
    }

    @Test
    void wornItemsSkipExpiredOnesAndBannedAccounts() {
        CatalogItem sakura = own(save(frame("樱花", 0, true)), WEARER, null);
        CatalogItem lapsed = save(new CatalogItem(CatalogItem.UNSAVED_ID, DecorationKind.USER_TITLE, "元老", null,
                new DecorationLook.Title("元老", "#c27c00"), new WalletPrice(100L, null), 30, true, 0));
        persistence.wardrobe().saveOwned(OwnedItem.grant(WEARER, lapsed.id(), 30, NOW.minus(Duration.ofDays(31))));
        persistence.wardrobe().equip(WEARER, DecorationKind.AVATAR_FRAME, sakura.id());
        persistence.wardrobe().equip(WEARER, DecorationKind.USER_TITLE, lapsed.id());
        own(sakura, BANNED, null);
        persistence.wardrobe().equip(BANNED, DecorationKind.AVATAR_FRAME, sakura.id());

        assertThat(persistence.wardrobe().findWorn(List.of(WEARER, BANNED), NOW))
                .containsOnlyKeys(WEARER)
                .hasEntrySatisfying(WEARER, worn -> assertThat(worn).containsExactly(sakura));
    }

    @Test
    void theWardrobeListsEverythingOwnedAndMarksWhatIsWorn() {
        CatalogItem sakura = own(save(frame("樱花", 0, true)), WEARER, 30);
        CatalogItem elder = own(save(new CatalogItem(CatalogItem.UNSAVED_ID, DecorationKind.USER_TITLE, "元老", null,
                new DecorationLook.Title("元老", "#c27c00"), new WalletPrice(100L, null), null, false, 0)), WEARER, null);
        persistence.wardrobe().equip(WEARER, DecorationKind.USER_TITLE, elder.id());

        assertThat(persistence.wardrobe().findWardrobe(WEARER))
                .extracting(entry -> entry.item().id(), WardrobeEntry::equipped)
                .containsExactly(tuple(sakura.id(), false), tuple(elder.id(), true));
    }

    @Test
    void aPurchaseIsInsertOnlyAndAKeyIsUsedOnce() {
        CatalogItem sakura = own(save(frame("樱花", 0, true)), WEARER, 30);
        Purchase saved = persistence.purchases().save(new Purchase(Purchase.UNSAVED_ID, "D20261004080000abcd1234",
                WEARER, sakura.id(), WalletCharge.ofPoints(500), 30, NOW.plus(Duration.ofDays(30)), "key-1", NOW));

        assertThat(persistence.purchases().findByIdempotencyKey(WEARER, "key-1")).contains(saved);
        assertThat(persistence.purchases().findByIdempotencyKey(WEARER, "key-2")).isEmpty();
        assertThatThrownBy(() -> persistence.purchases().save(new Purchase(Purchase.UNSAVED_ID, "D20261004080000ffff0000",
                WEARER, sakura.id(), WalletCharge.ofPoints(500), 30, null, "key-1", NOW)))
                .hasStackTraceContaining("uk_purchase_idempotency");
        assertThatThrownBy(() -> persistence.jdbc().update("INSERT INTO decoration.purchase (purchase_no, user_id, item_id,"
                + " payment_method, paid_points, paid_amount, idempotency_key) VALUES ('D1', ?, ?, 'POINTS', 5, 1.00, 'k')",
                WEARER, sakura.id()))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_purchase_paid");
    }

    @Test
    void anItemSomebodyOwnsCannotBeDeleted() {
        CatalogItem sold = own(save(frame("樱花", 0, true)), WEARER, null);
        CatalogItem unsold = save(frame("星河", 1, false));

        assertThat(persistence.catalog().isReferenced(sold.id())).isTrue();
        assertThat(persistence.catalog().isReferenced(unsold.id())).isFalse();
        assertThatThrownBy(() -> persistence.catalog().delete(sold.id()))
                .hasStackTraceContaining("fk_owned_item_catalog_item");
        persistence.catalog().delete(unsold.id());
        assertThat(persistence.catalog().findById(unsold.id())).isEmpty();
    }

    @Test
    void theWardrobeLockIsHeldUntilTheTransactionEnds() {
        new TransactionTemplate(persistence.transactions()).executeWithoutResult(status -> {
            persistence.wardrobe().lock(WEARER);
            // 同一个会话里咨询锁可重入，要换一个连接才看得出别人拿不到
            assertThat(lockableFromAnotherSession(WEARER)).isFalse();
            assertThat(lockableFromAnotherSession(BANNED)).isTrue();
        });
        assertThat(lockableFromAnotherSession(WEARER)).isTrue();
    }

    /** 在一个不参与当前事务的新连接上试着拿这个人的衣柜锁（自动提交，拿到即放）。 */
    private static boolean lockableFromAnotherSession(long userId) {
        try (Connection other = PostgresIntegrationDatabase.dataSource().getConnection();
             PreparedStatement statement = other.prepareStatement(
                     "SELECT pg_try_advisory_xact_lock(hashtextextended(?, 0))")) {
            statement.setString(1, "euframe:decoration:wardrobe:" + userId);
            try (ResultSet result = statement.executeQuery()) {
                result.next();
                return result.getBoolean(1);
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private CatalogItem save(CatalogItem item) {
        CatalogItem saved = persistence.catalog().save(item);
        itemIds.add(saved.id());
        return saved;
    }

    private CatalogItem own(CatalogItem item, long userId, Integer days) {
        persistence.wardrobe().saveOwned(OwnedItem.grant(userId, item.id(), days, NOW));
        return item;
    }

    private static CatalogItem frame(String name, int sortOrder, boolean listed) {
        return new CatalogItem(CatalogItem.UNSAVED_ID, DecorationKind.AVATAR_FRAME, name, null,
                new DecorationLook.AvatarFrame("/api/content/media-assets/" + (900 + sortOrder) + "/content"),
                new WalletPrice(500L, null), 30, listed, sortOrder);
    }
}
