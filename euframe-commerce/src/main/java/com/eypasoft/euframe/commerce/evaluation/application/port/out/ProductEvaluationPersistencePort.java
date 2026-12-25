package com.eypasoft.euframe.commerce.evaluation.application.port.out;

import com.eypasoft.euframe.commerce.application.port.in.ModerateEvaluationUseCase;
import com.eypasoft.euframe.commerce.domain.EvaluationVisibility;
import com.eypasoft.euframe.commerce.evaluation.application.EvaluationFilter;
import com.eypasoft.euframe.commerce.evaluation.application.ReplyFilter;
import com.eypasoft.euframe.commerce.evaluation.domain.EvaluationSummary;
import com.eypasoft.euframe.commerce.evaluation.domain.ProductEvaluation;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * 商品评价的持久化出站端口。
 *
 * <p>签名里只有领域类型与 {@code common.model} 的分页抽象。凡是「公开展示」的读取
 * （店面、商户后台）都只返回未被屏蔽的评价——屏蔽的过滤放在端口语义里，
 * 而不是交给每个调用方记得去滤。</p>
 */
public interface ProductEvaluationPersistencePort {

    /**
     * 新建或更新。新建时连同晒图一并写入；晒图此后不再变（评价提交后不可修改），
     * 更新只会动回复与屏蔽两组字段。
     */
    ProductEvaluation save(ProductEvaluation evaluation);

    Optional<ProductEvaluation> findById(long evaluationId);

    /** 这条订单行是否已经评价过。 */
    boolean existsByOrderLine(long orderLineId);

    /** 买家订单页：这几条订单行各自的评价。没有评价的行不出现在结果里。 */
    List<ProductEvaluation> findByOrderLineIds(Collection<Long> orderLineIds);

    /** 店面：某商品公开展示的评价，新的在前。 */
    PageResult<ProductEvaluation> findVisibleByProduct(long productId, EvaluationFilter filter, PageWindow window);

    /** 店面：某商品公开展示的评价汇总。 */
    EvaluationSummary summarizeVisible(long productId);

    /** 商户后台：本店商品收到的公开评价，新的在前。 */
    PageResult<ProductEvaluation> findVisibleByMerchant(long merchantId, ReplyFilter filter, PageWindow window);

    /** 平台后台：全部评价（含已屏蔽），新的在前。 */
    PageResult<ProductEvaluation> findForModeration(EvaluationVisibility filter, PageWindow window);

    /** 平台后台组合检索：支持可见性、重点分档（差评/带图）、关键词、指定商品或买家筛选。 */
    default PageResult<ProductEvaluation> findForModeration(
            ModerateEvaluationUseCase.Query query, PageWindow window
    ) {
        return findForModeration(query == null ? EvaluationVisibility.ALL : query.visibility(), window);
    }
}
