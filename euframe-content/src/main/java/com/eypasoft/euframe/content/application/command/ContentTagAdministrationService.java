package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageSizePolicy;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.content.application.port.in.ManageContentTagsUseCase;
import com.eypasoft.euframe.content.application.port.out.ContentTagPort;
import com.eypasoft.euframe.content.application.query.ContentTagView;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

/**
 * 标签同义词的合并与撤销。
 *
 * <p>合并在一个事务里做完四步：锁住两个标签行、校验不成链、把挂着别名的作品改挂规范标签、登记别名。
 * 锁标签行同时挡住了并发的作品写入——写入要先 upsert 标签行（同一行锁），所以一部正在保存的作品
 * 要么在合并之前落库、被这次合并一起改挂，要么等合并提交后再解析，直接拿到规范标签。</p>
 *
 * <p>作品缓存不用手动清：改写 content.article_tag 会触发缓存修订号前进（见 V1 的 advance_cache_revision 触发器）。</p>
 */
@Service
public class ContentTagAdministrationService implements ManageContentTagsUseCase {
    /** 关键词只用来模糊匹配标签名，标签名本身最长 60。 */
    static final int MAX_KEYWORD_LENGTH = 60;

    private final ContentTagPort tags;

    public ContentTagAdministrationService(ContentTagPort tags) {
        this.tags = tags;
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<ContentTagView.TagSummary> listTags(String keyword, int page, int size) {
        String trimmed = keyword == null ? "" : keyword.trim();
        if (trimmed.length() > MAX_KEYWORD_LENGTH) trimmed = trimmed.substring(0, MAX_KEYWORD_LENGTH);
        return tags.find(trimmed, new PageWindow(Math.max(0, page - 1), PageSizePolicy.BACKOFFICE.resolve(size)));
    }

    @Override
    @Transactional(readOnly = true)
    public List<ContentTagView.TagRef> aliasesOf(long canonicalTagId) {
        return tags.aliasesOf(canonicalTagId);
    }

    @Override
    @Transactional
    public ContentTagView.AliasResult alias(long aliasTagId, long canonicalTagId, long operatorId) {
        if (aliasTagId == canonicalTagId) throw new BusinessException(400, "不能把标签设成它自己的同义词");
        Map<Long, ContentTagView.TagRef> locked = tags.lock(List.of(aliasTagId, canonicalTagId));
        ContentTagView.TagRef alias = locked.get(aliasTagId);
        ContentTagView.TagRef canonical = locked.get(canonicalTagId);
        if (alias == null || canonical == null) throw new BusinessException(404, "标签不存在");
        if (tags.aliasTargetOf(canonicalTagId).isPresent()) {
            throw new BusinessException(409, "「" + canonical.name() + "」本身是别的标签的同义词，请并到它的规范标签上");
        }
        int moved = tags.moveArticles(aliasTagId, canonicalTagId);
        // 原来并到别名身上的那些一起改指向，免得出现「甲 → 乙 → 丙」的链
        tags.repointAliases(aliasTagId, canonicalTagId);
        tags.saveAlias(aliasTagId, canonicalTagId, operatorId);
        return new ContentTagView.AliasResult(alias, canonical, moved);
    }

    @Override
    @Transactional
    public void removeAlias(long aliasTagId) {
        tags.deleteAlias(aliasTagId);
    }
}
