package com.eypasoft.euframe.user.decoration.domain;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.user.api.DecorationKind;
import com.eypasoft.euframe.user.ledger.domain.WalletPrice;

import java.util.Objects;

/**
 * 装扮目录里的一件。种类建好就不变（穿着的装扮按种类占槽位），其余由管理员随时修改；
 * 改价、改时长不影响已经卖出的——到期时刻在购买时就算定了。
 *
 * @param durationDays 一次购买得到的天数，空为永久
 * @param listed       是否在商城里卖；下架后拥有者照常穿戴
 */
public record CatalogItem(
        long id, DecorationKind kind, String name, String description,
        DecorationLook look, WalletPrice price, Integer durationDays,
        boolean listed, int sortOrder
) {

    /** 还没落库的新装扮用它占位。 */
    public static final long UNSAVED_ID = 0L;
    public static final int NAME_MAX_LENGTH = 40;
    public static final int DESCRIPTION_MAX_LENGTH = 200;
    public static final int MAX_DURATION_DAYS = 3650;
    public static final int MAX_SORT_ORDER = 9999;

    public CatalogItem {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(look, "look");
        Objects.requireNonNull(price, "price");
        if (look.kind() != kind) throw new IllegalArgumentException("look of " + look.kind() + " given to " + kind);
        name = name == null ? "" : name.strip();
        if (name.isEmpty()) throw invalid("decoration.name_required", "请填写装扮名称");
        if (name.length() > NAME_MAX_LENGTH) {
            throw invalid("decoration.name_too_long", "装扮名称最多 " + NAME_MAX_LENGTH + " 个字");
        }
        description = description == null || description.isBlank() ? null : description.strip();
        if (description != null && description.length() > DESCRIPTION_MAX_LENGTH) {
            throw invalid("decoration.description_too_long", "简介最多 " + DESCRIPTION_MAX_LENGTH + " 个字");
        }
        if (durationDays != null && (durationDays < 1 || durationDays > MAX_DURATION_DAYS)) {
            throw invalid("decoration.duration_invalid", "时长要在 1 到 " + MAX_DURATION_DAYS + " 天之间，或设为永久");
        }
        if (sortOrder < 0 || sortOrder > MAX_SORT_ORDER) {
            throw invalid("decoration.sort_order_invalid", "排序值要在 0 到 " + MAX_SORT_ORDER + " 之间");
        }
    }

    public boolean isPermanent() {
        return durationDays == null;
    }

    public CatalogItem withId(long newId) {
        return new CatalogItem(newId, kind, name, description, look, price, durationDays, listed, sortOrder);
    }

    private static BusinessException invalid(String code, String message) {
        return new BusinessException(400, code, message);
    }
}
