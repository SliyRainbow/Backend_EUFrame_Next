package com.eypasoft.euframe.common.utils;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 全站统一 URL 策略的行为矩阵。三个域净化器（content/forum/interaction）的测试
 * 各自再钉一遍自己链路上的关键用例；这里锁定规则本身。
 */
class SafeHtmlUrlsTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "https://example.com/path?q=1",
            "http://example.com",
            "mailto:writer@example.com",
            "/articles/42?from=editor",
            "/api/uploads/2026/08/a.png"
    })
    void keepsAllowedLinkUrls(String href) {
        assertEquals(href, SafeHtmlUrls.sanitizeLinkUrl(href));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "//evil.test/path",
            "ftp://evil.test/file",
            "javascript:alert(1)",
            "data:text/html,attack",
            "vbscript:msgbox(1)",
            "http:evil.test",
            "https:/evil.test",
            "https:\\evil.test/path",
            "images/relative-without-slash.png",
            " java\nscript:alert(1)",
            "https://evil.test/path",
            ""
    })
    void rejectsMaliciousOrAmbiguousLinkUrls(String href) {
        assertEquals("", SafeHtmlUrls.sanitizeLinkUrl(href));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "https://cdn.example.com/image.png",
            "http://cdn.example.com/image.jpg",
            "/api/content/media-assets/42/content",
            "/api/uploads/2026/08/a.png",
            "/other/image.png"
    })
    void keepsAllowedImageUrls(String src) {
        assertEquals(src, SafeHtmlUrls.sanitizeImageUrl(src));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "//evil.test/image.png",
            "ftp://evil.test/image.png",
            "javascript:alert(1)",
            "data:image/png;base64,AAAA",
            "data:image/svg+xml,%3Csvg%3E",
            "https://cdn.example.com/vector.svg",
            "https://cdn.example.com/vector.SVG?download=1",
            "https://cdn.example.com/vector.svgz",
            "/api/uploads/2026/08/inline.svg",
            "/images/vector.svgz"
    })
    void rejectsSvgAndUncontrolledImageUrls(String src) {
        assertEquals("", SafeHtmlUrls.sanitizeImageUrl(src));
    }

    @Test
    void linkEnforcementUnwrapsInvalidUrlsAndHardensSurvivors() {
        Document document = Jsoup.parseBodyFragment(
                "<a href=\"https://example.com\" rel=\"opener\" target=\"_self\">ok</a>"
                        + "<a href=\"javascript:alert(1)\">bad</a>"
                        + "<a>no-href</a>");
        document.outputSettings().prettyPrint(false);

        SafeHtmlUrls.enforceSafeUrls(document);
        String html = document.body().html();

        assertTrue(html.contains("href=\"https://example.com\""));
        assertTrue(html.contains("target=\"_blank\""));
        assertTrue(html.contains("rel=\"" + SafeHtmlUrls.LINK_REL + "\""));
        assertFalse(html.contains("rel=\"opener\""));
        assertFalse(html.contains("target=\"_self\""));
        assertFalse(html.contains("javascript:"));
        assertEquals(1, occurrences(html, "<a "), "只有合法链接应存活");
        assertEquals(0, occurrences(html, "<a>"), "非法链接应摊平为纯文本而不是留一个无 href 的 <a>");
        assertTrue(html.contains("bad"));
        assertTrue(html.contains("no-href"));
    }

    @Test
    void imageEnforcementRemovesInvalidImagesKeepsAltAndHardensSurvivors() {
        Document document = Jsoup.parseBodyFragment(
                "<img src=\"https://cdn.example.com/a.png\" alt=\"cover\" width=\"0120\" height=\"10001\">"
                        + "<img src=\"https://cdn.example.com/x.svg\" alt=\"vector\">"
                        + "<img src=\"//evil.test/y.png\">");
        document.outputSettings().prettyPrint(false);

        SafeHtmlUrls.enforceSafeUrls(document);
        String html = document.body().html();

        assertTrue(html.contains("src=\"https://cdn.example.com/a.png\""));
        assertTrue(html.contains("width=\"120\""), "合法宽高去前导零");
        assertFalse(html.contains("height="), "越界宽高被移除");
        assertTrue(html.contains("loading=\"lazy\""));
        assertTrue(html.contains("decoding=\"async\""));
        assertTrue(html.contains("referrerpolicy=\"no-referrer\""));
        assertTrue(html.contains("vector"), "被移除图片的 alt 文本留在原地");
        assertFalse(html.contains("x.svg"));
        assertFalse(html.contains("evil.test"));
        assertEquals(1, occurrences(html, "<img"));
    }

    private static int occurrences(String value, String needle) {
        return (value.length() - value.replace(needle, "").length()) / needle.length();
    }
}
