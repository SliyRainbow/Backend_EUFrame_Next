package com.eypasoft.euframe.content.adapter.out.sanitization;

import com.eypasoft.euframe.content.application.port.out.RichTextSanitizerPort;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JsoupRichTextSanitizerTest {

    private static final String LINK_REL = "rel=\"noopener noreferrer nofollow ugc\"";
    private static final String LINK_TARGET = "target=\"_blank\"";
    private static final String IMAGE_LOADING = "loading=\"lazy\"";
    private static final String IMAGE_DECODING = "decoding=\"async\"";
    private static final String IMAGE_REFERRER_POLICY = "referrerpolicy=\"no-referrer\"";

    private final JsoupRichTextSanitizer sanitizer = new JsoupRichTextSanitizer();

    @Test
    void keepsTheEditorFormattingContractAndStripsAllPresentationAttributes() {
        String dirty = """
                <p class="lead"><span data-editor="x">paragraph<br>line</span></p>
                <h1>h1</h1><h2>h2</h2><h3>h3</h3><h4>h4</h4><h5>h5</h5><h6>h6</h6>
                <strong>strong</strong><b>bold</b><em>em</em><i>italic</i><u>under</u><s>s</s><strike>strike</strike>
                <ul><li>bullet</li></ul><ol><li>ordered</li></ol>
                <blockquote id="quote">quote</blockquote><pre><code>code</code></pre><hr>
                """;

        String clean = sanitizer.sanitize(dirty);

        for (String tag : new String[]{"p", "span", "br", "h1", "h2", "h3", "h4", "h5", "h6",
                "strong", "b", "em", "i", "u", "s", "strike", "ul", "ol", "li", "blockquote",
                "pre", "code", "hr"}) {
            assertTrue(clean.contains("<" + tag), () -> "missing allowed tag <" + tag + "> in " + clean);
        }
        assertFalse(clean.contains("class="));
        assertFalse(clean.contains("id="));
        assertFalse(clean.contains("data-"));
    }

    @Test
    void removesDangerousElementsAttributesAndTableMarkup() {
        String clean = sanitizer.sanitize("""
                <script>alert(1)</script><iframe src="https://evil.test">frame</iframe>
                <object data="https://evil.test"><strong>object</strong></object>
                <table class="grid"><tbody><tr><td colspan="2"><strong>cell</strong></td></tr></tbody></table>
                <p style="color:red" id="x" data-x="1" onclick="alert(2)">body</p>
                """);

        assertFalse(clean.contains("<script"));
        assertFalse(clean.contains("<iframe"));
        assertFalse(clean.contains("<object"));
        assertFalse(clean.contains("<table"));
        assertFalse(clean.contains("<tbody"));
        assertFalse(clean.contains("<tr"));
        assertFalse(clean.contains("<td"));
        assertFalse(clean.contains("colspan"));
        assertFalse(clean.contains("style="));
        assertFalse(clean.contains("onclick"));
        assertTrue(clean.contains("<strong>cell</strong>"));
        assertTrue(clean.contains("<p>body</p>"));
    }

    @Test
    void preservesOnlyAllowedLinksAndEnforcesTheExactPolicy() {
        String clean = sanitizer.sanitize("""
                <a href="https://example.com/path?q=1" target="_self" rel="opener">https</a>
                <a href="http://example.com">http</a>
                <a href="mailto:writer@example.com">mail</a>
                <a href="/articles/42?from=editor">internal</a>
                """);

        assertTrue(clean.contains("href=\"https://example.com/path?q=1\""));
        assertTrue(clean.contains("href=\"http://example.com\""));
        assertTrue(clean.contains("href=\"mailto:writer@example.com\""));
        assertTrue(clean.contains("href=\"/articles/42?from=editor\""));
        assertEquals(4, occurrences(clean, LINK_TARGET));
        assertEquals(4, occurrences(clean, LINK_REL));
        assertFalse(clean.contains("target=\"_self\""));
        assertFalse(clean.contains("rel=\"opener\""));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "//evil.test/path",
            "ftp://evil.test/file",
            "javascript:alert(1)",
            "java&#x73;cript:alert(1)",
            "data:text/html,attack",
            "vbscript:msgbox(1)",
            "http:evil.test",
            "https:/evil.test",
            "https:\\evil.test/path",
            " java\nscript:alert(1)"
    })
    void unwrapsLinksWithMaliciousOrAmbiguousUrls(String href) {
        String clean = sanitizer.sanitize("<a href=\"" + href + "\" title=\"unsafe\">label</a>");

        assertEquals("label", clean);
    }

    @Test
    void preservesOnlyControlledImagesAndEnforcesTheExactPolicy() {
        String clean = sanitizer.sanitize("""
                <img src="https://cdn.example.com/image.png" alt="cover" title="Cover" width="0120" height="800"
                     loading="eager" decoding="sync" referrerpolicy="unsafe-url" class="legacy" onerror="alert(1)">
                <img src="/api/content/media-assets/42/content" alt="asset">
                """);

        assertTrue(clean.contains("src=\"https://cdn.example.com/image.png\" alt=\"cover\" title=\"Cover\" width=\"120\" height=\"800\""));
        assertTrue(clean.contains("src=\"/api/content/media-assets/42/content\" alt=\"asset\""));
        assertEquals(2, occurrences(clean, IMAGE_LOADING));
        assertEquals(2, occurrences(clean, IMAGE_DECODING));
        assertEquals(2, occurrences(clean, IMAGE_REFERRER_POLICY));
        assertFalse(clean.contains("loading=\"eager\""));
        assertFalse(clean.contains("decoding=\"sync\""));
        assertFalse(clean.contains("unsafe-url"));
        assertFalse(clean.contains("class="));
        assertFalse(clean.contains("onerror"));
    }

    /** 站内相对地址不再限定 media-assets 前缀：与论坛/评论统一为"同源相对地址放行、svg 除外"。 */
    @Test
    void keepsSiteRelativeImagesFromAnySameOriginPath() {
        String clean = sanitizer.sanitize("""
                <img src="/other/image.png" alt="a">
                <img src="/api/content/media-assets/42/content?download=1" alt="b">
                """);

        assertTrue(clean.contains("src=\"/other/image.png\""));
        assertTrue(clean.contains("src=\"/api/content/media-assets/42/content?download=1\""));
        assertEquals(2, occurrences(clean, IMAGE_LOADING));
        assertEquals(2, occurrences(clean, IMAGE_REFERRER_POLICY));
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
            "/api/uploads/2026/08/inline.svg"
    })
    void removesSvgAndUncontrolledImagesButKeepsAltText(String src) {
        String clean = sanitizer.sanitize("<img src=\"" + src + "\" alt=\"image description\">");

        assertEquals("image description", clean);
    }

    @Test
    void stripsInvalidDimensionsAndIsStableAcrossRoundTrips() {
        String dirty = """
                <p><a href="/articles/9">internal</a></p>
                <img src="/api/content/media-assets/9/content" alt="asset" width="0" height="10001">
                """;
        String clean = sanitizer.sanitize(dirty);

        assertFalse(clean.contains("width="));
        assertFalse(clean.contains("height="));
        assertEquals(clean, sanitizer.sanitize(clean));
    }

    @Test
    void blankInputReturnsAnEmptyString() {
        assertEquals("", sanitizer.sanitize(null));
        assertEquals("", sanitizer.sanitize("  \n"));
    }

    @Test
    void listsSiteImagesInOrderOfAppearanceAndCountsExternalOnes() {
        String clean = sanitizer.sanitize("""
                <p><img src="/api/content/media-assets/42/content" alt="a"></p>
                <p><img src="https://cdn.eqmemory.cn/uploads/a.png" alt="老站图片"></p>
                <p><img src="/api/content/media-assets/7/content?download=1" alt="c"></p>
                <p><img src="/api/content/media-assets/42/content" alt="同一张图再用一次"></p>
                <p><img src="/other/42/content" alt="别的站内路径"></p>
                """);

        RichTextSanitizerPort.EmbeddedImages images = sanitizer.embeddedImages(clean);

        assertEquals(5, images.count());
        assertEquals(List.of(42L, 7L), images.siteAssetIds());
    }

    @Test
    void reportsNoImagesForBlankOrImageFreeBodies() {
        assertEquals(RichTextSanitizerPort.EmbeddedImages.NONE, sanitizer.embeddedImages(""));
        assertEquals(RichTextSanitizerPort.EmbeddedImages.NONE, sanitizer.embeddedImages("<p>只有文字</p>"));
    }

    @Test
    void doesNotTreatIdsBeyondTheLongRangeAsSiteAssets() {
        String clean = sanitizer.sanitize("<img src=\"/api/content/media-assets/99999999999999999999/content\" alt=\"x\">");

        RichTextSanitizerPort.EmbeddedImages images = sanitizer.embeddedImages(clean);

        assertEquals(1, images.count());
        assertEquals(List.of(), images.siteAssetIds());
    }

    private static int occurrences(String value, String needle) {
        return (value.length() - value.replace(needle, "").length()) / needle.length();
    }
}
