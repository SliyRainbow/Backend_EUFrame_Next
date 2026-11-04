package com.eypasoft.euframe.recommendation.interest.application;

import com.eypasoft.euframe.content.application.port.in.ContentTagQuery;
import com.eypasoft.euframe.content.application.query.ContentTagView;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 把存着的标签 id 换成规范标签：按给定顺序，并进同一个规范标签的只留第一次出现，不存在的丢掉。
 * 选项、选的兴趣都可能是后台合并同义词之前存下的，用之前都要过一遍。
 */
@Component
class CanonicalTags {
    private final ContentTagQuery tags;

    CanonicalTags(ContentTagQuery tags) {
        this.tags = tags;
    }

    /** 原 id → 它的规范标签；不存在的不在结果里。 */
    Map<Long, ContentTagView.TagRef> of(Collection<Long> tagIds) {
        return tagIds.isEmpty() ? Map.of() : tags.canonicalTags(tagIds);
    }

    List<ContentTagView.TagRef> inOrder(Collection<Long> tagIds) {
        if (tagIds.isEmpty()) return List.of();
        Map<Long, ContentTagView.TagRef> canonical = of(tagIds);
        Map<Long, ContentTagView.TagRef> ordered = new LinkedHashMap<>();
        for (Long tagId : tagIds) {
            ContentTagView.TagRef tag = canonical.get(tagId);
            if (tag != null) ordered.putIfAbsent(tag.id(), tag);
        }
        return List.copyOf(ordered.values());
    }
}
