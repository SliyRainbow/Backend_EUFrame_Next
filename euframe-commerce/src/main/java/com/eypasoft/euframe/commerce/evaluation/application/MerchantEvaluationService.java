package com.eypasoft.euframe.commerce.evaluation.application;

import com.eypasoft.euframe.commerce.evaluation.application.port.out.ProductEvaluationPersistencePort;
import com.eypasoft.euframe.commerce.evaluation.domain.ProductEvaluation;
import com.eypasoft.euframe.commerce.merchant.application.MerchantWorkspaceService;
import com.eypasoft.euframe.commerce.product.application.port.out.ProductPersistencePort;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.common.utils.SensitiveWordMatcher;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;

/**
 * 商户后台：看本店商品收到的评价，逐条回复。
 *
 * <p>商户<strong>只能回复，不能删、不能改、不能屏蔽</strong>——那是评价体系的公信力所在。
 * 真有恶意差评，走平台处置。</p>
 *
 * <p>接口不接受 merchantId：看哪家店的评价由登录者是哪家店的店主决定。
 * 看评价只要求有店（被停用的店也能进后台看），回复要求店铺可经营——
 * 与发货同一个口径。</p>
 */
@Service
public class MerchantEvaluationService {

    private final ProductEvaluationPersistencePort evaluations;
    private final ProductPersistencePort products;
    private final MerchantWorkspaceService workspace;
    private final EvaluationViewAssembler views;
    private final RuntimeSettingsProvider runtimeSettings;
    private final Clock clock;

    MerchantEvaluationService(ProductEvaluationPersistencePort evaluations, ProductPersistencePort products,
                              MerchantWorkspaceService workspace, EvaluationViewAssembler views) {
        this(evaluations, products, workspace, views, RuntimeSettingsProvider.DEFAULTS, Clock.systemUTC());
    }

    MerchantEvaluationService(ProductEvaluationPersistencePort evaluations, ProductPersistencePort products,
                              MerchantWorkspaceService workspace, EvaluationViewAssembler views, Clock clock) {
        this(evaluations, products, workspace, views, RuntimeSettingsProvider.DEFAULTS, clock);
    }

    @Autowired
    MerchantEvaluationService(ProductEvaluationPersistencePort evaluations, ProductPersistencePort products,
                              MerchantWorkspaceService workspace, EvaluationViewAssembler views,
                              RuntimeSettingsProvider runtimeSettings) {
        this(evaluations, products, workspace, views, runtimeSettings, Clock.systemUTC());
    }

    MerchantEvaluationService(ProductEvaluationPersistencePort evaluations, ProductPersistencePort products,
                              MerchantWorkspaceService workspace, EvaluationViewAssembler views,
                              RuntimeSettingsProvider runtimeSettings, Clock clock) {
        this.evaluations = evaluations;
        this.products = products;
        this.workspace = workspace;
        this.views = views;
        this.runtimeSettings = runtimeSettings == null ? RuntimeSettingsProvider.DEFAULTS : runtimeSettings;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public PageResult<EvaluationView> list(long userId, ReplyFilter filter, PageWindow window) {
        PageResult<ProductEvaluation> page =
                evaluations.findVisibleByMerchant(workspace.requireMerchant(userId).id(), filter, window);
        return PageResult.of(views.forMerchant(page.content()), window, page.totalElements());
    }

    /**
     * 回复一条评价。
     *
     * <p>不是本店商品的评价、已被平台屏蔽的评价，都与不存在同样是 404：
     * 前者返回 403 等于确认"这条评价存在"，后者商户在列表里本来就看不到。</p>
     */
    @Transactional
    public EvaluationView reply(long userId, long evaluationId, String content) {
        long merchantId = workspace.requireActiveMerchant(userId).id();
        SensitiveWordMatcher.of(runtimeSettings).requireClean(content, "评价回复");
        ProductEvaluation evaluation = evaluations.findById(evaluationId)
                .filter(ProductEvaluation::isVisible)
                .filter(candidate -> belongsTo(candidate, merchantId))
                .orElseThrow(() -> new BusinessException(404, "commerce.evaluation.not_found", "评价不存在"));
        evaluation.reply(content, clock.instant());
        return views.forMerchant(java.util.List.of(evaluations.save(evaluation))).getFirst();
    }

    private boolean belongsTo(ProductEvaluation evaluation, long merchantId) {
        return products.findById(evaluation.productId())
                .map(product -> product.merchantId() == merchantId)
                .orElse(false);
    }
}
