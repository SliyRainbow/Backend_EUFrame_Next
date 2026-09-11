package com.eypasoft.euframe.content.adapter.out.sanitization;

import com.eypasoft.euframe.content.application.port.out.RichTextSanitizerPort;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.TextNode;
import org.jsoup.safety.Cleaner;
import org.jsoup.safety.Safelist;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

@Component
public class JsoupRichTextSanitizer implements RichTextSanitizerPort {

    private static final String INTERNAL_BASE_URI = "https://rich-text.invalid/";
    private static final String LINK_REL = "noopener noreferrer nofollow ugc";
    private static final Pattern INTERNAL_MEDIA_PATH =
            Pattern.compile("^/api/content/media-assets/[0-9]+/content$");
    private static final Pattern IMAGE_DIMENSION = Pattern.compile("^[0-9]{1,5}$");
    private static final Set<String> LINK_SCHEMES = Set.of("http", "https", "mailto");
    private static final Set<String> IMAGE_SCHEMES = Set.of("http", "https");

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
        validateLinks(clean);
        validateImages(clean);
        return clean.body().html();
    }

    private static void validateLinks(Document document) {
        for (Element link : new ArrayList<>(document.select("a"))) {
            String href = sanitizeUrl(link.attr("href"), LINK_SCHEMES, true);
            if (href.isEmpty()) {
                link.unwrap();
                continue;
            }
            link.attr("href", href);
            link.attr("target", "_blank");
            link.attr("rel", LINK_REL);
        }
    }

    private static void validateImages(Document document) {
        for (Element image : new ArrayList<>(document.select("img"))) {
            String src = sanitizeImageUrl(image.attr("src"));
            if (src.isEmpty()) {
                String alt = image.attr("alt");
                if (!alt.isEmpty()) image.before(new TextNode(alt));
                image.remove();
                continue;
            }

            image.attr("src", src);
            sanitizeDimension(image, "width");
            sanitizeDimension(image, "height");
            image.attr("loading", "lazy");
            image.attr("decoding", "async");
            image.attr("referrerpolicy", "no-referrer");
        }
    }

    private static String sanitizeImageUrl(String raw) {
        String value = normalizeUrl(raw);
        if (value.isEmpty()) return "";
        if (INTERNAL_MEDIA_PATH.matcher(value).matches()) return value;

        String safe = sanitizeUrl(value, IMAGE_SCHEMES, false);
        if (safe.isEmpty()) return "";
        try {
            String path = new URI(safe).getPath();
            if (path != null) {
                String lowerPath = path.toLowerCase(Locale.ROOT);
                if (lowerPath.endsWith(".svg") || lowerPath.endsWith(".svgz")) return "";
            }
        } catch (URISyntaxException ignored) {
            return "";
        }
        return safe;
    }

    private static String sanitizeUrl(String raw, Set<String> allowedSchemes, boolean allowInternalPath) {
        String value = normalizeUrl(raw);
        if (value.isEmpty()) return "";

        if (value.startsWith("/")) {
            return allowInternalPath && !value.startsWith("//") ? value : "";
        }

        try {
            URI uri = new URI(value);
            String scheme = uri.getScheme();
            if (scheme == null || !allowedSchemes.contains(scheme.toLowerCase(Locale.ROOT))) return "";
            if ((scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https")) && uri.getHost() == null) return "";
            return value;
        } catch (URISyntaxException ignored) {
            // Invalid and ambiguous URLs are removed rather than repaired.
        }
        return "";
    }

    private static String normalizeUrl(String raw) {
        String value = raw == null ? "" : raw.strip();
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (character <= 0x20 || character == 0x7f || character == '\\') return "";
        }
        return value;
    }

    private static void sanitizeDimension(Element image, String attribute) {
        String raw = image.attr(attribute);
        if (!IMAGE_DIMENSION.matcher(raw).matches()) {
            image.removeAttr(attribute);
            return;
        }
        int value = Integer.parseInt(raw);
        if (value < 1 || value > 10_000) {
            image.removeAttr(attribute);
            return;
        }
        image.attr(attribute, Integer.toString(value));
    }
}
