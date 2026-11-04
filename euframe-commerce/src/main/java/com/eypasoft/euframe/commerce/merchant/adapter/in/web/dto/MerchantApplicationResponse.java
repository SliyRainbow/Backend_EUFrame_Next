package com.eypasoft.euframe.commerce.merchant.adapter.in.web.dto;

import com.eypasoft.euframe.commerce.application.port.in.MerchantApplicationView;
import com.eypasoft.euframe.commerce.domain.MerchantApplicationStatus;

import java.time.Instant;
import java.util.Map;

/**
 * 入驻申请的 HTTP 响应体。
 *
 * <p>提供两个工厂而不是一个：申请人与审核员看到的**不是同一份**内容。
 * {@code reviewerUserId} 只给后台——把审核人透给申请人等于把一次内部处置
 * 变成可针对个人的对象，这类信息一旦下发就收不回来。</p>
 *
 * <p>驳回理由则两侧都给：申请人必须知道要改什么，否则只能反复盲目重交。</p>
 */
public record MerchantApplicationResponse(
        long id,
        long applicantUserId,
        String shopName,
        String intendedProducts,
        int formVersion,
        Map<String, Object> extraFields,
        MerchantApplicationStatus status,
        String reviewNote,
        Instant reviewedAt,
        Long merchantId,
        Long reviewerUserId
) {

    /** 申请人视角：隐去审核人。 */
    public static MerchantApplicationResponse ofOwner(MerchantApplicationView view) {
        return from(view, null);
    }

    /** 审核台视角：保留审核人，便于追责与交接。 */
    public static MerchantApplicationResponse ofReviewer(MerchantApplicationView view) {
        return from(view, view.reviewerUserId());
    }

    private static MerchantApplicationResponse from(MerchantApplicationView view, Long reviewerUserId) {
        return new MerchantApplicationResponse(
                view.id(),
                view.applicantUserId(),
                view.shopName(),
                view.intendedProducts(),
                view.formVersion(),
                view.extraFields(),
                view.status(),
                view.reviewNote(),
                view.reviewedAt(),
                view.merchantId(),
                reviewerUserId);
    }
}
