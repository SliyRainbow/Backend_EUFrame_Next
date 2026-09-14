package com.eypasoft.euframe.common.utils;

import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.TextNode;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 全站统一的富文本 URL 安全策略（B10）。作品正文、论坛、评论三个净化器共用这一套规则，
 * 各域只保留自己的标签/属性白名单（论坛的 div[data-hide]、评论的窄标签集等）。
 *
 * <ul>
 *   <li>链接：允许 http/https/mailto 绝对地址（http(s) 必须带 host），以及单个 {@code /} 开头的站内相对地址。</li>
 *   <li>图片：允许 http/https 绝对地址与站内相对地址；svg/svgz 一律拒绝——同源 SVG 被直接打开时可执行脚本。</li>
 *   <li>控制字符、空白、反斜杠、协议相对地址（{@code //host}）、无法解析的地址一律拒绝，不尝试修补。</li>
 *   <li>URL 非法的链接摊平成纯文本；URL 非法的图片移除，alt 文本留在原地。</li>
 *   <li>存活链接强制 {@code target=_blank} 与 {@code rel="noopener noreferrer nofollow ugc"}；
 *       存活图片强制 {@code loading=lazy}、{@code decoding=async}、{@code referrerpolicy=no-referrer}。</li>
 * </ul>
 */
public final class SafeHtmlUrls {

    public static final String LINK_REL = "noopener noreferrer nofollow ugc";

    private static final Set<String> LINK_SCHEMES = Set.of("http", "https", "mailto");
    private static final Set<String> IMAGE_SCHEMES = Set.of("http", "https");
    private static final Pattern IMAGE_DIMENSION = Pattern.compile("^[0-9]{1,5}$");

    private SafeHtmlUrls() {
    }

    /** 校验链接地址；返回可保留的 URL，非法时返回空串。 */
    public static String sanitizeLinkUrl(String raw) {
        return sanitizeUrl(raw, LINK_SCHEMES);
    }

    /** 校验图片地址；规则与链接相同但额外拒绝 svg/svgz（按路径扩展名，相对与绝对地址都查）。 */
    public static String sanitizeImageUrl(String raw) {
        String value = sanitizeUrl(raw, IMAGE_SCHEMES);
        if (value.isEmpty()) return "";

        String path = value;
        if (path.startsWith("/")) {
            int queryStart = path.indexOf('?');
            if (queryStart >= 0) path = path.substring(0, queryStart);
        } else {
            try {
                String uriPath = new URI(value).getPath();
                path = uriPath == null ? "" : uriPath;
            } catch (URISyntaxException ignored) {
                return "";
            }
        }
        String lowerPath = path.toLowerCase(Locale.ROOT);
        return (lowerPath.endsWith(".svg") || lowerPath.endsWith(".svgz")) ? "" : value;
    }

    /**
     * 对文档内所有链接与图片执行统一 URL 策略与出站加固。
     * 必须在各域 Safelist 净化之后调用；宽高属性只在所在域白名单放行时才存在，校验自然生效。
     */
    public static void enforceSafeUrls(Document document) {
        for (Element link : new ArrayList<>(document.select("a"))) {
            String href = sanitizeLinkUrl(link.attr("href"));
            if (href.isEmpty()) {
                link.unwrap();
                continue;
            }
            link.attr("href", href);
            link.attr("target", "_blank");
            link.attr("rel", LINK_REL);
        }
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

    private static String sanitizeUrl(String raw, Set<String> allowedSchemes) {
        String value = normalizeUrl(raw);
        if (value.isEmpty()) return "";

        if (value.startsWith("/")) {
            // 站内相对地址；协议相对（//host）会落到攻击者域名上，拒绝。
            return value.startsWith("//") ? "" : value;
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
