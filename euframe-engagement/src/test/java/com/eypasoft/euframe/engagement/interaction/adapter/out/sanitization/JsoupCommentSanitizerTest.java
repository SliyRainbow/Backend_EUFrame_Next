package com.eypasoft.euframe.engagement.interaction.adapter.out.sanitization;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 文章评论的白名单。与 {@code JsoupForumContentSanitizerTest} 有意重叠：
 * 两边评论区的能力要求是对齐的，所以贴图、代码块、提及这几条在这里也各钉一颗钉子，
 * 哪天有人只改了一边的 Safelist，坏掉的那一边会自己报出来。
 */
class JsoupCommentSanitizerTest {

    private final JsoupCommentSanitizer sanitizer = new JsoupCommentSanitizer();

    @Test
    void dropsScriptAndEventHandlersButKeepsBasicFormatting() {
        String cleaned = sanitizer.sanitize(
                "<p>hello <strong>world</strong></p><script>alert(1)</script><p onclick=\"steal()\">bye</p>");

        assertTrue(cleaned.contains("<strong>world</strong>"));
        assertFalse(cleaned.contains("script"));
        assertFalse(cleaned.contains("onclick"));
    }

    @Test
    void rejectsJavascriptUrlsOnLinksAndImages() {
        String cleaned = sanitizer.sanitize(
                "<a href=\"javascript:alert(1)\">x</a><img src=\"javascript:alert(1)\">");

        assertFalse(cleaned.contains("javascript:"));
    }

    @Test
    void forcesNofollowAndNewTabOnSurvivingLinks() {
        String cleaned = sanitizer.sanitize("<a href=\"https://example.com\">site</a>");

        assertTrue(cleaned.contains("rel=\"noopener noreferrer nofollow ugc\""));
        assertTrue(cleaned.contains("target=\"_blank\""));
    }

    /** 全站统一 URL 策略（B10）：mailto 放行，非法链接摊平，svg 拒绝。 */
    @Test
    void appliesTheUnifiedUrlPolicy() {
        String cleaned = sanitizer.sanitize(
                "<a href=\"mailto:writer@example.com\">mail</a>"
                        + "<a href=\"//evil.test/x\">proto</a>"
                        + "<p><img src=\"https://cdn.evil.test/x.svg\" alt=\"vector\"></p>"
                        + "<p><img src=\"/api/uploads/2026/08/inline.svg\" alt=\"rel-svg\"></p>");

        assertTrue(cleaned.contains("href=\"mailto:writer@example.com\""));
        assertTrue(cleaned.contains("proto"));
        assertFalse(cleaned.contains("<img"));
        assertTrue(cleaned.contains("vector"));
        assertTrue(cleaned.contains("rel-svg"));
    }

    /** 存活图片统一出站加固。 */
    @Test
    void hardensSurvivingImages() {
        String cleaned = sanitizer.sanitize("<p><img src=\"https://cdn.eqmemory.cn/a.png\" alt=\"pic\"></p>");

        assertTrue(cleaned.contains("loading=\"lazy\""));
        assertTrue(cleaned.contains("decoding=\"async\""));
        assertTrue(cleaned.contains("referrerpolicy=\"no-referrer\""));
    }

    /** 贴图：绝对地址与站内上传返回的相对地址都要留下，否则评论区插图等于没插。 */
    @Test
    void keepsAbsoluteAndSiteRelativeImages() {
        String cleaned = sanitizer.sanitize(
                "<p><img src=\"https://cdn.eqmemory.cn/a.png\" alt=\"pic\"></p>"
                        + "<p><img src=\"/api/uploads/2026/08/b.png\" alt=\"\"></p>");

        assertTrue(cleaned.contains("src=\"https://cdn.eqmemory.cn/a.png\""));
        assertTrue(cleaned.contains("alt=\"pic\""));
        assertTrue(cleaned.contains("src=\"/api/uploads/2026/08/b.png\""));
    }

    /** 代码块：前端把 ``` 围栏转成 pre/code，白名单不放行就会被摊平成一行。 */
    @Test
    void keepsCodeBlocksIncludingTheirNewlines() {
        assertEquals("<pre><code>line1\nline2</code></pre>",
                sanitizer.sanitize("<pre><code>line1\nline2</code></pre>"));
        assertTrue(sanitizer.sanitize("<pre><code>if (a &lt; b) return;</code></pre>").contains("a &lt; b"));
    }

    /** 块级标签之间不能留排版换行：展示层把源码换行当 &lt;br&gt; 渲染，会凭空多出空行。 */
    @Test
    void doesNotPrettyPrintBetweenBlocks() {
        assertEquals("<p>说明</p><pre><code>code</code></pre><p>结尾</p>",
                sanitizer.sanitize("<p>说明</p><pre><code>code</code></pre><p>结尾</p>"));
        assertEquals("<p>第一行<br>第二行</p>", sanitizer.sanitize("<p>第一行<br>第二行</p>"));
    }

    @Test
    void keepsNumericMentionMarkersAndFlattensForgedOnes() {
        String cleaned = sanitizer.sanitize(
                "<span data-mention=\"12\">@甲</span>"
                        + "<span data-mention=\"abc\">@乙</span>"
                        + "<span class=\"evil\">丙</span>");

        assertTrue(cleaned.contains("data-mention=\"12\""));
        assertFalse(cleaned.contains("abc"), "非数字 id 的 span 摊平为普通文本");
        assertFalse(cleaned.contains("class"), "span 上除 data-mention 外不留任何属性");
        assertTrue(cleaned.contains("@乙") && cleaned.contains("丙"), "摊平只去标签不丢字");
    }

    /** 内联隐藏块是帖子/作品正文的能力，评论不该有；标签摊平但字要留着。 */
    @Test
    void flattensHideBlocksThatOnlyBelongToArticleBodies() {
        String cleaned = sanitizer.sanitize("<div data-hide=\"vip\">gold</div>");

        assertFalse(cleaned.contains("data-hide"));
        assertTrue(cleaned.contains("gold"));
    }

    @Test
    void textProjectionFlattensMarkupForNotificationsAndLists() {
        assertEquals("看这段 const a = 1", sanitizer.toText("<p>看这段</p><pre><code>const a = 1</code></pre>"));
        assertEquals("", sanitizer.toText("<p>  </p>"), "只有空白的正文投影成空串");
        assertEquals("", sanitizer.toText(null));
    }

    @Test
    void blankInputSanitizesToEmptyString() {
        assertEquals("", sanitizer.sanitize(null));
        assertEquals("", sanitizer.sanitize("   "));
    }
}
