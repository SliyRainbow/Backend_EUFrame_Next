package com.eypasoft.euframe.content.adapter.out.sanitization;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;

import java.util.Set;

/** Shared HTML vocabulary for writes, public search projections and restricted-body reads. */
public final class ContentBodyMarkup {
    public static final Set<String> HIDDEN_RULES = Set.of("signin", "reply", "pass");
    public static final Set<String> QUOTE_TONES = Set.of("default", "red", "blue", "green", "purple", "teal", "yellow", "pink");
    private ContentBodyMarkup() { }

    public static String publicText(String html) {
        return publicText(Jsoup.parseBodyFragment(html == null ? "" : html));
    }

    public static String publicText(Document document) {
        Document visible = document.clone();
        visible.select("[data-hide], [data-hide-locked], [data-spoiler], script, style").remove();
        return visible.body().text();
    }
}
