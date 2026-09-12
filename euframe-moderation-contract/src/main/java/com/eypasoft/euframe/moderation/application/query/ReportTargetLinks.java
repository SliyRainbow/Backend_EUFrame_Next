package com.eypasoft.euframe.moderation.application.query;

import java.util.Map;

/** Relative links used by report projections, shared by the target adapters. */
public final class ReportTargetLinks {
    private static final Map<String, String> ARTICLE_ROUTES = Map.of(
            "VIDEO", "/video/", "MUSIC", "/music/", "GALLERY", "/gallery/",
            "GAME", "/games/", "LITERATURE", "/literature/");
    private ReportTargetLinks() { }

    public static String article(String type, long id) {
        String route = type == null ? null : ARTICLE_ROUTES.get(type);
        return route == null ? "" : route + id;
    }

    public static String topic(long id) { return "/community/topic/" + id; }
    public static String user(long id) { return "/user/" + id; }
}
