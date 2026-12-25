package com.eypasoft.euframe.commerce.evaluation.application;

import com.eypasoft.euframe.commerce.evaluation.application.port.out.ProductEvaluationPersistencePort;
import com.eypasoft.euframe.commerce.evaluation.domain.EvaluationSummary;
import com.eypasoft.euframe.commerce.evaluation.domain.ProductEvaluation;
import com.eypasoft.euframe.commerce.product.application.port.out.ProductPersistencePort;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 商品页上的评价：汇总与列表。对游客开放。
 *
 * <p>与店面商品同一套可见性：商城关闭时整体下线，非在售商品的评价同样查不到——
 * 商品对买家"不存在"，挂在它下面的东西也不该从旁门露出来。
 * 被屏蔽的评价由存储端口的语义滤掉，这里不再判断。</p>
 */
@Service
public class StorefrontEvaluationService {

    private final ProductEvaluationPersistencePort evaluations;
    private final ProductPersistencePort products;
    private final RuntimeSettingsProvider runtimeSettings;
    private final EvaluationViewAssembler views;

    StorefrontEvaluationService(ProductEvaluationPersistencePort evaluations, ProductPersistencePort products,
                                RuntimeSettingsProvider runtimeSettings, EvaluationViewAssembler views) {
        this.evaluations = evaluations;
        this.products = products;
        this.runtimeSettings = runtimeSettings;
        this.views = views;
    }

    @Transactional(readOnly = true)
    public PageResult<EvaluationView> list(long productId, EvaluationFilter filter, PageWindow window) {
        requireVisibleProduct(productId);
        PageResult<ProductEvaluation> page = evaluations.findVisibleByProduct(productId, filter, window);
        List<EvaluationView> assembled = views.forStorefront(page.content());
        return PageResult.of(assembled, window, page.totalElements());
    }

    @Transactional(readOnly = true)
    public EvaluationSummary summary(long productId) {
        requireVisibleProduct(productId);
        return evaluations.summarizeVisible(productId);
    }

    private void requireVisibleProduct(long productId) {
        if (!runtimeSettings.mallEnabled()) {
            throw new BusinessException(403, "commerce.mall_disabled", "商城暂未开放");
        }
        if (!products.isListed(productId)) {
            throw new BusinessException(404, "commerce.product.not_found", "商品不存在");
        }
    }
}
