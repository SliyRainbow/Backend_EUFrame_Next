package com.eypasoft.euframe.content.application.port.in;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.content.application.query.ContentTagView;

import java.util.List;

/**
 * 后台的标签治理：看用量，把同义词并到一个规范标签上（「紫悦」「TS」→「暮光闪闪」）。
 *
 * <p>合并是 Stack Overflow tag synonyms 那种做法：挂着别名的作品当场改挂规范标签，之后谁再填别名，
 * 写入时自动换成规范标签。撤销只让以后的填写不再被替换，已经改挂的作品不会改回去。</p>
 */
public interface ManageContentTagsUseCase {

    /** 按用量从多到少；keyword 匹配标签名，空则列全部。page 从 1 开始。 */
    PageResult<ContentTagView.TagSummary> listTags(String keyword, int page, int size);

    /** 并到这个规范标签身上的别名，按名字排。 */
    List<ContentTagView.TagRef> aliasesOf(long canonicalTagId);

    /**
     * 把 aliasTagId 设为 canonicalTagId 的同义词。原来并到 aliasTagId 身上的别名一并改指向 canonicalTagId，不成链。
     *
     * @throws com.eypasoft.euframe.common.exception.BusinessException 两个是同一个、有一个不存在，
     *         或者 canonicalTagId 自己是别的标签的别名（应该并到它的规范标签上）
     */
    ContentTagView.AliasResult alias(long aliasTagId, long canonicalTagId, long operatorId);

    /** 取消同义词：以后填这个名字不再被替换。不是别名时什么也不做。 */
    void removeAlias(long aliasTagId);
}
