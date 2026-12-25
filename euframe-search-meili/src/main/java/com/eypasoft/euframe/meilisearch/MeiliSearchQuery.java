package com.eypasoft.euframe.meilisearch;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * 单索引检索请求载荷。
 *
 * <p>支持页码模式（{@code page} + {@code hitsPerPage}，可返回 {@code distinctAttribute} 去重后的精确 {@code totalHits}）
 * 与偏移量模式（{@code limit} + {@code offset}）两种互斥分页契约。</p>
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record MeiliSearchQuery(
        String q,
        String filter,
        List<String> sort,
        Integer limit,
        Integer offset,
        Integer page,
        Integer hitsPerPage,
        List<String> attributesToRetrieve
) {
    public MeiliSearchQuery {
        q = q == null ? "" : q;
        sort = sort == null || sort.isEmpty() ? null : List.copyOf(sort);
        attributesToRetrieve = attributesToRetrieve == null ? null : List.copyOf(attributesToRetrieve);
    }

    public static MeiliSearchQuery ofPage(
            String q,
            String filter,
            List<String> sort,
            int oneBasedPage,
            int hitsPerPage,
            List<String> attributesToRetrieve
    ) {
        return new MeiliSearchQuery(q, filter, sort, null, null,
                Math.max(1, oneBasedPage), Math.max(1, hitsPerPage), attributesToRetrieve);
    }
}
