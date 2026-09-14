package com.eypasoft.euframe.content.adapter.out.sanitization;

import com.eypasoft.euframe.common.utils.SafeHtmlUrls;
import com.eypasoft.euframe.content.application.port.out.RichTextSanitizerPort;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.safety.Cleaner;
import org.jsoup.safety.Safelist;
import org.springframework.stereotype.Component;

/**
 * 作品正文富文本白名单。标签/属性集是 content 域自己的（标题层级、图片宽高、hr 等），
 * URL 安全策略全站统一，见 {@link SafeHtmlUrls}。
 */
@Component
public class JsoupRichTextSanitizer implements RichTextSanitizerPort {

    private static final String INTERNAL_BASE_URI = "https://rich-text.invalid/";

    private static final Safelist ARTICLE_SAFELIST = Safelist.none()
            .addTags(
                    "p", "br", "h1", "h2", "h3", "h4", "h5", "h6",
                    "strong", "b", "em", "i", "u", "s", "strike",
                    "ul", "ol", "li", "blockquote", "code", "pre",
                    "a", "img", "span", "hr"
            )
            .addAttributes("a", "href", "title")
            .addAttributes("img", "src", "alt", "title", "width", "height")
            .addProtocols("a", "href", "http", "https", "mailto")
            .addProtocols("img", "src", "http", "https")
            .preserveRelativeLinks(true);

    private static final Document.OutputSettings OUTPUT_SETTINGS = new Document.OutputSettings().prettyPrint(false);

    @Override
    public String sanitize(String html) {
        if (html == null || html.isBlank()) return "";

        Document dirty = Jsoup.parseBodyFragment(html, INTERNAL_BASE_URI);
        dirty.select("script, iframe, object, style").remove();

        Document clean = new Cleaner(ARTICLE_SAFELIST).clean(dirty);
        clean.outputSettings(OUTPUT_SETTINGS);
        SafeHtmlUrls.enforceSafeUrls(clean);
        return clean.body().html();
    }
}
