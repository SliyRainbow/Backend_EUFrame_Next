package com.eypasoft.euframe.content.adapter.out.persistence;

import org.jsoup.Jsoup;

/** Search is a rebuildable persistence projection, never an alternative source for rendering HTML. */
final class ArticleSearchText {
    private ArticleSearchText() { }

    static String from(String title, String summary, String html) {
        return (title == null ? "" : title) + "\n" + (summary == null ? "" : summary) + "\n"
                + Jsoup.parseBodyFragment(html == null ? "" : html).text();
    }
}
