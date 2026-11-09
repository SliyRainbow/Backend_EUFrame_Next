package com.eypasoft.euframe.content.adapter.out.export;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Entities;
import org.jsoup.nodes.TextNode;
import org.jsoup.safety.Cleaner;
import org.jsoup.safety.Safelist;
import java.util.regex.Pattern;

/** Offline text editions do not embed executable markup or fetch external illustrations. */
final class EbookText {
    private static final Pattern INVALID_XML = Pattern.compile("[^\\x{9}\\x{A}\\x{D}\\x{20}-\\x{D7FF}\\x{E000}-\\x{FFFD}\\x{10000}-\\x{10FFFF}]");
    private static final Safelist TAGS = new Safelist().addTags("p", "br", "div", "span", "strong", "b", "em", "i", "u",
            "s", "blockquote", "pre", "code", "h1", "h2", "h3", "h4", "hr", "ul", "ol", "li", "sup", "sub");
    private EbookText() { }

    static Document document(String html) {
        Document source = Jsoup.parseBodyFragment(html == null ? "" : html);
        source.select("script,style,iframe,object,embed,video,audio").remove();
        source.select("summary").forEach(element -> element.tagName("p"));
        source.select("details").forEach(element -> element.tagName("div"));
        for (var image : source.select("img")) {
            image.replaceWith(new TextNode(image.attr("alt").isBlank() ? "[插图]" : "[" + image.attr("alt") + "]"));
        }
        Document result = new Cleaner(TAGS).clean(source);
        result.outputSettings().syntax(Document.OutputSettings.Syntax.xml).escapeMode(Entities.EscapeMode.xhtml).prettyPrint(false);
        return result;
    }

    static String plain(String html) {
        Document doc = document(html);
        doc.select("br,hr").forEach(element -> element.replaceWith(new TextNode("\n")));
        doc.select("p,div,blockquote,pre,h1,h2,h3,h4,li").forEach(element -> element.appendChild(new TextNode("\n\n")));
        return doc.body().wholeText().replace('\u00a0', ' ').replaceAll("\\n[ \\t]+", "\n")
                .replaceAll("\\n{3,}", "\n\n").strip();
    }

    static String xml(String value) {
        if (value == null) return "";
        return value.replaceAll("[\\p{Cntrl}&&[^\\n\\r\\t]]", "")
                .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;");
    }

    static String xmlCharacters(String value) {
        return INVALID_XML.matcher(value).replaceAll("");
    }
}
