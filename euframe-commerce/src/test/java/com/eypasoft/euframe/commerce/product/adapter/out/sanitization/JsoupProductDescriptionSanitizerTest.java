package com.eypasoft.euframe.commerce.product.adapter.out.sanitization;

import com.eypasoft.euframe.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JsoupProductDescriptionSanitizerTest {
    private final JsoupProductDescriptionSanitizer sanitizer = new JsoupProductDescriptionSanitizer();

    @Test
    void preservesProductFormattingAndNormalizesOnlyActualImages() {
        var clean = sanitizer.sanitize("""
                <h2>材质说明</h2><p><strong>亚克力</strong>与<a href="https://example.com/info">使用说明</a></p>
                <img src="https://example.com/api/content/media-assets/42/content?token=old" width="1200" height="800">
                <p>/api/content/media-assets/99/content</p><a href="/api/content/media-assets/98/content">链接</a>
                """);
        assertThat(clean.html()).contains("<h2>材质说明</h2>", "<strong>亚克力</strong>", "src=\"/api/content/media-assets/42/content\"",
                "width=\"1200\"", "height=\"800\"", "noopener noreferrer nofollow ugc");
        assertThat(clean.imageAssetIds()).containsExactly(42L);
    }

    @Test
    void stripsExecutableMarkupAndUnsafeUrls() {
        var clean = sanitizer.sanitize("""
                <script>alert(1)</script><iframe src="https://example.com"></iframe>
                <p onclick="alert(1)" style="position:fixed">内容</p><a href="javascript:alert(1)">链接</a>
                <img src="data:image/png;base64,x"><img src="https://example.com/image.svg"><img src="/broken%">
                <img src="/uncontrolled/path"><img src="https://example.com/image.png" onerror="alert(1)">
                """);
        assertThat(clean.html()).contains("内容", "https://example.com/image.png")
                .doesNotContain("script", "iframe", "onclick", "onerror", "style=", "javascript:", "data:image", ".svg", "broken%", "/uncontrolled/");
    }

    @Test
    void rejectsHiddenContentAndBoundsInput() {
        assertThatThrownBy(() -> sanitizer.sanitize("<div data-hide=\"signin\">secret</div>")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> sanitizer.sanitize("x".repeat(300_001))).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> sanitizer.sanitize("<img src=\"https://example.com/a.png\">".repeat(61))).isInstanceOf(BusinessException.class);
        assertThat(sanitizer.sanitize("<p><br></p>").html()).isNull();
        assertThat(sanitizer.sanitize("<img src=\"/api/content/media-assets/42/content\">").html()).isNotNull();
    }
}
