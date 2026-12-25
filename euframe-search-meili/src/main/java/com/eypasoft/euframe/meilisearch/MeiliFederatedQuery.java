package com.eypasoft.euframe.meilisearch;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * {@code /multi-search} 聚合检索子查询项，用于综合搜索页单次往返拉取多分区命中结果与精确去重总数。
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record MeiliFederatedQuery(
        String indexUid,
        String q,
        String filter,
        List<String> sort,
        Integer limit,
        Integer offset,
        Integer page,
        Integer hitsPerPage,
        List<String> attributesToRetrieve
) {
    public MeiliFederatedQuery {
        q = q == null ? "" : q;
        sort = sort == null || sort.isEmpty() ? null : List.copyOf(sort);
        attributesToRetrieve = attributesToRetrieve == null ? null : List.copyOf(attributesToRetrieve);
    }

    public static MeiliFederatedQuery ofFirstPage(
            String indexUid,
            String q,
            String filter,
            int hitsPerPage,
            List<String> attributesToRetrieve
    ) {
        return new MeiliFederatedQuery(indexUid, q, filter, null, null, null,
                1, Math.max(1, hitsPerPage), attributesToRetrieve);
    }
}
