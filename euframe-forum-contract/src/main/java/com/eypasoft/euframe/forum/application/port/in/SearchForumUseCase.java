package com.eypasoft.euframe.forum.application.port.in;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.forum.application.query.ForumSearchView;
import com.eypasoft.euframe.forum.application.query.ForumSearchViewer;

/** 论坛搜索投影（euframe-search 消费）。只覆盖 PUBLISHED 帖，摘要已剥隐藏块。 */
public interface SearchForumUseCase {
    PageResult<ForumSearchView.Item> search(String keyword, int page, int size, ForumSearchViewer viewer);
}
