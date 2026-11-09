package com.eypasoft.euframe.common.utils;

import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import com.eypasoft.euframe.common.exception.BusinessException;

import java.util.List;

/** Canonical disclosure structure shared by rich-text writers. Contains no access-control rules. */
public final class RichTextDisclosures {
    private RichTextDisclosures() { }

    public static void normalize(Document document) {
        for (Element details : document.select("details")) {
            Element summary = details.children().stream().filter(child -> child.normalName().equals("summary"))
                    .findFirst().orElse(null);
            if (summary != null && !summary.select("[data-hide], [data-hide-locked], [data-spoiler]").isEmpty()) {
                throw new BusinessException(400, "折叠标题不能包含隐藏内容");
            }
            String title = summary == null ? "Details" : summary.text().strip();
            if (summary != null) summary.remove();
            Element content = new Element("div").attr("data-details-body", "");
            for (var child : List.copyOf(details.childNodes())) content.appendChild(child);
            for (Element wrapper : List.copyOf(content.children())) {
                if (wrapper.normalName().equals("div") && wrapper.hasAttr("data-details-body")) wrapper.unwrap();
            }
            details.empty().appendElement("summary").text(title.isEmpty() ? "Details" : title.substring(0, Math.min(160, title.length())));
            details.appendChild(content);
        }
        for (Element summary : document.select("summary")) {
            if (summary.parent() == null || !summary.parent().normalName().equals("details")) summary.unwrap();
        }
        for (Element body : document.select("div[data-details-body]")) {
            if (body.parent() == null || !body.parent().normalName().equals("details")) body.removeAttr("data-details-body");
        }
        for (Element spoiler : document.select("span[data-spoiler]")) spoiler.attr("data-spoiler", "");
    }
}
