package com.eypasoft.euframe.commerce.application.port.in;

import com.eypasoft.euframe.commerce.domain.EvaluationVisibility;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;

/**
 * 平台处置商品评价的入站端口。放在契约模块，让 admin（BFF）不必依赖 commerce 的实现。
 *
 * <p>平台只能<strong>屏蔽 / 解除屏蔽</strong>，不能改写评价内容：改写买家的原话
 * 比删掉它更糟——删掉至少不冒用买家的名义。屏蔽只是不再公开展示，原文保留。</p>
 *
 * <p>操作人由调用方传入而不是在这里读 SecurityContext，理由同 {@link AdministerProductUseCase}。</p>
 */
public interface ModerateEvaluationUseCase {

    /** 评价列表，新的在前；平台视图带出作者，匿名只对公众匿名。 */
    PageResult<EvaluationModerationView> list(EvaluationVisibility visibility, PageWindow window);

    /** 带重点分档、关键词、商品或买家维度的组合检索。 */
    default PageResult<EvaluationModerationView> list(Query query, PageWindow window) {
        return list(query == null ? EvaluationVisibility.ALL : query.visibility(), window);
    }

    /** 屏蔽。理由必填：被屏蔽的买家会来问为什么，平台复核时也要知道当初的依据。 */
    EvaluationModerationView hide(long evaluationId, long adminUserId, String reason);

    /** 解除屏蔽，误判时恢复公开。 */
    EvaluationModerationView unhide(long evaluationId);

    /** 处置台常用快速巡检分档：全部、1–2 星差评、带晒图评价。 */
    enum ModerationFocus {
        ALL,
        NEGATIVE,
        WITH_IMAGES
    }

    record Query(
            EvaluationVisibility visibility,
            ModerationFocus focus,
            String keyword,
            Long productId,
            Long authorUserId
    ) {
        public Query {
            visibility = visibility == null ? EvaluationVisibility.ALL : visibility;
            focus = focus == null ? ModerationFocus.ALL : focus;
            keyword = keyword == null || keyword.isBlank() ? null : keyword.trim();
        }
    }
}
