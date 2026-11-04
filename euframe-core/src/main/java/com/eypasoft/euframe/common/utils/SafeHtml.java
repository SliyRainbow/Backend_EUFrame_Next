package com.eypasoft.euframe.common.utils;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.jsoup.safety.Safelist;

import java.util.List;

/**
 * 富文本净化的公共外壳。
 *
 * 白名单是各域自己的策略（论坛正文要放行内联隐藏块，评论不需要），所以不在这里收口；
 * 这里只负责每个调用方都要做、而且都踩过坑的两件机械活：
 *
 * <ol>
 *   <li>用**保留相对地址**的 {@code Jsoup.clean(html, safelist)} 重载。带 OutputSettings 的
 *       四参重载会把站内相对地址（如 {@code /api/content/media-assets/…}）判掉，{@code preserveRelativeLinks} 也救不回来。</li>
 *   <li>清掉排版换行。clean 的默认输出会在块级标签之间和 {@code <br>} 之后插换行，
 *       而展示层把源码换行当 {@code <br>} 渲染，留着就是每段之间凭空多一行空行。</li>
 * </ol>
 *
 * 用法是「先 {@link #parseClean} 拿到可继续加工的文档，加工完再 {@link #render}」，
 * 中间那段留给各域做自己的语义收紧（论坛的 div[data-hide]、span[data-mention] 就在那里）。
 */
public final class SafeHtml {

    private SafeHtml() {
    }

    /** 按白名单净化并解析成可继续加工的文档。白名单需自行 {@code preserveRelativeLinks(true)}。 */
    public static Document parseClean(String html, Safelist safelist) {
        return Jsoup.parseBodyFragment(Jsoup.clean(html, safelist));
    }

    /** 输出 body 内的 HTML：不排版，且不留排版换行。 */
    public static String render(Document document) {
        dropLayoutWhitespace(document);
        document.outputSettings().prettyPrint(false);
        return document.body().html().trim();
    }

    /** 纯文本投影，用于摘要、通知快照、列表回显。 */
    public static String toText(String html) {
        if (html == null || html.isBlank()) return "";
        return Jsoup.parse(html).text().trim();
    }

    /** 截断到 maxLength，超出补省略号；用于通知与列表摘要。 */
    public static String excerpt(String html, int maxLength) {
        if (maxLength <= 0) return "";
        String text = toText(html);
        return text.length() <= maxLength ? text : text.substring(0, maxLength) + "…";
    }

    /**
     * 清掉排版留下的换行。
     *
     * 按 HTML 自己的规则处理：{@code <pre>} 之外的任意空白串本来就等价于一个空格，含换行的折叠掉
     * 不改变语义；再把紧贴换行位置（块级元素、{@code <br>}、父节点首尾）的那个空格去掉，空了就删节点。
     * 行内元素之间真正起分词作用的空格不含换行，压根不进这个分支。
     */
    private static void dropLayoutWhitespace(Document document) {
        for (Element element : document.body().getAllElements()) {
            if (element.closest("pre") != null) continue;
            for (TextNode text : List.copyOf(element.textNodes())) {
                String whole = text.getWholeText();
                if (whole.indexOf('\n') < 0) continue;
                String collapsed = whole.replaceAll("\\s*\\n\\s*", " ");
                if (breaksLine(text.previousSibling())) collapsed = collapsed.stripLeading();
                if (breaksLine(text.nextSibling())) collapsed = collapsed.stripTrailing();
                if (collapsed.isEmpty()) text.remove();
                else text.text(collapsed);
            }
        }
    }

    /** 排版换行只出现在这些位置旁边：块级元素、{@code <br>}，以及父节点的首尾（sibling 为 null）。 */
    private static boolean breaksLine(Node sibling) {
        if (sibling == null) return true;
        if (!(sibling instanceof Element element)) return false;
        return element.tag().isBlock() || "br".equals(element.normalName());
    }
}
