package com.eypasoft.euframe.forum.application;

import com.eypasoft.euframe.common.exception.BusinessException;

/**
 * 封禁作者发的帖子和楼层怎么给人看（有没有被封禁由用户模块判定，随记录读出，见 AccountStandingSql）。
 *
 * <p>帖子不进任何公开列表；打开链接还在，别人的回复照常显示，讨论照常进行。作者自己写的标题、正文、
 * 投票和楼层内容换成屏蔽提示——楼层不删不跳号，否则楼中楼、「回复 X」、采纳都会对不上。
 * 版主和管理员照常看得到原文（要据此处理），老站 Discuz 的「作者被禁止，内容自动屏蔽」也是这样。
 * 被屏蔽的内容不能再被评分、投票、收藏、点赞：表态的对象别人已经看不到了。</p>
 */
final class BannedAuthorContent {
    private BannedAuthorContent() { }

    /** 这位查看者看到的是不是屏蔽提示 */
    static boolean masked(boolean authorInGoodStanding, boolean moderator) {
        return !authorInGoodStanding && !moderator;
    }

    /** 评分、投票、收藏、点赞之前：内容已屏蔽就不能再表态（撤销已有的表态不受影响） */
    static void requireInteractive(boolean authorInGoodStanding) {
        if (!authorInGoodStanding) throw new BusinessException(403, "作者已被封禁，内容已屏蔽");
    }
}
