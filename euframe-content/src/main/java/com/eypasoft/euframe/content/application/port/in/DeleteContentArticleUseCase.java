package com.eypasoft.euframe.content.application.port.in;

/**
 * 作者删除自己的作品，任何状态都可以删。删除后读者、列表、搜索、媒体都看不到它，也不能恢复；
 * 评论、点赞等互动记录随作品一起不再展示。
 */
public interface DeleteContentArticleUseCase {

    void delete(long articleId, long actorId, long expectedVersion);
}
