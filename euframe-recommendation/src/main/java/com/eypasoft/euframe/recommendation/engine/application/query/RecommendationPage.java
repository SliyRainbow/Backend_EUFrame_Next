package com.eypasoft.euframe.recommendation.engine.application.query;

import com.eypasoft.euframe.content.application.query.ContentFeedView;
import com.eypasoft.euframe.recommendation.engine.domain.RecallChannel;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;

import java.util.List;

/**
 * 一页推荐，卡片与首页信息流同一套。
 *
 * @param seed         这一串的种子：前端重新取第一页（失焦回来的重新验证）时带回来，拿到的还是同一串。
 *                     个性化时是会话种子（没传就由服务端生成）；热度排序时是请求里的打乱种子，没打乱为 null
 * @param personalized 是否按他的兴趣推荐
 * @param reasons      每张卡片的推荐理由，与 items 同序；不是个性化推荐时为空
 */
public record RecommendationPage(
        List<ContentFeedView.Item> items,
        String nextCursor,
        boolean hasMore,
        int size,
        Long seed,
        boolean personalized,
        List<Reason> reasons,
        String batchId
) {
    public RecommendationPage(List<ContentFeedView.Item> items, String nextCursor, boolean hasMore, int size,
                              Long seed, boolean personalized, List<Reason> reasons) {
        this(items, nextCursor, hasMore, size, seed, personalized, reasons, null);
    }
    public RecommendationPage {
        items = List.copyOf(items);
        reasons = List.copyOf(reasons);
    }

    /**
     * @param channel 说给他听的那一路（见 RecommendationReason）
     * @param subject 佐证的名字：兴趣一路是标签名，相似、标题相近两路是他看过的那部的标题（去掉方括号标注）；
     *                其余几路、或佐证已经看不到了，为 null
     */
    public record Reason(@JsonSerialize(using = ToStringSerializer.class) long articleId, RecallChannel channel,
                         String subject) { }
}
