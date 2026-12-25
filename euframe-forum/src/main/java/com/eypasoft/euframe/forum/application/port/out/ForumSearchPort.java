package com.eypasoft.euframe.forum.application.port.out;

import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.TopicRecord;
import com.eypasoft.euframe.forum.application.query.ForumSearchViewer;

import java.util.List;

/**
 * 论坛主题全文检索出站端口。
 *
 * <p>默认由外部检索引擎（Meilisearch）配合关系型权限复核实现，未启用或熔断时透明退回数据库检索。</p>
 */
public interface ForumSearchPort {

    record SearchSlice(List<TopicRecord> items, long totalElements) { }

    SearchSlice search(String keyword, PageWindow window, ForumSearchViewer viewer);
}
