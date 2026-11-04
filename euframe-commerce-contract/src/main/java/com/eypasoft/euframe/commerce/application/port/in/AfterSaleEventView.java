package com.eypasoft.euframe.commerce.application.port.in;

import com.eypasoft.euframe.commerce.domain.AfterSaleStatus;
import com.eypasoft.euframe.commerce.domain.RefundProgress;

import java.time.Instant;

/**
 * 售后的一步：谁、从哪个状态到哪个状态、说了什么。
 *
 * @param from           申请本身为 null；退款中途的进展不换状态，from 与 to 都是退款中
 * @param actor          BUYER / MERCHANT / ADMIN / SYSTEM
 * @param refundProgress 退款中途的进展（重新发起、没退成、结果不明）；换了状态的记录为 null
 */
public record AfterSaleEventView(AfterSaleStatus from, AfterSaleStatus to, String actor, Long actorId, String note,
                                 RefundProgress refundProgress, Instant createdAt) {
}
