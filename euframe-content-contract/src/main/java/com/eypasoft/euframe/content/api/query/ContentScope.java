package com.eypasoft.euframe.content.api.query;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.api.model.ArticleType;

import java.util.Locale;

/** 推荐查询的内容范围。分类键属于指定分区，不允许跨分区查询同名分类。 */
public record ContentScope(ArticleType type, String category) {
    public static final ContentScope ALL = new ContentScope(null, null);

    public ContentScope {
        category = category == null || category.isBlank() ? null : category.trim().toLowerCase(Locale.ROOT);
        if (category != null && (type == null || category.length() > 64 || !category.matches("[a-z0-9]+([_-][a-z0-9]+)*"))) {
            throw new BusinessException(400, "内容分类参数无效");
        }
    }

    public static ContentScope parse(String type, String category) {
        return new ContentScope(ArticleType.parseOptionalFilter(type), category);
    }

    public String key() {
        return (type == null ? "ALL" : type.name()) + ':' + (category == null ? "" : category);
    }
}
