package com.eypasoft.euframe.forum.application.port.in;

import java.util.List;

/** 话题发现与聚合信息。Subject 表示跨帖话题，区别于 Topic 表示的单篇帖子。 */
public interface ForumSubjectUseCase {
    List<Subject> discover(String query, int limit, ForumTopicUseCase.Viewer viewer);

    Subject get(long id, ForumTopicUseCase.Viewer viewer);

    record Subject(String id, String name, long postCount, boolean pinned) {
        public Subject(String id, String name, long postCount) {
            this(id, name, postCount, false);
        }
    }
}
