package com.eypasoft.euframe.content;

import com.eypasoft.euframe.content.application.query.ContentAccessPolicy;
import com.eypasoft.euframe.content.api.model.ArticleType;
import org.mockito.Mockito;

import java.util.Arrays;

/** 为非权限用例提供明确放行的协作者；权限矩阵由 ContentAccessPolicyTest 和 HTTP 测试覆盖。 */
public final class ContentPolicyTestFixture {
    private ContentPolicyTestFixture() { }

    public static ContentAccessPolicy allowingReads() {
        return Mockito.mock(ContentAccessPolicy.class, call -> switch (call.getMethod().getName()) {
            case "enabledTypes" -> Arrays.stream(ArticleType.values()).map(Enum::name).toList();
            case "canRead" -> true;
            case "readableIds" -> java.util.Set.copyOf(call.<java.util.Collection<Long>>getArgument(0));
            case "readableIdsWithGuest" -> {
                var ids = java.util.Set.copyOf(call.<java.util.Collection<Long>>getArgument(0));
                yield new ContentAccessPolicy.ReadableArticleIds(ids, ids);
            }
            default -> Mockito.RETURNS_DEFAULTS.answer(call);
        });
    }
}
