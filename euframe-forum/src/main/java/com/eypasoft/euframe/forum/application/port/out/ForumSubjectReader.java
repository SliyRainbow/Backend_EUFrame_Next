package com.eypasoft.euframe.forum.application.port.out;

import com.eypasoft.euframe.forum.application.port.in.ForumSubjectUseCase.Subject;

import java.util.List;
import java.util.Optional;

public interface ForumSubjectReader {
    List<Subject> discover(String query, int limit, Long viewerId, boolean viewerVip);

    Optional<Subject> find(long id, Long viewerId, boolean viewerVip);
}
