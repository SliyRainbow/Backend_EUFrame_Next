package com.eypasoft.euframe.commerce.domain;

/**
 * 店铺的生命周期。取值与 {@code ck_merchant_status} 一一对应。
 *
 * <p>放在契约模块：管理后台要按状态筛选店铺、做暂停与关店处置，必须与 commerce 引用同一套取值。</p>
 *
 * <p>状态只由平台处置改变（见 {@link #canBecome}）：暂停与恢复互逆，关店是终态。</p>
 */
public enum MerchantStatus {

    /** 正常经营。 */
    ACTIVE,

    /**
     * 暂停：店铺的商品从货架上撤下、不再接新单、不能改商品；但已经付了款的单仍要发货、处理售后——
     * 买家的钱已经付了，不能因为平台处置店铺而落空。
     */
    SUSPENDED,

    /** 终态。有经营历史的店铺不做物理删除，退出即置此状态；它名下没完成的单由平台处理。 */
    CLOSED;

    /** 平台处置允许的状态迁移：ACTIVE ⇄ SUSPENDED，二者都可以关店，关了就不再变。 */
    public boolean canBecome(MerchantStatus target) {
        return switch (this) {
            case ACTIVE -> target == SUSPENDED || target == CLOSED;
            case SUSPENDED -> target == ACTIVE || target == CLOSED;
            case CLOSED -> false;
        };
    }

    /** 还能不能履约（发货、售后）：暂停的店仍要把已付款的单完成，关闭的店不能。 */
    public boolean canFulfilOrders() {
        return this != CLOSED;
    }
}
