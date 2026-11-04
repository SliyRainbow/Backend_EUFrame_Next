package com.eypasoft.euframe.interaction.application.port.in;

import java.util.Collection;
import java.util.Set;

/**
 * 查看者点赞过一批作品里的哪几篇：信息流按页批量取，每张卡片就地显示「已赞」。
 *
 * <p>点赞事实只归 interaction 模块所有，其它模块（如关注动态）要读就经由这里，
 * 不得跨 schema 直接查 interaction.article_reaction。</p>
 */
public interface ArticleLikeQuery {

    /** 单次最多查询的作品数，超出部分不查。 */
    int MAX_IDS = 100;

    Set<Long> likedArticleIds(long userId, Collection<Long> articleIds);
}
