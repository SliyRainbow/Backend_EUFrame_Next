package com.eypasoft.euframe.commerce.application.port.in;

import java.util.List;

/**
 * 售后详情：售后本身、每一步的留痕、发起过的退款。买家、店主、平台看到的是同一份。
 *
 * @param timeline 先发生的在前
 * @param refunds  新的在前
 */
public record AfterSaleDetail(AfterSaleView afterSale, List<AfterSaleEventView> timeline, List<RefundView> refunds) {

    public AfterSaleDetail {
        timeline = List.copyOf(timeline);
        refunds = List.copyOf(refunds);
    }
}
