package com.eypasoft.euframe.user.api;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;

import java.math.BigDecimal;

/**
 * 系统商城装扮目录的后台管理契约。授权（仅 ADMIN）由管理端控制器负责。
 *
 * <p>种类在新建时定下、之后不能改：已经穿在身上的装扮按种类占着槽位。
 * 有人拥有或买过的装扮不能删，只能下架——拥有记录与购买记录都引用着它。</p>
 */
public interface DecorationCatalogAdministration {

    /** 目录（含未上架），按种类、排序值、id 排列。@param kind 空为全部种类 */
    PageResult<CatalogItemView> list(DecorationKind kind, PageWindow page);

    CatalogItemView create(DecorationKind kind, CatalogItemDraft draft);

    /** 改名称、外观、价格、时长、上下架。已经卖出的不受影响：到期时刻在购买时就算定了。 */
    CatalogItemView update(long itemId, CatalogItemDraft draft);

    /** 删除没人拥有、也没人买过的装扮；否则 409，请改为下架。 */
    void delete(long itemId);

    /**
     * 管理员填写的一件装扮。外观字段按种类取用：头像框用 imageUrl，头衔用 titleText + color；
     * 与种类无关的字段忽略。
     *
     * @param pricePoints  积分价，空为不收积分
     * @param priceAmount  余额价（元），空为不收余额；两者至少设一个
     * @param durationDays 一次购买得到的天数，空为永久
     */
    record CatalogItemDraft(
            String name, String description,
            String imageUrl, String titleText, String color,
            Long pricePoints, BigDecimal priceAmount, Integer durationDays,
            boolean listed, int sortOrder
    ) { }

    /** @param ownerCount 拥有它的人数（含已到期的）：大于 0 时只能下架、不能删 */
    record CatalogItemView(
            long id, DecorationKind kind, String name, String description,
            String imageUrl, String titleText, String color,
            Long pricePoints, BigDecimal priceAmount, Integer durationDays,
            boolean listed, int sortOrder, long ownerCount
    ) { }
}
