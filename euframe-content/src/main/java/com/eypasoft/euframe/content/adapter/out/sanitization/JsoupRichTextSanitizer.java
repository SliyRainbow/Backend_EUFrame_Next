package com.eypasoft.euframe.content.adapter.out.sanitization;

import com.eypasoft.euframe.common.utils.SafeHtmlUrls;
import com.eypasoft.euframe.common.utils.RichTextDisclosures;
import com.eypasoft.euframe.content.application.port.out.RichTextSanitizerPort;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.safety.Cleaner;
import org.jsoup.safety.Safelist;
import org.jsoup.select.Elements;
import org.springframework.stereotype.Component;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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
                    "a", "img", "span", "hr", "div", "sup", "sub", "details", "summary"
            )
            .addAttributes("div", "data-hide", "data-details-body")
            .addAttributes("span", "data-spoiler")
            .addAttributes("blockquote", "data-tone")
            .addAttributes("a", "href", "title")
            .addAttributes("img", "src", "alt", "title", "width", "height")
            .addProtocols("a", "href", "http", "https", "mailto")
            .addProtocols("img", "src", "http", "https")
            .preserveRelativeLinks(true);

    private static final Document.OutputSettings OUTPUT_SETTINGS = new Document.OutputSettings().prettyPrint(false);

    /**
     * 本站插图的地址形态，即 MediaAssetContentController 的 {@code GET /api/content/media-assets/{id}/content}。
     * id 限 18 位以内，保证落在 long 范围里。
     */
    private static final Pattern SITE_ASSET_IMAGE =
            Pattern.compile("^/api/content/media-assets/([1-9][0-9]{0,17})/content(?:\\?.*)?$");

    @Override
    public String sanitize(String html) {
        if (html == null || html.isBlank()) return "";
        return clean(html).body().html();
    }

    @Override
    public EmbeddedImages embeddedImages(String sanitizedHtml) {
        if (sanitizedHtml == null || sanitizedHtml.isBlank()) return EmbeddedImages.NONE;
        return imagesOf(Jsoup.parseBodyFragment(sanitizedHtml));
    }

    @Override
    public SanitizedBody sanitizeBody(String html) {
        if (html == null || html.isBlank()) return SanitizedBody.EMPTY;
        Document clean = clean(html);
        return new SanitizedBody(clean.body().html(), clean.body().text(), imagesOf(clean));
    }

    private static Document clean(String html) {
        Document dirty = Jsoup.parseBodyFragment(html, INTERNAL_BASE_URI);
        dirty.select("script, iframe, object, style").remove();
        // Unknown restrictions must never turn into public content after sanitization.
        for (Element block : dirty.select("[data-hide]")) {
            if (!block.tagName().equals("div") || !ContentBodyMarkup.HIDDEN_RULES.contains(block.attr("data-hide"))) {
                throw new com.eypasoft.euframe.common.exception.BusinessException(400, "不支持的隐藏内容规则");
            }
        }
        if (!dirty.select("[data-hide-locked]").isEmpty()) {
            throw new com.eypasoft.euframe.common.exception.BusinessException(400, "请使用编辑器中的隐藏内容区块");
        }

        Document clean = new Cleaner(ARTICLE_SAFELIST).clean(dirty);
        clean.outputSettings(OUTPUT_SETTINGS);
        RichTextDisclosures.normalize(clean);
        for (Element div : clean.select("div:not([data-hide]):not([data-details-body])")) div.unwrap();
        for (Element quote : clean.select("blockquote[data-tone]")) {
            if (!ContentBodyMarkup.QUOTE_TONES.contains(quote.attr("data-tone"))) quote.removeAttr("data-tone");
        }
        SafeHtmlUrls.enforceSafeUrls(clean);
        return clean;
    }

    private static EmbeddedImages imagesOf(Document document) {
        Elements images = document.select("img[src]");
        Set<Long> siteAssetIds = new LinkedHashSet<>();
        for (Element image : images) {
            Matcher matcher = SITE_ASSET_IMAGE.matcher(image.attr("src"));
            if (matcher.matches()) siteAssetIds.add(Long.parseLong(matcher.group(1)));
        }
        return new EmbeddedImages(images.size(), List.copyOf(siteAssetIds));
    }
}
