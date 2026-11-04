package com.eypasoft.euframe.commerce.order.domain;

import java.util.List;

/**
 * 订单相关测试的共享夹具。
 *
 * <p>只放「每个测试都要有、但都不关心细节」的东西——典型是收货信息：
 * 订单必须带它才能开单，可几乎没有用例是在测它长什么样。
 * 各文件各写一份常量会让「改一次收货信息校验要改五个文件」。</p>
 */
public final class OrderTestFixtures {

    private OrderTestFixtures() {
    }

    /** 一份合法的收货信息。测收货信息本身的用例请自己构造，不要改这里。 */
    public static Consignee consignee() {
        return new Consignee("阿绫", "13800000000", "浙江省", "杭州市", "西湖区", "文三路 100 号", "310012");
    }

    /** 按真实结算的做法开单：每张单都带收货信息（商户只卖实物）。 */
    public static ShopOrder pendingOrder(String orderNo, long buyerId, long merchantId,
                                         List<OrderLine> lines, String idempotencyKey,
                                         java.time.Instant now) {
        return ShopOrder.create(orderNo, buyerId, merchantId, lines, idempotencyKey, now,
                OrderShipment.of(consignee()), OrderCharges.NONE);
    }
}
