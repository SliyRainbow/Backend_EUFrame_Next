package com.eypasoft.euframe.user.decoration.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.user.api.DecorationKind;
import com.eypasoft.euframe.user.decoration.domain.CatalogItem;
import com.eypasoft.euframe.user.decoration.domain.DecorationLook;
import com.eypasoft.euframe.user.decoration.domain.OwnedItem;
import com.eypasoft.euframe.user.ledger.domain.WalletPrice;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 衣柜与外观：只能穿自己拥有、没到期的，同一种替下旧的；别人看得见头像框与头衔，看不见主题；
 * 过期的不显示、但仍在衣柜里等续费。
 */
class WardrobeServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-04T08:00:00Z");
    private static final long WEARER = 7L;

    private final InMemoryDecorations store = new InMemoryDecorations();
    private final WardrobeService wardrobe = new WardrobeService(store, store, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void wearingAnItemReplacesTheOneOfTheSameKind() {
        CatalogItem sakura = own(frame("樱花", "sakura"), 30);
        CatalogItem stars = own(frame("星河", "stars"), null);

        wardrobe.equip(WEARER, sakura.id());
        Appearance appearance = wardrobe.equip(WEARER, stars.id());

        assertThat(appearance.avatarFrame()).isEqualTo(
                new Appearance.AvatarFrame(stars.id(), "星河", "/api/content/media-assets/9001/content"));
        assertThat(store.equippedItem(WEARER, DecorationKind.AVATAR_FRAME)).contains(stars.id());
        assertThat(store.locks()).containsExactly(WEARER, WEARER);
    }

    @Test
    void onlyOwnedItemsThatHaveNotExpiredCanBeWorn() {
        CatalogItem notMine = frame("樱花", "sakura");
        CatalogItem lapsed = store.save(new CatalogItem(CatalogItem.UNSAVED_ID, DecorationKind.USER_TITLE, "元老", null,
                new DecorationLook.Title("元老", "#c27c00"), new WalletPrice(100L, null), 30, true, 0));
        store.saveOwned(OwnedItem.grant(WEARER, lapsed.id(), 30, NOW.minus(Duration.ofDays(31))));

        assertRefused(() -> wardrobe.equip(WEARER, notMine.id()), 404, "decoration.not_owned");
        assertRefused(() -> wardrobe.equip(WEARER, lapsed.id()), 409, "decoration.expired");
        assertThat(store.equippedItem(WEARER, DecorationKind.USER_TITLE)).isEmpty();
    }

    @Test
    void takingOffEmptiesTheSlotAndIsHarmlessWhenAlreadyEmpty() {
        CatalogItem sakura = own(frame("樱花", "sakura"), 30);
        wardrobe.equip(WEARER, sakura.id());

        assertThat(wardrobe.unequip(WEARER, DecorationKind.AVATAR_FRAME).avatarFrame()).isNull();
        assertThat(wardrobe.unequip(WEARER, DecorationKind.AVATAR_FRAME)).isEqualTo(Appearance.NONE);
    }

    @Test
    void everyoneSeesTheSameFrameAndTitleAndPeopleWearingNothingAreLeftOut() {
        CatalogItem sakura = own(frame("樱花", "sakura"), 30);
        CatalogItem elder = own(store.save(new CatalogItem(CatalogItem.UNSAVED_ID, DecorationKind.USER_TITLE, "元老", null,
                new DecorationLook.Title("元老", "#c27c00"), new WalletPrice(100L, null), null, true, 0)), null);
        wardrobe.equip(WEARER, sakura.id());
        wardrobe.equip(WEARER, elder.id());
        long ownsButWearsNothing = 8L;
        store.saveOwned(OwnedItem.grant(ownsButWearsNothing, elder.id(), null, NOW));

        Appearance worn = wardrobe.appearanceOf(WEARER);
        assertThat(worn.title()).isEqualTo(new Appearance.Title(elder.id(), "元老", "元老", "#c27c00"));
        var appearances = wardrobe.appearancesOf(List.of(WEARER, ownsButWearsNothing, 9L));
        assertThat(appearances).containsOnlyKeys(WEARER);
        assertThat(appearances.get(WEARER)).isEqualTo(worn);
    }

    @Test
    void anExpiredItemIsNotShownButStaysInTheWardrobe() {
        CatalogItem sakura = frame("樱花", "sakura");
        store.saveOwned(OwnedItem.grant(WEARER, sakura.id(), 30, NOW.minus(Duration.ofDays(20))));
        wardrobe.equip(WEARER, sakura.id());

        WardrobeService later = new WardrobeService(store, store, Clock.fixed(NOW.plus(Duration.ofDays(11)), ZoneOffset.UTC));

        assertThat(later.appearanceOf(WEARER)).isEqualTo(Appearance.NONE);
        assertThat(later.wardrobeOf(WEARER)).singleElement().satisfies(item -> {
            assertThat(item.active()).isFalse();
            // 续费之后自动恢复显示
            assertThat(item.equipped()).isTrue();
            assertThat(item.item().imageUrl()).isEqualTo("/api/content/media-assets/9002/content");
        });
    }

    @Test
    void appearancesAreFetchedForAPageOfPeopleAtMost() {
        assertThat(wardrobe.appearancesOf(List.of())).isEmpty();
        List<Long> tooMany = LongStream.rangeClosed(1, WardrobeService.MAX_APPEARANCE_BATCH + 1).boxed().toList();
        assertRefused(() -> wardrobe.appearancesOf(tooMany), 400, "decoration.batch_too_large");
    }

    private CatalogItem frame(String name, String file) {
        return store.save(new CatalogItem(CatalogItem.UNSAVED_ID, DecorationKind.AVATAR_FRAME, name, null,
                new DecorationLook.AvatarFrame(frameImage(file)),
                new WalletPrice(100L, null), 30, true, 0));
    }

    /** 头像框图片：站内媒体资产地址（上传都走统一管线） */
    private static String frameImage(String file) {
        return switch (file) {
            case "stars" -> "/api/content/media-assets/9001/content";
            case "sakura" -> "/api/content/media-assets/9002/content";
            default -> throw new IllegalArgumentException(file);
        };
    }

    private CatalogItem own(CatalogItem item, Integer days) {
        store.saveOwned(OwnedItem.grant(WEARER, item.id(), days, NOW));
        return item;
    }

    private static void assertRefused(Runnable action, int status, String messageKey) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(BusinessException.class, e -> {
            assertThat(e.getCode()).isEqualTo(status);
            assertThat(e.getMessageKey()).isEqualTo(messageKey);
        });
    }
}
