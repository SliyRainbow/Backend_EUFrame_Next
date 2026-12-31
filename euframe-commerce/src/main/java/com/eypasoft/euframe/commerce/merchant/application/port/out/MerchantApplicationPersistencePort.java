package com.eypasoft.euframe.commerce.merchant.application.port.out;

import com.eypasoft.euframe.commerce.domain.MerchantApplicationStatus;
import com.eypasoft.euframe.commerce.merchant.domain.MerchantApplication;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;

import java.util.Optional;

/**
 * 入驻申请的持久化出站端口。
 *
 * <p>签名里只出现领域类型与 {@code common.model} 的分页抽象：JPA 实体、Spring Data 的
 * Page/Pageable 一旦出现在这里，应用层就又被绑回具体持久化技术，
 * 端口也就失去了存在意义（ArchUnit 的 applicationPortsMustNotLeakFrameworkAdapters 会拦）。</p>
 */
public interface MerchantApplicationPersistencePort {

    /**
     * 该用户是否已有待审申请。
     *
     * <p>只是给用户的友好前置提示。真正的并发防线是
     * {@code uk_merchant_application_pending} 部分唯一索引——两个请求同时通过这里的检查时，
     * 数据库仍会拒掉第二个。</p>
     */
    boolean hasPendingApplication(long applicantUserId);

    /** 新建或更新。返回带已落库 id 的聚合。 */
    MerchantApplication save(MerchantApplication application);

    Optional<MerchantApplication> findById(long applicationId);

    /** 申请人查看自己最近一次申请的处理结果。 */
    Optional<MerchantApplication> findLatestByApplicant(long applicantUserId);

    /** 后台审核队列：按状态取，先提交的排在前面。 */
    PageResult<MerchantApplication> findByStatus(MerchantApplicationStatus status, PageWindow window);

    /** 按状态统计入驻申请数量。 */
    long countByStatus(MerchantApplicationStatus status);
}
