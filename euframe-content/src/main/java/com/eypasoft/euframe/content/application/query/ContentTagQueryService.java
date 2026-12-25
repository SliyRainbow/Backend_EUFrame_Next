package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.content.api.query.ContentTagView;

import com.eypasoft.euframe.content.api.ContentTagQuery;
import com.eypasoft.euframe.content.application.port.out.ContentTagPort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Service
public class ContentTagQueryService implements ContentTagQuery {
    private final ContentTagPort tags;

    public ContentTagQueryService(ContentTagPort tags) {
        this.tags = tags;
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Long, ContentTagView.TagRef> canonicalTags(Collection<Long> tagIds) {
        if (tagIds == null || tagIds.isEmpty()) return Map.of();
        List<Long> ids = tagIds.stream().filter(Objects::nonNull).filter(id -> id > 0)
                .distinct().limit(MAX_IDS).toList();
        return ids.isEmpty() ? Map.of() : tags.canonicalTags(ids);
    }
}
