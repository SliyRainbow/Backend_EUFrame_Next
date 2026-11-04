package com.eypasoft.euframe.content.application.port.out;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.content.application.query.ContentTagView;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** 标签与标签别名的持久化。合并相关的几步都要在调用方的同一个事务里执行。 */
public interface ContentTagPort {

    PageResult<ContentTagView.TagSummary> find(String keyword, PageWindow page);

    Map<Long, ContentTagView.TagRef> canonicalTags(Collection<Long> tagIds);

    List<ContentTagView.TagRef> aliasesOf(long canonicalTagId);

    /** 按 id 顺序给这些标签行加行锁（固定顺序，免得两次交叉的合并互相等死），返回存在的那些。 */
    Map<Long, ContentTagView.TagRef> lock(Collection<Long> tagIds);

    /** 它是别名时指向的规范标签 id。 */
    Optional<Long> aliasTargetOf(long tagId);

    /** 把挂着 fromTagId 的作品改挂 toTagId（已经挂着的不重复挂），返回原来挂着 fromTagId 的作品数。 */
    int moveArticles(long fromTagId, long toTagId);

    /** 原来并到 fromCanonicalId 身上的别名，改为指向 toCanonicalId。 */
    void repointAliases(long fromCanonicalId, long toCanonicalId);

    /** 登记（或改写）别名。 */
    void saveAlias(long aliasTagId, long canonicalTagId, long operatorId);

    void deleteAlias(long aliasTagId);
}
