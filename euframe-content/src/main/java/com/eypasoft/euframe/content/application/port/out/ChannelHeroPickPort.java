package com.eypasoft.euframe.content.application.port.out;

import com.eypasoft.euframe.content.application.port.in.ManageChannelHeroPicksUseCase.PickItem;
import com.eypasoft.euframe.content.application.port.in.ManageChannelHeroPicksUseCase.WritePick;
import com.eypasoft.euframe.content.domain.model.ArticleType;

import java.util.Collection;
import java.util.List;
import java.util.Set;

/**
 * 分区 Hero 编辑精选的持久化出站端口。
 */
public interface ChannelHeroPickPort {
    long readChannelVersion(ArticleType type, boolean forUpdate);

    List<PickItem> listPicks(ArticleType type);

    Set<Long> currentPickedIds(ArticleType type);

    Set<Long> publiclyAvailableArticles(ArticleType type, Collection<Long> articleIds);

    Set<Long> existingChannelArticles(ArticleType type, Collection<Long> articleIds);

    void replaceChannelPicks(ArticleType type, List<WritePick> picks, Collection<Long> removedIds, long editorId);
}
