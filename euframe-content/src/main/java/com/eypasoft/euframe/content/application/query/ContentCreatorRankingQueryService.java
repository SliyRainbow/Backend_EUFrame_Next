package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.content.api.query.ContentCreatorView;

import com.eypasoft.euframe.content.api.RankContentCreatorsUseCase;
import com.eypasoft.euframe.content.application.port.out.CreatorRankingReader;
import com.eypasoft.euframe.content.api.model.ContentRating;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class ContentCreatorRankingQueryService implements RankContentCreatorsUseCase {
    private final CreatorRankingReader reader;

    public ContentCreatorRankingQueryService(CreatorRankingReader reader) {
        this.reader = reader;
    }

    /**
     * 榜单是一年作品的聚合，而且与查看者无关（因人而异的筛选在调用方做），所以按「条数 + 分级」整份缓存。
     *
     * <p>只靠 TTL 过期，不走 revisionCacheResolver：榜单读的是播放、点赞这类时刻在变的计数，
     * 按写入作废等于没有缓存；而名次晚几分钟更新不影响「推荐关注」的用途。
     * 键里必须有分级，道理同 content-feed：否则成人分级的榜单会被预热给游客。</p>
     */
    @Override
    @Transactional(readOnly = true)
    @Cacheable(
            cacheNames = "content-creator-ranking",
            key = "T(com.eypasoft.euframe.content.application.query.ContentCreatorRankingQueryService).cacheKey(#limit, #viewerRating)",
            condition = "#limit > 0",
            sync = true
    )
    public List<ContentCreatorView> topCreators(int limit, ContentRating viewerRating) {
        if (limit <= 0) return List.of();
        return reader.topCreators(Math.min(limit, MAX_LIMIT), effectiveRating(viewerRating));
    }

    public static String cacheKey(int limit, ContentRating viewerRating) {
        return Math.min(limit, MAX_LIMIT) + ":" + effectiveRating(viewerRating).name();
    }

    /** 分级上限缺失按最严处理，与 feed 的兜底方向一致 */
    private static ContentRating effectiveRating(ContentRating viewerRating) {
        return viewerRating == null ? ContentRating.GENERAL : viewerRating;
    }
}
