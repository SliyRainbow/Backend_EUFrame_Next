package com.eypasoft.euframe.commerce.evaluation.application;

import com.eypasoft.euframe.commerce.application.port.in.EvaluationModerationView;
import com.eypasoft.euframe.commerce.application.port.in.ModerateEvaluationUseCase;
import com.eypasoft.euframe.commerce.domain.EvaluationVisibility;
import com.eypasoft.euframe.commerce.evaluation.application.port.out.ProductEvaluationPersistencePort;
import com.eypasoft.euframe.commerce.evaluation.domain.ProductEvaluation;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.List;

/**
 * 平台对评价的处置：屏蔽违规评价、误判时解除。实现契约模块的 {@link ModerateEvaluationUseCase}，
 * 由 admin（BFF）调用。
 *
 * <p>屏蔽而不是删除：原文、处置人、理由、时间都留着，申诉与复核才有据可查。
 * 权限由 admin 控制器的 {@code hasRole('ADMIN')} 把守，这里不重复判断角色。</p>
 */
@Service
public class EvaluationModerationService implements ModerateEvaluationUseCase {

    private final ProductEvaluationPersistencePort evaluations;
    private final EvaluationViewAssembler views;
    private final Clock clock;

    @Autowired
    EvaluationModerationService(ProductEvaluationPersistencePort evaluations, EvaluationViewAssembler views) {
        this(evaluations, views, Clock.systemUTC());
    }

    EvaluationModerationService(ProductEvaluationPersistencePort evaluations, EvaluationViewAssembler views,
                                Clock clock) {
        this.evaluations = evaluations;
        this.views = views;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<EvaluationModerationView> list(EvaluationVisibility visibility, PageWindow window) {
        PageResult<ProductEvaluation> page = evaluations.findForModeration(visibility, window);
        List<EvaluationModerationView> content = views.forModeration(page.content()).stream()
                .map(EvaluationModerationService::toContractView)
                .toList();
        return PageResult.of(content, window, page.totalElements());
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<EvaluationModerationView> list(Query query, PageWindow window) {
        Query effective = query == null
                ? new Query(EvaluationVisibility.ALL, ModerationFocus.ALL, null, null, null)
                : query;
        PageResult<ProductEvaluation> page = evaluations.findForModeration(effective, window);
        List<EvaluationModerationView> content = views.forModeration(page.content()).stream()
                .map(EvaluationModerationService::toContractView)
                .toList();
        return PageResult.of(content, window, page.totalElements());
    }

    @Override
    @Transactional
    public EvaluationModerationView hide(long evaluationId, long adminUserId, String reason) {
        ProductEvaluation evaluation = require(evaluationId);
        evaluation.hide(adminUserId, reason, clock.instant());
        return present(evaluations.save(evaluation));
    }

    @Override
    @Transactional
    public EvaluationModerationView unhide(long evaluationId) {
        ProductEvaluation evaluation = require(evaluationId);
        evaluation.unhide();
        return present(evaluations.save(evaluation));
    }

    private ProductEvaluation require(long evaluationId) {
        return evaluations.findById(evaluationId)
                .orElseThrow(() -> new BusinessException(404, "commerce.evaluation.not_found", "评价不存在"));
    }

    private EvaluationModerationView present(ProductEvaluation evaluation) {
        return toContractView(views.forModeration(List.of(evaluation)).getFirst());
    }

    private static EvaluationModerationView toContractView(EvaluationView view) {
        ProductEvaluation evaluation = view.evaluation();
        ProductEvaluation.Reply reply = evaluation.reply();
        ProductEvaluation.Hiding hiding = evaluation.hiding();
        return new EvaluationModerationView(
                evaluation.id(),
                evaluation.productId(),
                view.productTitle(),
                view.productCoverUrl(),
                evaluation.orderLineId(),
                evaluation.authorUserId(),
                view.author() == null ? null : view.author().displayName(),
                view.author() == null ? null : view.author().avatar(),
                evaluation.anonymous(),
                evaluation.systemDefault(),
                evaluation.score(),
                evaluation.content(),
                evaluation.images().urls(),
                view.skuName(),
                evaluation.createdAt(),
                reply == null ? null : reply.content(),
                reply == null ? null : reply.repliedAt(),
                hiding == null ? null : hiding.hiddenBy(),
                view.hiddenByName(),
                hiding == null ? null : hiding.reason(),
                hiding == null ? null : hiding.hiddenAt());
    }
}
