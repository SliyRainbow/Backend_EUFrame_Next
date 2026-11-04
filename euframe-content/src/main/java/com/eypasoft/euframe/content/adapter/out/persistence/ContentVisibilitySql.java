package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.user.api.AccountStandingSql;

/**
 * 作品对别人可见的统一 SQL 谓词：列表、搜索、详情、媒体与互动门禁都从这里取，不再各写一份。
 * 片段里 {@code a} 指 content.article，带分级的片段绑定参数 {@code :viewerRatings}（{@code ContentRating.atMostNames()}）。
 *
 * <p>两档可见：{@link #PUBLIC} 会出现在列表、搜索、推荐里；{@link #READABLE} 另含不公开列出（UNLISTED），
 * 拿着链接能打开详情、播放媒体、点赞评论。两档都要求作者账号仍然正常——封禁的账号，作品对别人一律不可见。</p>
 *
 * <p>分级条件恒在（ADULT 上限时四个值全在集合里）：SQL 形态统一，测试矩阵才盖得住。
 * 部分索引（idx_article_public_latest、idx_article_author_public_published）的谓词与 {@link #PUBLIC} 的前三项一致。</p>
 */
final class ContentVisibilitySql {

    /** 作者账号没被封禁：判定归用户模块（{@link AccountStandingSql}），这里只指明作者列。 */
    static final String AUTHOR_IN_GOOD_STANDING = AccountStandingSql.inGoodStanding("a.author_id");

    /** 公开发布、未删除、作者正常；不看分级（统计全站分布时用）。 */
    static final String PUBLIC = "a.status = 'PUBLISHED' AND a.visibility = 'PUBLIC' AND a.deleted_at IS NULL AND "
            + AUTHOR_IN_GOOD_STANDING;

    /** 公开发布、未删除、作者正常，且不超过查看者的分级上限。 */
    static final String VISIBLE_TO_VIEWER = PUBLIC + " AND a.content_rating IN (:viewerRatings)";

    /** 拿着链接能打开：公开或不公开列出，已发布、未删除、作者正常；不看分级。 */
    static final String READABLE = "a.status = 'PUBLISHED' AND a.visibility IN ('PUBLIC', 'UNLISTED') "
            + "AND a.deleted_at IS NULL AND " + AUTHOR_IN_GOOD_STANDING;

    /** 拿着链接能打开，且不超过查看者的分级上限。 */
    static final String READABLE_TO_VIEWER = READABLE + " AND a.content_rating IN (:viewerRatings)";

    private ContentVisibilitySql() { }
}
