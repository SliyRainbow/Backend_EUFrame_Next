package com.eypasoft.euframe.commerce.product.adapter.out.sanitization;

import com.eypasoft.euframe.commerce.product.application.port.out.ProductDescriptionSanitizer;
import com.eypasoft.euframe.commerce.product.domain.ProductListing;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.utils.RichTextDisclosures;
import com.eypasoft.euframe.common.utils.SafeHtmlUrls;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.jsoup.safety.Cleaner;
import org.jsoup.safety.Safelist;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Pattern;

/** 商品详情仅允许公开图文与基础排版，URL 策略复用全站规则。 */
@Component
public class JsoupProductDescriptionSanitizer implements ProductDescriptionSanitizer {
    private static final Safelist ALLOWED = Safelist.none()
            .addTags("p", "br", "h1", "h2", "h3", "h4", "h5", "h6", "strong", "b", "em", "i", "u", "s", "strike",
                    "ul", "ol", "li", "blockquote", "code", "pre", "a", "img", "span", "hr", "div", "sup", "sub", "details", "summary")
            .addAttributes("a", "href", "title")
            .addAttributes("img", "src", "alt", "title", "width", "height")
            .addAttributes("blockquote", "data-tone")
            .addAttributes("span", "data-spoiler")
            .addAttributes("div", "data-details-body")
            .addProtocols("a", "href", "http", "https", "mailto")
            .addProtocols("img", "src", "http", "https").preserveRelativeLinks(true);
    private static final Pattern ASSET_PATH = Pattern.compile("^/api/content/media-assets/([1-9][0-9]{0,18})/content$");
    private static final Set<String> QUOTE_TONES = Set.of("default", "red", "blue", "green", "purple", "teal", "yellow", "pink");

    @Override
    public SanitizedDescription sanitize(String html) {
        if (html == null || html.isBlank()) return new SanitizedDescription(null, Set.of());
        if (html.length() > ProductListing.DESCRIPTION_MAX_LENGTH) {
            throw new BusinessException(400, "commerce.product.description_too_long", "商品详情过长");
        }
        var dirty = Jsoup.parseBodyFragment(html, "https://product-description.invalid/");
        if (!dirty.select("[data-hide], [data-hide-locked]").isEmpty()) {
            throw new BusinessException(400, "commerce.product.description_restriction", "商品详情不支持隐藏内容");
        }
        dirty.select("script, iframe, object, style").remove();
        var clean = new Cleaner(ALLOWED).clean(dirty);
        clean.outputSettings().prettyPrint(false);
        RichTextDisclosures.normalize(clean);
        clean.select("div:not([data-details-body])").unwrap();
        for (Element quote : clean.select("blockquote[data-tone]")) {
            if (!QUOTE_TONES.contains(quote.attr("data-tone"))) quote.removeAttr("data-tone");
        }
        SafeHtmlUrls.enforceSafeUrls(clean);
        var images = clean.select("img[src]");
        if (images.size() > ProductListing.DESCRIPTION_MAX_IMAGES) {
            throw new BusinessException(400, "commerce.product.description_images_exceeded", "商品详情图片过多");
        }
        Set<Long> assetIds = new LinkedHashSet<>();
        for (Element image : images) {
            String src = image.attr("src");
            String path;
            try {
                path = URI.create(src).getPath();
            } catch (IllegalArgumentException invalidUrl) {
                image.remove();
                continue;
            }
            var match = ASSET_PATH.matcher(path == null ? "" : path);
            if (match.matches()) {
                try {
                    long id = Long.parseLong(match.group(1));
                    assetIds.add(id);
                    image.attr("src", "/api/content/media-assets/" + id + "/content");
                } catch (NumberFormatException invalid) {
                    throw new BusinessException(400, "commerce.product.description_image_invalid", "商品详情图片无效");
                }
            } else if (src.startsWith("/")) {
                image.remove();
            }
        }
        String result = clean.body().html().trim();
        if (result.length() > ProductListing.DESCRIPTION_MAX_LENGTH) {
            throw new BusinessException(400, "commerce.product.description_too_long", "商品详情过长");
        }
        if (clean.body().text().isBlank() && clean.select("img, hr").isEmpty()) result = null;
        return new SanitizedDescription(result, assetIds);
    }
}
