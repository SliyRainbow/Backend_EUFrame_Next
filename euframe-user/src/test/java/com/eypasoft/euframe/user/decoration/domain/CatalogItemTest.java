package com.eypasoft.euframe.user.decoration.domain;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.user.api.DecorationKind;
import com.eypasoft.euframe.user.ledger.domain.WalletPrice;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 目录条目：名称、简介、时长、排序的边界，以及外观必须与种类一致。 */
class CatalogItemTest {

    private static final DecorationLook TITLE = new DecorationLook.Title("元老", "#c27c00");
    private static final WalletPrice PRICE = new WalletPrice(100L, null);

    @Test
    void textIsTrimmedAndABlankDescriptionIsNone() {
        CatalogItem item = item(" 元老 ", "  ", 30, 0);
        assertThat(item.name()).isEqualTo("元老");
        assertThat(item.description()).isNull();
        assertThat(item.isPermanent()).isFalse();
        assertThat(item(" 元老 ", null, null, 0).isPermanent()).isTrue();
    }

    @Test
    void boundsMatchTheTableColumns() {
        assertRejected(() -> item(" ", null, null, 0), "decoration.name_required");
        assertRejected(() -> item("名".repeat(CatalogItem.NAME_MAX_LENGTH + 1), null, null, 0), "decoration.name_too_long");
        assertRejected(() -> item("元老", "介".repeat(CatalogItem.DESCRIPTION_MAX_LENGTH + 1), null, 0),
                "decoration.description_too_long");
        assertRejected(() -> item("元老", null, 0, 0), "decoration.duration_invalid");
        assertRejected(() -> item("元老", null, CatalogItem.MAX_DURATION_DAYS + 1, 0), "decoration.duration_invalid");
        assertRejected(() -> item("元老", null, null, -1), "decoration.sort_order_invalid");
        assertRejected(() -> item("元老", null, null, CatalogItem.MAX_SORT_ORDER + 1), "decoration.sort_order_invalid");
    }

    @Test
    void theLookMustBelongToTheKind() {
        assertThatThrownBy(() -> new CatalogItem(CatalogItem.UNSAVED_ID, DecorationKind.AVATAR_FRAME, "元老", null,
                TITLE, PRICE, null, false, 0)).isInstanceOf(IllegalArgumentException.class);
    }

    private static CatalogItem item(String name, String description, Integer durationDays, int sortOrder) {
        return new CatalogItem(CatalogItem.UNSAVED_ID, DecorationKind.USER_TITLE, name, description, TITLE, PRICE,
                durationDays, true, sortOrder);
    }

    private static void assertRejected(Runnable action, String messageKey) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getMessageKey()).isEqualTo(messageKey));
    }
}
