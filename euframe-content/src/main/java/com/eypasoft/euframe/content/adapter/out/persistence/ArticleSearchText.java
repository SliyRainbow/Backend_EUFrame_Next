package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.adapter.out.sanitization.ContentBodyMarkup;

/** Search is a rebuildable persistence projection, never an alternative source for rendering HTML. */
final class ArticleSearchText {
    private ArticleSearchText() { }

    static String from(String title, String summary, String html) {
        return (title == null ? "" : title) + "\n" + (summary == null ? "" : summary) + "\n"
                + ContentBodyMarkup.publicText(html);
    }
}
