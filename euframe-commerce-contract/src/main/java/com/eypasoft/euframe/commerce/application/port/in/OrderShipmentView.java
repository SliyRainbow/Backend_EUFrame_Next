package com.eypasoft.euframe.commerce.application.port.in;

import java.time.Instant;

/**
 * 订单发货信息的只读投影：送给谁、送到哪、发了没有。
 *
 * <p>买家、商户后台与平台后台都要看这一份——买家查物流、商户照它发货、
 * 平台在纠纷时对账。三方看到的是同一份事实，不另做裁剪。</p>
 *
 * <p>订单在开单那一刻就带上收货信息，没有「还没填地址」的中间态。</p>
 *
 * @param carrier     承运商；未发货时为 null
 * @param trackingNo  运单号；未发货时为 null
 * @param shippedAt   发货时间；未发货时为 null
 * @param confirmedAt 确认收货时间；未确认时为 null
 */
public record OrderShipmentView(
        String receiverName,
        String receiverPhone,
        String province,
        String city,
        String district,
        String detail,
        String postalCode,
        String carrier,
        String trackingNo,
        Instant shippedAt,
        String merchantNote,
        Instant confirmedAt
) {
    /** 是否已发出。等价于 {@code shippedAt != null}，给展示层省一次判空。 */
    public boolean shipped() {
        return shippedAt != null;
    }
}
