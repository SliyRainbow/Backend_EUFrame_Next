package com.eypasoft.euframe.commerce.domain;

/**
 * 平台处置台上评价列表的筛选：全部、公开中、已屏蔽。
 *
 * <p>放在契约模块，与 {@link ProductStatus} 同理：admin（BFF）要用它作为入参，
 * 却不该依赖 commerce 的实现模块。</p>
 */
public enum EvaluationVisibility {
    ALL,
    VISIBLE,
    HIDDEN
}
