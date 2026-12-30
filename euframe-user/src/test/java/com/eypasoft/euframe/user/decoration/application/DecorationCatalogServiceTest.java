package com.eypasoft.euframe.user.decoration.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.user.api.DecorationCatalogAdministration.CatalogItemDraft;
import com.eypasoft.euframe.user.api.DecorationCatalogAdministration.CatalogItemView;
import com.eypasoft.euframe.user.api.DecorationKind;
import com.eypasoft.euframe.user.decoration.domain.CatalogItem;
import com.eypasoft.euframe.user.decoration.domain.DecorationLook;
import com.eypasoft.euframe.user.decoration.domain.OwnedItem;
import com.eypasoft.euframe.user.ledger.domain.WalletPrice;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/** 后台管理目录：种类建好不变，列表带拥有人数，只能删没上架、没卖出过的。 */
class DecorationCatalogServiceTest {

    private final InMemoryDecorations store = new InMemoryDecorations();
    private final DecorationCatalogService catalog = new DecorationCatalogService(store);

    @Test
    void anItemIsCreatedWithTheLookOfItsKind() {
        CatalogItemView created = catalog.create(DecorationKind.USER_TITLE,
                draft("元老", "/api/v1/media/9001/content", "元老", "#C27C00", false));

        assertThat(created.kind()).isEqualTo(DecorationKind.USER_TITLE);
        assertThat(created.titleText()).isEqualTo("元老");
        assertThat(created.color()).isEqualTo("#c27c00");
        // 与种类无关的字段不落库
        assertThat(created.imageUrl()).isNull();
        assertThat(created.pricePoints()).isEqualTo(100L);
        assertThat(created.priceAmount()).isNull();
        assertThat(created.ownerCount()).isZero();
    }

    @Test
    void createAndUpdateRejectBalancePricingAndListNullsLegacyPriceAmount() {
        CatalogItemView created = catalog.create(DecorationKind.USER_TITLE,
                draft("元老", null, "元老", "#c27c00", true));

        assertRefused(() -> catalog.create(DecorationKind.USER_TITLE,
                        new CatalogItemDraft("余额头衔", null, null, "余额", "#c27c00", 100L, new BigDecimal("6.00"), 30, true, 0)),
                400, "wallet.payment_method_unavailable");
        assertRefused(() -> catalog.create(DecorationKind.USER_TITLE,
                        new CatalogItemDraft("纯余额头衔", null, null, "余额", "#c27c00", null, new BigDecimal("6.00"), 30, true, 0)),
                400, "wallet.payment_method_unavailable");
        assertRefused(() -> catalog.update(created.id(),
                        new CatalogItemDraft("改余额", null, null, "元老", "#c27c00", 100L, new BigDecimal("6.00"), 30, true, 0)),
                400, "wallet.payment_method_unavailable");

        store.save(new CatalogItem(CatalogItem.UNSAVED_ID, DecorationKind.USER_TITLE, "遗留头衔", null,
                new DecorationLook.Title("遗留", "#c27c00"), new WalletPrice(200L, new BigDecimal("9.90")), 30, true, 1));
        assertThat(catalog.list(DecorationKind.USER_TITLE, new PageWindow(0, 10)).content())
                .allSatisfy(item -> assertThat(item.priceAmount()).isNull());
    }

    @Test
    void anUpdateKeepsTheKind() {
        CatalogItemView frame = catalog.create(DecorationKind.AVATAR_FRAME,
                draft("樱花", "/api/v1/media/9002/content", null, null, true));

        CatalogItemView updated = catalog.update(frame.id(),
                draft("樱花·改", "/api/v1/media/9003/content", "试图改成头衔", "#1b5e20", false));

        assertThat(updated.kind()).isEqualTo(DecorationKind.AVATAR_FRAME);
        assertThat(updated.name()).isEqualTo("樱花·改");
        assertThat(updated.imageUrl()).isEqualTo("/api/v1/media/9003/content");
        assertThat(updated.titleText()).isNull();
        assertThat(updated.color()).isNull();
        assertThat(updated.listed()).isFalse();
        assertRefused(() -> catalog.update(999L, draft("x", "/api/v1/media/9004/content", null, null, false)),
                404, "decoration.item_not_found");
    }

    @Test
    void theListShowsHowManyPeopleOwnEachItem() {
        CatalogItemView elder = catalog.create(DecorationKind.USER_TITLE, draft("元老", null, "元老", "#c27c00", true));
        catalog.create(DecorationKind.USER_TITLE, draft("新人", null, "新人", "#1565c0", true));
        store.saveOwned(OwnedItem.grant(7L, elder.id(), null, Instant.EPOCH));
        store.saveOwned(OwnedItem.grant(8L, elder.id(), null, Instant.EPOCH));

        assertThat(catalog.list(DecorationKind.USER_TITLE, new PageWindow(0, 10)).content())
                .extracting(CatalogItemView::name, CatalogItemView::ownerCount)
                .containsExactly(tuple("元老", 2L), tuple("新人", 0L));
    }

    @Test
    void onlyAnUnlistedItemNobodyBoughtCanBeDeleted() {
        CatalogItemView listed = catalog.create(DecorationKind.USER_TITLE, draft("元老", null, "元老", "#c27c00", true));
        CatalogItemView sold = catalog.create(DecorationKind.USER_TITLE, draft("新人", null, "新人", "#1565c0", false));
        CatalogItemView draftOnly = catalog.create(DecorationKind.USER_TITLE, draft("草稿", null, "草稿", "#000000", false));
        store.saveOwned(OwnedItem.grant(7L, sold.id(), null, Instant.EPOCH));

        assertRefused(() -> catalog.delete(listed.id()), 409, "decoration.item_listed");
        assertRefused(() -> catalog.delete(sold.id()), 409, "decoration.item_in_use");
        catalog.delete(draftOnly.id());
        assertThat(store.findById(draftOnly.id())).isEmpty();
        assertRefused(() -> catalog.delete(draftOnly.id()), 404, "decoration.item_not_found");
    }

    private static CatalogItemDraft draft(String name, String imageUrl, String titleText, String color, boolean listed) {
        return new CatalogItemDraft(name, null, imageUrl, titleText, color, 100L, null, 30, listed, 0);
    }

    private static void assertRefused(Runnable action, int status, String messageKey) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(BusinessException.class, e -> {
            assertThat(e.getStatus()).isEqualTo(status);
            assertThat(e.getMessageKey()).isEqualTo(messageKey);
        });
    }
}
