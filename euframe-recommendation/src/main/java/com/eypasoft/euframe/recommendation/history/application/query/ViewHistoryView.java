package com.eypasoft.euframe.recommendation.history.application.query;

import com.eypasoft.euframe.content.application.query.ContentFeedView;

import java.time.Instant;
import java.util.List;

public final class ViewHistoryView {

    private ViewHistoryView() { }

    /** @param content 与首页信息流同一套卡片，前端复用同一个映射 */
    public record Entry(Instant viewedAt, ContentFeedView.Item content) { }

    /** hasStoredEntries includes records on this page whose works are no longer visible. */
    public record Page(List<Entry> entries, String nextCursor, boolean hasMore, boolean hasStoredEntries) {
        public Page {
            entries = List.copyOf(entries);
        }
    }
}
