package com.eypasoft.euframe.recommendation.engine.application;

import com.eypasoft.euframe.common.concurrent.ParallelReads;
import com.eypasoft.euframe.content.api.ContentFeatureQuery;
import com.eypasoft.euframe.content.api.ContentTagQuery;
import com.eypasoft.euframe.content.api.query.ContentTagView;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.recommendation.engine.application.query.RecommendationPage;
import com.eypasoft.euframe.recommendation.engine.domain.RecallChannel;
import com.eypasoft.euframe.recommendation.engine.domain.RecommendationReason;
import com.eypasoft.euframe.recommendation.engine.domain.RecommendedArticle;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/**
 * 把推荐理由写成给人看的样子：佐证 id 换成名字——兴趣一路换成标签名，相似、标题相近两路换成那部作品的标题
 * （去掉方括号标注）。
 *
 * <p>每页现查（标签、标题各一次，都按主键），会话里只存 id：标题改了、作品看不到了，理由跟着变，
 * 不会说出他现在看不到的东西——佐证看不到时 subject 为空，前端换一句不带名字的说法。</p>
 */
@Component
public class RecommendationReasons {
    private final ContentFeatureQuery contentFeatures;
    private final ContentTagQuery contentTags;
    private final Executor executor;

    public RecommendationReasons(ContentFeatureQuery contentFeatures, ContentTagQuery contentTags) {
        this(contentFeatures, contentTags, Runnable::run);
    }

    @Autowired
    public RecommendationReasons(ContentFeatureQuery contentFeatures, ContentTagQuery contentTags,
                                 @Qualifier(RecommendationReadExecutorConfig.BEAN_NAME) Executor executor) {
        this.contentFeatures = contentFeatures;
        this.contentTags = contentTags;
        this.executor = Objects.requireNonNull(executor, "executor");
    }

    /** @return 与 articles 一一对应、同序 */
    public List<RecommendationPage.Reason> describe(List<RecommendedArticle> articles, ContentRating rating) {
        Set<Long> tagIds = new HashSet<>();
        Set<Long> workIds = new HashSet<>();
        for (RecommendedArticle article : articles) {
            RecommendationReason reason = article.reason();
            if (reason.evidenceId() == null) continue;
            (reason.channel() == RecallChannel.INTEREST ? tagIds : workIds).add(reason.evidenceId());
        }
        Map<Long, ContentTagView.TagRef> tags;
        Map<Long, String> titles;
        if (!tagIds.isEmpty() && !workIds.isEmpty()) {
            CompletableFuture<Map<Long, ContentTagView.TagRef>> tagsFuture =
                    ParallelReads.supply(() -> contentTags.canonicalTags(tagIds), executor);
            CompletableFuture<Map<Long, String>> titlesFuture =
                    ParallelReads.supply(() -> contentFeatures.bareTitles(workIds, rating), executor);
            ParallelReads.awaitAll(tagsFuture, titlesFuture);
            tags = tagsFuture.join();
            titles = titlesFuture.join();
        } else {
            tags = tagIds.isEmpty() ? Map.of() : contentTags.canonicalTags(tagIds);
            titles = workIds.isEmpty() ? Map.of() : contentFeatures.bareTitles(workIds, rating);
        }
        return articles.stream()
                .map(article -> new RecommendationPage.Reason(article.articleId(), article.reason().channel(),
                        subject(article.reason(), tags, titles)))
                .toList();
    }

    private static String subject(RecommendationReason reason, Map<Long, ContentTagView.TagRef> tags,
                                  Map<Long, String> titles) {
        if (reason.evidenceId() == null) return null;
        if (reason.channel() != RecallChannel.INTEREST) return titles.get(reason.evidenceId());
        ContentTagView.TagRef tag = tags.get(reason.evidenceId());
        return tag == null ? null : tag.name();
    }
}
