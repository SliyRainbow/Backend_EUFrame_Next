package com.eypasoft.euframe.forum.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.forum.application.port.in.ForumSubjectUseCase;
import com.eypasoft.euframe.forum.application.port.in.ForumTopicUseCase.Viewer;
import com.eypasoft.euframe.forum.application.port.out.ForumSubjectReader;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@Transactional(readOnly = true)
public class ForumSubjectService implements ForumSubjectUseCase {
    private final ForumSubjectReader reader;

    public ForumSubjectService(ForumSubjectReader reader) { this.reader = reader; }

    @Override
    public List<Subject> discover(String query, int limit, Viewer viewer) {
        String normalized = query == null ? "" : query.trim();
        if (normalized.length() > 24) throw new BusinessException(400, "forum.subject.query_too_long", "话题搜索不能超过 24 字");
        Viewer current = viewer == null ? Viewer.GUEST : viewer;
        return reader.discover(normalized, limit <= 0 ? 8 : Math.min(limit, 20), current.id(), current.vip());
    }

    @Override
    public Subject get(long id, Viewer viewer) {
        if (id <= 0) throw new BusinessException(400, "forum.subject.invalid", "话题编号无效");
        Viewer current = viewer == null ? Viewer.GUEST : viewer;
        return reader.find(id, current.id(), current.vip())
                .orElseThrow(() -> new BusinessException(404, "forum.subject.not_found", "话题不存在或暂无可见帖子"));
    }
}
