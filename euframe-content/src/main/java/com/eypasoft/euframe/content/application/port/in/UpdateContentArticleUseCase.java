package com.eypasoft.euframe.content.application.port.in;

import com.eypasoft.euframe.content.application.command.CreateContentArticleCommand;

/**
 * 作者编辑自己的作品。
 *
 * <p>还没发布的作品原地修改：保存即草稿（审核中的作品保存草稿就撤回了审核），提交即送审。
 * 已发布的作品读者正在看，改动存进修订稿，线上版本不动；修订稿提交后审核通过才替换线上内容，
 * 站点关闭了发布前审核时提交即替换。命令里的状态只能是草稿（保存）或已发布（提交），缺省按保存处理。</p>
 */
public interface UpdateContentArticleUseCase {

    UpdatedArticle update(long articleId, long actorId, long expectedVersion, CreateContentArticleCommand command);

    /** 放弃修订稿：编辑器回到线上版本。返回作品的新版本 */
    long discardRevision(long articleId, long actorId, long expectedVersion);

    record UpdatedArticle(String articleId, long version) { }
}
