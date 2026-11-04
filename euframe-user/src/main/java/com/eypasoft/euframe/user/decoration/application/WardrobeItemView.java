package com.eypasoft.euframe.user.decoration.application;

import com.eypasoft.euframe.user.decoration.domain.WardrobeEntry;

import java.time.Instant;

/**
 * 衣柜里的一件。
 *
 * @param expiresAt 到期时刻，空为永久
 * @param active    此刻还能不能穿；过期的仍列出来，好让人续费
 * @param equipped  是不是穿在槽位上。过期的可能仍是 true：续费之后自动恢复显示
 */
public record WardrobeItemView(
        DecorationItemView item, Instant acquiredAt, Instant expiresAt, boolean active, boolean equipped
) {

    static WardrobeItemView of(WardrobeEntry entry, Instant now) {
        return new WardrobeItemView(DecorationItemView.of(entry.item()), entry.owned().acquiredAt(),
                entry.owned().expiresAt(), entry.owned().isActive(now), entry.equipped());
    }
}
