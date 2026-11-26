package com.eypasoft.euframe.content.application.port.in;

import com.eypasoft.euframe.content.domain.model.ArticleStatus;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.content.domain.model.ArticleVisibility;
import com.eypasoft.euframe.content.domain.model.ContentRating;

import java.util.List;

/**
 * 各内容分区（视频、音乐、图集、文学、游戏）顶部 Hero 板块的编辑精选编排与推荐语管理。
 *
 * <p>按分区整组读取与原子替换，通过分区级乐观锁版本号防止多位编辑并发覆盖；
 * 作品移出精选列表时同步清空其推荐语，不影响作者填写的作品简介与稿件版本号。</p>
 */
public interface ManageChannelHeroPicksUseCase {
    int MAX_PICKS_PER_CHANNEL = 12;
    int MAX_RECOMMENDATION_LENGTH = 300;

    ChannelPicks getChannelPicks(ArticleType type);

    ChannelPicks replaceChannelPicks(ArticleType type, List<WritePick> picks, long expectedVersion, long editorId);

    static int heroSlotCount(ArticleType type) {
        return switch (type) {
            case VIDEO, MUSIC -> 5;
            case GALLERY, LITERATURE, GAME -> 6;
        };
    }

    record ChannelPicks(ArticleType type, int heroSlotCount, long version, List<PickItem> items) {
        public ChannelPicks {
            items = items == null ? List.of() : List.copyOf(items);
        }
    }

    record PickItem(
            int position,
            String articleId,
            String title,
            String summary,
            String coverUrl,
            String authorId,
            String authorUsername,
            String authorNickname,
            ArticleStatus status,
            ArticleVisibility visibility,
            ContentRating rating,
            boolean available,
            String recommendation
    ) { }

    record WritePick(long articleId, String recommendation) { }
}
