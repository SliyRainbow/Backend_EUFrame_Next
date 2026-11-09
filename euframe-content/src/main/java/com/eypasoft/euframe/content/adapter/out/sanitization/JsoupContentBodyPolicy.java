package com.eypasoft.euframe.content.adapter.out.sanitization;

import com.eypasoft.euframe.content.application.port.out.ContentBodyPolicyPort;
import org.jsoup.Jsoup;
import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.stream.Collectors;

@Component
public class JsoupContentBodyPolicy implements ContentBodyPolicyPort {
    @Override
    public java.util.List<Set<String>> assetRestrictions(String html, long assetId) {
        if (html == null || !html.contains("data-hide")) return java.util.List.of(Set.of());
        var paths = new java.util.ArrayList<Set<String>>();
        String path = "/api/content/media-assets/" + assetId + "/content";
        for (var element : Jsoup.parseBodyFragment(html).select("img[src], a[href]")) {
            String url = element.attr(element.tagName().equals("img") ? "src" : "href");
            if (!url.equals(path) && !url.startsWith(path + "?")) continue;
            Set<String> required = new java.util.HashSet<>();
            for (var ancestor : element.parents()) {
                if (ancestor.hasAttr("data-hide")) required.add(ancestor.attr("data-hide"));
            }
            if (required.isEmpty()) return java.util.List.of(Set.of());
            paths.add(Set.copyOf(required));
        }
        // A registered attachment without a body occurrence follows its existing attachment policy.
        return paths.isEmpty() ? java.util.List.of(Set.of()) : java.util.List.copyOf(paths);
    }

    @Override
    public Set<String> restrictions(String html) {
        if (html == null || !html.contains("data-hide")) return Set.of();
        return Jsoup.parseBodyFragment(html).select("[data-hide]").stream()
                .map(block -> block.attr("data-hide")).collect(Collectors.toUnmodifiableSet());
    }

    @Override
    public String gate(String html, Set<String> granted) {
        if (html == null || !html.contains("data-hide")) return html;
        var document = Jsoup.parseBodyFragment(html);
        // Outer denied blocks are emptied first. Descendants detached by that operation cannot leak back.
        for (var block : document.select("[data-hide]")) {
            String rule = block.attr("data-hide");
            if (ContentBodyMarkup.HIDDEN_RULES.contains(rule) && granted.contains(rule)) continue;
            block.empty().clearAttributes().attr("data-hide-locked",
                    ContentBodyMarkup.HIDDEN_RULES.contains(rule) ? rule : "restricted");
        }
        document.outputSettings().prettyPrint(false);
        return document.body().html();
    }
}
