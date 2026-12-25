package com.eypasoft.euframe.engagement.interaction.adapter.out.sanitization;

import com.eypasoft.euframe.common.utils.SafeHtml;
import com.eypasoft.euframe.common.utils.SafeHtmlUrls;
import com.eypasoft.euframe.engagement.interaction.application.port.out.CommentContentSanitizerPort;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.safety.Safelist;
import org.springframework.stereotype.Component;

import java.util.regex.Pattern;

/**
 * 评论富文本白名单。
 *
 * 比论坛正文更窄：评论没有内联隐藏块（付费/回复可见那一套是帖子和作品正文的能力），
 * 只保留讨论真正用得上的排版 —— 段落、换行、基础强调、列表、引用、代码块、链接、贴图，
 * 外加 @ 提及标记。放行范围与论坛回复一致，这样两边评论区的能力是对齐的。
 * URL 安全策略（协议、相对地址、svg、出站加固）全站统一，见 {@link SafeHtmlUrls}。
 */
@Component
public class JsoupCommentSanitizer implements CommentContentSanitizerPort {

    /** 提及 id 必须是纯数字；宽松匹配会让 data-mention 变成任意属性注入点。 */
    private static final Pattern MENTION_ID = Pattern.compile("\\d{1,19}");

    private static final Safelist SAFELIST = new Safelist()
            .addTags("p", "br", "strong", "b", "em", "i", "u", "s", "del",
                    "ul", "ol", "li", "blockquote", "code", "pre", "a", "img", "span")
            .addAttributes("a", "href")
            .addAttributes("img", "src", "alt")
            .addAttributes("span", "data-mention")
            .addProtocols("a", "href", "http", "https", "mailto")
            .addProtocols("img", "src", "http", "https")
            // 站内图片是相对地址（/api/v1/media/…），不保留就会被协议白名单判掉；
            // 精确规则由 SafeHtmlUrls 统一把关。
            .preserveRelativeLinks(true);

    @Override
    public String sanitize(String html) {
        if (html == null || html.isBlank()) return "";
        Document document = SafeHtml.parseClean(html, SAFELIST);
        // span 只允许作为提及标记存在；id 非纯数字或缺失的一律摊平成普通文本
        for (Element span : document.select("span")) {
            String mentionId = span.attr("data-mention").trim();
            if (MENTION_ID.matcher(mentionId).matches()) span.attr("data-mention", mentionId);
            else span.unwrap();
        }
        SafeHtmlUrls.enforceSafeUrls(document);
        return SafeHtml.render(document);
    }

    @Override
    public String toText(String html) {
        return SafeHtml.toText(html);
    }
}
