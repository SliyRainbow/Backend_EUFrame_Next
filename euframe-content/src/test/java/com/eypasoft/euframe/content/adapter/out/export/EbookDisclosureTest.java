package com.eypasoft.euframe.content.adapter.out.export;

import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class EbookDisclosureTest {
    @Test
    void textEditionIncludesDisclosureBodyAndSpoilersWithReadableParagraphBoundaries() {
        String text = EbookText.plain("<details><summary>Notes</summary><div data-details-body=\"\"><p>Explanation</p></div></details>"
                + "<p>Ending: <span data-spoiler=\"\">The answer</span>.</p>");
        assertThat(text).contains("Notes\n\nExplanation", "Ending: The answer.").doesNotContain("<details>");
    }
}
