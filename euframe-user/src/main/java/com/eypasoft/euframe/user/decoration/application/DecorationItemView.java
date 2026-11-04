package com.eypasoft.euframe.user.decoration.application;

import com.eypasoft.euframe.user.api.DecorationKind;
import com.eypasoft.euframe.user.decoration.domain.CatalogItem;
import com.eypasoft.euframe.user.decoration.domain.DecorationLook;

import java.math.BigDecimal;

/**
 * 商城与衣柜里展示的一件装扮。外观摊平成三个字段，按种类取用：头像框看 imageUrl，
 * 头衔看 titleText + color。
 *
 * @param pricePoints  积分价，空为不收积分
 * @param priceAmount  余额价（元），空为不收余额
 * @param durationDays 一次购买得到的天数，空为永久
 */
public record DecorationItemView(
        long id, DecorationKind kind, String name, String description,
        String imageUrl, String titleText, String color,
        Long pricePoints, BigDecimal priceAmount, Integer durationDays
) {

    public static DecorationItemView of(CatalogItem item) {
        DecorationLook.Fields look = item.look().fields();
        return new DecorationItemView(item.id(), item.kind(), item.name(), item.description(),
                look.imageUrl(), look.titleText(), look.color(),
                item.price().points(), item.price().amount(), item.durationDays());
    }
}
