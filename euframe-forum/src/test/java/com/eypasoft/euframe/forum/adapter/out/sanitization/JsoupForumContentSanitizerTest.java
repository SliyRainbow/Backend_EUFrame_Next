package com.eypasoft.euframe.forum.adapter.out.sanitization;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JsoupForumContentSanitizerTest {

    private final JsoupForumContentSanitizer sanitizer = new JsoupForumContentSanitizer();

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

    /** 全站统一 URL 策略（B10）：mailto 与站内相对地址在三个域里行为一致。 */
    @Test
    void keepsMailtoAndSiteRelativeLinks() {
        String cleaned = sanitizer.sanitize(
                "<a href=\"mailto:writer@example.com\">mail</a><a href=\"/api/uploads/2026/08/a.png\">file</a>");

        assertTrue(cleaned.contains("href=\"mailto:writer@example.com\""));
        assertTrue(cleaned.contains("href=\"/api/uploads/2026/08/a.png\""));
    }

    /** 非法 URL 的链接摊平成纯文本，不能留一个没有 href 的死 <a>。 */
    @Test
    void unwrapsLinksWithInvalidUrls() {
        String cleaned = sanitizer.sanitize(
                "<a href=\"javascript:alert(1)\">bad</a><a href=\"//evil.test/x\">proto-relative</a>");

        assertFalse(cleaned.contains("<a"));
        assertTrue(cleaned.contains("bad"));
        assertTrue(cleaned.contains("proto-relative"));
    }

    /** svg 一律拒绝（同源 SVG 直接打开可执行脚本），被移除图片的 alt 留在原地。 */
    @Test
    void removesSvgAndProtocolRelativeImagesButKeepsAltText() {
        String cleaned = sanitizer.sanitize(
                "<p><img src=\"https://cdn.evil.test/x.svg\" alt=\"vector\"></p>"
                        + "<p><img src=\"//cdn.evil.test/y.png\" alt=\"proto\"></p>"
                        + "<p><img src=\"/api/uploads/2026/08/inline.svg\" alt=\"rel-svg\"></p>");

        assertFalse(cleaned.contains("<img"));
        assertTrue(cleaned.contains("vector"));
        assertTrue(cleaned.contains("proto"));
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

    @Test
    void keepsMigratedInlineImagesFromTheOldForum() {
        // 老库 1053 条迁移回复里有带 <img> 的贴图，净化后必须仍能显示
        String cleaned = sanitizer.sanitize("<p>look <img src=\"https://cdn.eqmemory.cn/a.png\" alt=\"pic\"></p>");

        assertTrue(cleaned.contains("src=\"https://cdn.eqmemory.cn/a.png\""));
        assertTrue(cleaned.contains("alt=\"pic\""));
    }

    /** 站内上传返回 /api/uploads/…，相对地址被判掉的话贴自家图就等于什么都没贴。 */
    @Test
    void keepsSiteRelativeUploadUrls() {
        String cleaned = sanitizer.sanitize("<p><img src=\"/api/uploads/2026/08/a.png\" alt=\"\"></p>");

        assertTrue(cleaned.contains("src=\"/api/uploads/2026/08/a.png\""));
    }

    /** 回复里的代码块：``` 在前端转成 pre/code，白名单必须放行，否则贴代码全被摊平。 */
    @Test
    void keepsCodeBlocks() {
        String cleaned = sanitizer.sanitize("<pre><code>if (a &lt; b) return;</code></pre>");

        assertTrue(cleaned.contains("<pre><code>"));
        assertTrue(cleaned.contains("a &lt; b"));
    }

    /**
     * 块级标签之间不能留换行：展示层把源码换行当 &lt;br&gt; 渲染，
     * 留下来就是每个段落之间多一行空行（`<p>x</p>\n<pre>` → `<p>x</p><br><pre>`）。
     */
    @Test
    void doesNotPrettyPrintBetweenBlocks() {
        String cleaned = sanitizer.sanitize("<p>说明</p><pre><code>code</code></pre><p>结尾</p>");

        assertEquals("<p>说明</p><pre><code>code</code></pre><p>结尾</p>", cleaned);
    }

    /** 代码块里的换行是内容，不能被一起清掉。 */
    @Test
    void keepsNewlinesInsideCodeBlocks() {
        String cleaned = sanitizer.sanitize("<pre><code>line1\nline2</code></pre>");

        assertEquals("<pre><code>line1\nline2</code></pre>", cleaned);
    }

    /** 行内元素之间起分词作用的空格不含换行，不该被当排版空白删掉。 */
    @Test
    void keepsMeaningfulSpacesBetweenInlineElements() {
        String cleaned = sanitizer.sanitize("<p><strong>hello</strong> <em>world</em></p>");

        assertEquals("<p><strong>hello</strong> <em>world</em></p>", cleaned);
    }

    /** 段内换行（编辑框的 Enter）落成 &lt;br&gt;，排版不该在它后面再留一个换行。 */
    @Test
    void doesNotPrettyPrintAfterLineBreaks() {
        String cleaned = sanitizer.sanitize("<p>第一行<br>第二行<br>第三行</p>");

        assertEquals("<p>第一行<br>第二行<br>第三行</p>", cleaned);
    }

    /**
     * 行内空白串折叠成一个空格 —— 这是 HTML 自己的渲染规则，Jsoup 在净化时就做了，
     * 不是本类的额外规整；写下来是为了说明"多个空格会变一个"属于预期而非丢数据。
     */
    @Test
    void collapsesRunsOfInlineWhitespaceLikeHtmlItself() {
        assertEquals("<p>a b</p>", sanitizer.sanitize("<p>a  b</p>"));
    }

    @Test
    void keepsOnlyKnownHideBlockTypesAndFlattensTheRest() {
        String cleaned = sanitizer.sanitize(
                "<div data-hide=\"VIP\">gold</div><div data-hide=\"bogus\">plain</div><div>bare</div>");

        assertTrue(cleaned.contains("data-hide=\"vip\""), "已知类型规范化为小写并保留");
        assertFalse(cleaned.contains("bogus"), "非法类型的 div 被摊平");
        assertTrue(cleaned.contains("plain"));
        assertTrue(cleaned.contains("bare"));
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

    @Test
    void gatingReplacesUngrantedBlocksWithLockedPlaceholders() {
        String gated = sanitizer.gateHiddenBlocks(
                "<div data-hide=\"reply\">secret</div><div data-hide=\"vip\">gold</div>", Set.of("vip"));

        assertFalse(gated.contains("secret"), "未解锁内容不得出现在响应里");
        assertTrue(gated.contains("data-hide-locked=\"reply\""));
        assertTrue(gated.contains("gold"), "已授权的块原样保留");
    }

    @Test
    void strippingRemovesHiddenBlocksEntirely() {
        String stripped = sanitizer.stripHiddenBlocks("<p>open</p><div data-hide=\"vip\">gold</div>");

        assertTrue(stripped.contains("open"));
        assertFalse(stripped.contains("gold"));
    }

    @Test
    void previewImagesSkipHiddenBlocksUnsafeSourcesAndDuplicatesInOrder() {
        String html = "<p><img src=\"https://cdn.example/a.png\"></p>"
                + "<div data-hide=\"reply\"><img src=\"https://cdn.example/secret.png\"></div>"
                + "<img src=\"/api/uploads/b.png\"><img src=\"https://cdn.example/a.png\">"
                + "<img src=\"//evil.example/c.png\"><img src=\"javascript:alert(1)\"><img src=\"\">"
                + "<img src=\"HTTP://CDN.EXAMPLE/D.PNG\">";

        assertEquals(java.util.List.of("https://cdn.example/a.png", "/api/uploads/b.png", "HTTP://CDN.EXAMPLE/D.PNG"),
                sanitizer.previewImages(html, 9));
    }

    @Test
    void previewImagesStopAtTheLimit() {
        String html = "<img src=\"/1.png\"><img src=\"/2.png\"><img src=\"/3.png\">";

        assertEquals(java.util.List.of("/1.png", "/2.png"), sanitizer.previewImages(html, 2));
        assertEquals(java.util.List.of(), sanitizer.previewImages("<p>纯文字</p>", 9));
        assertEquals(java.util.List.of(), sanitizer.previewImages(null, 9));
    }

    @Test
    void excerptFlattensMarkupAndTruncatesWithEllipsis() {
        assertEquals("ab", sanitizer.toExcerpt("<p>ab</p>", 10));
        assertEquals("abc…", sanitizer.toExcerpt("<p>abcdef</p>", 3));
        assertEquals("", sanitizer.toExcerpt("<p>  </p>", 10), "只有空白的正文视为空摘要");
    }
}
