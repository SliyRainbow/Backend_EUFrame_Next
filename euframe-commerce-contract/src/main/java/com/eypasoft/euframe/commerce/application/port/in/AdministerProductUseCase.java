package com.eypasoft.euframe.commerce.application.port.in;

import com.eypasoft.euframe.commerce.domain.ProductStatus;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;

/**
 * 管理后台处置商品的入站端口。
 *
 * <p>放在契约模块，让 admin（BFF）不必依赖 commerce 的实现。</p>
 *
 * <p><strong>本接口的每个方法都与上架审核开关无关。</strong>
 * {@code mall_policy.requireProductReview} 只决定商户提交后落到 IN_REVIEW 还是直接 LISTED；
 * 关掉它之后 {@link #suspend}、{@link #edit}、{@link #delete} 一样可用。
 * 把二者耦合起来，等于运营关掉审核的同时也交出了事后处置权——那是把一个便利开关
 * 变成了一个权限开关。</p>
 *
 * <p>操作人身份由调用方传入而不是在这里读 SecurityContext：这样用例可以脱离 Web 上下文
 * 被测试。是否具备管理员权限由 Web 层的方法级鉴权把关。</p>
 */
public interface AdministerProductUseCase {

    /** 按状态取队列：待审、已驳回、已强制下架等。 */
    PageResult<ProductView> list(ProductStatus status, PageWindow window);

    ProductView get(long productId);

    /** 审核通过，正式上架。仅对 IN_REVIEW 的商品有意义。 */
    ProductView approve(long productId, long adminUserId, String note);

    /** 审核驳回。理由必填——商户拿不到理由就只能反复盲目重交。 */
    ProductView reject(long productId, long adminUserId, String reason);

    /**
     * 强制下架。可对任何未被下架的商品发起，与审核开关无关。
     *
     * <p>与商户自行下架（DELISTED）不同：商户不能自行撤销这个状态。</p>
     */
    ProductView suspend(long productId, long adminUserId, String reason);

    /** 解除强制下架，退回商户草稿，由商户重新提交。 */
    ProductView reinstate(long productId, long adminUserId, String note);

    /**
     * 管理员修改商品内容。权威操作：不改变状态，也不触发重新审核。
     *
     * @param categoryId 为 null 表示移出分类
     */
    ProductView edit(long productId, String title, String subtitle, String description,
                     String coverUrl, Long categoryId);

    /**
     * 删除商品及其规格。
     *
     * <p>订单落地后，订单行必须自带商品名称与成交价的快照，否则删除会让历史订单失去可读性。</p>
     */
    void delete(long productId);
}
