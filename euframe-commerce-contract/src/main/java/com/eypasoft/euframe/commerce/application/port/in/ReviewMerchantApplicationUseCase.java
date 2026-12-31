package com.eypasoft.euframe.commerce.application.port.in;

import com.eypasoft.euframe.commerce.domain.MerchantApplicationStatus;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;

/**
 * 管理后台审核入驻申请的入站端口。
 *
 * <p>放在契约模块，让 admin（BFF）不必依赖 commerce 的实现：admin 只认这个接口，
 * 换实现、拆模块都不会波及后台。</p>
 *
 * <p>审核人身份由调用方传入而不是在这里读 SecurityContext：这样用例可以脱离
 * Web 上下文被测试，也避免应用层依赖 servlet 线程模型。是否具备审核权限由
 * Web 层的方法级鉴权把关，本接口只负责业务规则。</p>
 */
public interface ReviewMerchantApplicationUseCase {

    /** 审核队列。按状态筛选，先提交的排前面。 */
    PageResult<MerchantApplicationView> list(MerchantApplicationStatus status, PageWindow window);

    /** 按状态统计入驻申请数量，仅做索引计数。 */
    long count(MerchantApplicationStatus status);

    MerchantApplicationView get(long applicationId);

    /**
     * 通过审核：开出店铺，申请人就是店主（一家店只由店主一个账号管理）。
     *
     * <p>两件事必须同一事务：申请置为 APPROVED、开出店铺。
     * 任何一步单独成功都会留下「已通过却查不到店铺」或「有店铺却没有通过的申请」这类对不上的状态。</p>
     */
    MerchantApplicationView approve(long applicationId, long reviewerUserId, String note);

    /** 驳回。理由是必填的——申请人拿不到理由就只能反复盲目重交。 */
    MerchantApplicationView reject(long applicationId, long reviewerUserId, String reason);
}
