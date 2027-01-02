package com.eypasoft.euframe.content.api.model;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * 内容分级。声明顺序即严格程度的全序（GENERAL 最宽松、ADULT 最严格），
 * {@link #allows} / {@link #atMost} 依赖这个顺序——新增分级必须插在正确的位置。
 */
public enum ContentRating {
    GENERAL, TEEN, ADULT;

    /** 该分级上限是否允许查看目标分级的内容。 */
    public boolean allows(ContentRating target) {
        return target != null && target.ordinal() <= ordinal();
    }

    /** 不超过该上限的全部分级（用于 SQL 的 IN 条件）。 */
    public List<ContentRating> atMost() {
        return Arrays.stream(values()).filter(this::allows).toList();
    }

    /** 同上，直接给出 name() 列表，读取适配器绑定参数用。 */
    public List<String> atMostNames() {
        return atMost().stream().map(Enum::name).toList();
    }

    /** 分级缺失时按最严格的 {@link #GENERAL} 兜底，确保默认失败方向为收紧可见范围。 */
    public static ContentRating orDefault(ContentRating rating) {
        return rating == null ? GENERAL : rating;
    }

    /** 宽松解析：大小写不敏感；空白或非法值返回空，由调用方决定兜底档位。 */
    public static Optional<ContentRating> parse(String value) {
        if (value == null || value.isBlank()) return Optional.empty();
        try {
            return Optional.of(valueOf(value.trim().toUpperCase(java.util.Locale.ROOT)));
        } catch (IllegalArgumentException exception) {
            return Optional.empty();
        }
    }
}
