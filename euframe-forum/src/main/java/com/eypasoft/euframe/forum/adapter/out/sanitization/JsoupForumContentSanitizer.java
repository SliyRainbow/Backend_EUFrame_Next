package com.eypasoft.euframe.forum.adapter.out.sanitization;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.utils.SafeHtml;
import com.eypasoft.euframe.common.utils.SafeHtmlUrls;
import com.eypasoft.euframe.common.utils.RichTextDisclosures;
import com.eypasoft.euframe.forum.application.port.out.ForumContentSanitizerPort;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.safety.Safelist;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 论坛富文本白名单。比 content 域更窄：只保留讨论所需的基础排版。
 * div[data-hide] 是内联隐藏块容器（signin/reply/vip/pay），读路径按查看者权限裁剪；
 * span[data-mention] 是 @ 提及标记，值为用户 id，非数字的一律摊平成普通文本。
 * URL 安全策略（协议、相对地址、svg、出站加固）全站统一，见 {@link SafeHtmlUrls}。
 */
@Component
public class JsoupForumContentSanitizer implements ForumContentSanitizerPort {
    private static final Set<String> HIDE_TYPES = Set.of("signin", "reply", "vip", "pay");
    private static final Pattern SITE_IMAGE = Pattern.compile("^/api/v1/media/([1-9][0-9]{0,18})/content(?:[?#].*)?$");
    /** 提及 id 必须是纯数字；宽松匹配会让 data-mention 变成任意属性注入点。 */
    private static final Pattern MENTION_ID = Pattern.compile("\\d{1,19}");

    private static final Safelist SAFELIST = new Safelist()
            .addTags("p", "br", "h2", "h3", "strong", "b", "em", "i", "u", "s", "del",
                    "ul", "ol", "li", "blockquote", "code", "pre", "a", "img", "div", "span", "details", "summary")
            .addAttributes("a", "href")
            .addAttributes("img", "src", "alt")
            .addAttributes("div", "data-hide", "data-details-body")
            .addAttributes("blockquote", "data-tone")
            .addAttributes("span", "data-mention", "data-spoiler")
            .addProtocols("a", "href", "http", "https", "mailto")
            .addProtocols("img", "src", "http", "https")
            // 站内图片是相对地址（/api/v1/media/…）。不保留相对链接的话，Jsoup 会把它
            // 按空 baseUri 解析成空串、再被协议白名单判掉——自家图片一贴就消失。
            // 相对地址天然带不了 javascript: 这类协议；精确规则由 SafeHtmlUrls 统一把关。
            .preserveRelativeLinks(true);

    @Override
    public String sanitize(String html) {
        if (html == null || html.isBlank()) return "";
        Document document = SafeHtml.parseClean(html, SAFELIST);
        RichTextDisclosures.normalize(document);
        for (Element quote : document.select("blockquote[data-tone]")) {
            if (!Set.of("default", "red", "blue", "green", "purple", "teal", "yellow", "pink").contains(quote.attr("data-tone"))) {
                quote.removeAttr("data-tone");
            }
        }
        // div 只允许作为隐藏块容器存在；类型非法或缺失的 div 摊平为普通内容
        for (Element div : document.select("div")) {
            String type = div.attr("data-hide").trim().toLowerCase(Locale.ROOT);
            if (div.hasAttr("data-details-body")) continue;
            if (HIDE_TYPES.contains(type)) {
                div.attr("data-hide", type);
            } else {
                div.unwrap();
            }
        }
        // span 只允许作为提及标记存在；id 非纯数字或缺失的 span 摊平为普通文本
        for (Element span : document.select("span")) {
            if (span.hasAttr("data-spoiler")) {
                span.removeAttr("data-mention");
                continue;
            }
            String mentionId = span.attr("data-mention").trim();
            if (MENTION_ID.matcher(mentionId).matches()) {
                span.attr("data-mention", mentionId);
            } else {
                span.unwrap();
            }
        }
        SafeHtmlUrls.enforceSafeUrls(document);
        return SafeHtml.render(document);
    }

    @Override
    public Set<Long> siteImageIds(String coverImage, String sanitizedHtml) {
        Set<Long> ids = new HashSet<>();
        if (coverImage != null) addImageId(ids, coverImage.trim());
        if (sanitizedHtml != null && sanitizedHtml.contains("/api/v1/media/")) {
            for (Element image : Jsoup.parseBodyFragment(sanitizedHtml).select("img[src]")) {
                addImageId(ids, image.attr("src"));
            }
        }
        return Set.copyOf(ids);
    }

    private static void addImageId(Set<Long> ids, String source) {
        var matcher = SITE_IMAGE.matcher(source);
        if (!matcher.matches()) return;
        try {
            ids.add(Long.parseLong(matcher.group(1)));
        } catch (NumberFormatException invalid) {
            throw new BusinessException(400, "图片标识无效");
        }
    }

    @Override
    public String toExcerpt(String html, int maxLength) {
        return SafeHtml.excerpt(html, maxLength);
    }

    @Override
    public String stripHiddenBlocks(String html) {
        if (html == null || html.isBlank() || !html.contains("data-hide")) return html == null ? "" : html;
        Document document = Jsoup.parseBodyFragment(html);
        document.select("div[data-hide]").remove();
        document.outputSettings().prettyPrint(false);
        return document.body().html();
    }

    @Override
    public java.util.List<String> previewImages(String html, int limit) {
        if (html == null || html.isBlank() || limit <= 0) return java.util.List.of();
        Document document = Jsoup.parseBodyFragment(html);
        document.select("div[data-hide]").remove();
        var sources = new java.util.LinkedHashSet<String>();
        for (Element image : document.select("img[src]")) {
            String source = image.attr("src").trim();
            if (isPreviewable(source) && sources.add(source) && sources.size() == limit) break;
        }
        return java.util.List.copyOf(sources);
    }

    /** 入库前已经过 SafeHtmlUrls，这里再按预览场景收紧一次：只要能直接当 <img src> 用的地址。 */
    private static boolean isPreviewable(String source) {
        String lower = source.toLowerCase(java.util.Locale.ROOT);
        return lower.startsWith("https://") || lower.startsWith("http://")
                || (source.startsWith("/") && !source.startsWith("//"));
    }

    @Override
    public String gateHiddenBlocks(String html, Set<String> grantedTypes) {
        if (html == null || html.isBlank() || !html.contains("data-hide")) return html == null ? "" : html;
        Document document = Jsoup.parseBodyFragment(html);
        for (Element block : document.select("div[data-hide]")) {
            String type = block.attr("data-hide");
            if (grantedTypes.contains(type)) continue;
            // 剥掉受限内容，仅保留占位符供前端渲染解锁引导
            block.empty();
            block.attr("data-hide-locked", type);
            block.removeAttr("data-hide");
        }
        document.outputSettings().prettyPrint(false);
        return document.body().html();
    }
}
