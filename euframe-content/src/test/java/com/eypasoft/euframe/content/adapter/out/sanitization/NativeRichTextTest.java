package com.eypasoft.euframe.content.adapter.out.sanitization;

import org.junit.jupiter.api.Test;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NativeRichTextTest {
    @Test
    void hiddenContentCannotBecomeAPlainDisclosureTitle() {
        assertThatThrownBy(() -> new JsoupRichTextSanitizer().sanitize(
                "<details><summary><div data-hide=\"pass\">Secret</div></summary><p>Body</p></details>"))
                .isInstanceOf(com.eypasoft.euframe.common.exception.BusinessException.class);
    }

    @Test
    void disclosuresPreserveImagesAndRestrictedChildrenWithoutAcceptingPresentationOrEvents() {
        var sanitizer = new JsoupRichTextSanitizer();
        String html = sanitizer.sanitize("""
                <details open onclick="bad()"><summary>Permission</summary><p>Intro</p>
                <details><summary>Nested</summary><div data-details-body=""><p>More</p></div></details>
                <div data-hide="pass"><p><img src="/api/content/media-assets/42/content">Secret</p></div></details>
                <p>Text <span data-spoiler="yes" style="background:black" onmouseover="bad()">Twist</span></p>
                """);
        assertThat(html).contains("<details><summary>Permission</summary><div data-details-body=\"\">",
                "<span data-spoiler=\"\">Twist</span>").doesNotContain("onclick", "onmouseover", "style=", " open");
        assertThat(sanitizer.sanitize(html)).isEqualTo(html);
        assertThat(sanitizer.embeddedImages(html).siteAssetIds()).containsExactly(42L);
        assertThat(ContentBodyMarkup.publicText(html)).contains("Permission", "Intro", "Nested", "More", "Text")
                .doesNotContain("Secret", "Twist");
        String guest = new JsoupContentBodyPolicy().gate(html, Set.of());
        assertThat(guest).doesNotContain("Secret", "/42/content").contains("data-hide-locked", "<details>");
    }
}
