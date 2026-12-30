package com.eypasoft.euframe.commerce.application.port.in;

import com.eypasoft.euframe.commerce.domain.ProductStatus;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;

/**
 * 商品平台管理用例的公开契约。
 *
 * <p>管理员的 {@link #suspend}、{@link #edit} 和 {@link #delete} 始终按管理权限执行，
 * 不受商户上架审核开关影响。调用方提供已验证的操作人身份，Web 入口负责方法级授权。</p>
 */
public interface AdministerProductUseCase {

    /** 按状态取队列：待审、已驳回、已强制下架等。 */
    PageResult<ProductView> list(ProductStatus status, PageWindow window);

    /** 按状态统计商品数量，不装配规格、图册或参数。 */
    long count(ProductStatus status);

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
    ProductView edit(long productId, long actorId, String title, String subtitle, String description,
                     String coverUrl, Long categoryId);

    /**
     * 删除商品及其规格。
     *
     * <p>订单落地后，订单行必须自带商品名称与成交价的快照，否则删除会让历史订单失去可读性。</p>
     */
    void delete(long productId);
}
