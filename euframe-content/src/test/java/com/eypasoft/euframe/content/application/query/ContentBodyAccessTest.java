package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.content.ContentPolicyTestFixture;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.adapter.out.sanitization.ContentBodyMarkup;
import com.eypasoft.euframe.content.adapter.out.sanitization.JsoupContentBodyPolicy;
import com.eypasoft.euframe.content.adapter.out.sanitization.JsoupRichTextSanitizer;
import com.eypasoft.euframe.content.application.port.out.ArticleParticipationPort;
import com.eypasoft.euframe.content.application.port.out.LiteratureExportReader;
import com.eypasoft.euframe.content.application.port.out.LiteratureFileWriter;
import com.eypasoft.euframe.content.application.port.out.ArticleAuthorPort;
import com.eypasoft.euframe.content.application.port.out.MediaAssetVisibilityPort;
import com.eypasoft.euframe.content.application.port.out.ViewerAccessPassPort;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.content.domain.model.LiteratureExportFormat;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ContentBodyAccessTest {
    private final com.eypasoft.euframe.content.application.port.out.ContentDownloadReader downloads =
            mock(com.eypasoft.euframe.content.application.port.out.ContentDownloadReader.class);
    private final ArticleParticipationPort comments = mock(ArticleParticipationPort.class);
    private final ViewerAccessPassPort passes = mock(ViewerAccessPassPort.class);
    private final JsoupContentBodyPolicy policy = new JsoupContentBodyPolicy();
    private final ContentBodyAccessService access = new ContentBodyAccessService(policy, comments, passes);
    private static final String BODY = """
            <p>Public credit</p><div data-hide="signin"><p>Signed in</p>
            <div data-hide="reply"><p>Comment secret</p></div></div>
            <div data-hide="pass"><a href="/api/content/media-assets/42/content">Pass secret</a></div>
            """;

    @Test
    void grantsAreEvaluatedEachReadAndNestedRulesRequireEveryAncestor() {
        assertThat(access.readable(1, 9, null, BODY)).doesNotContain("Signed in", "Comment secret", "Pass secret", "/42/");
        assertThat(access.readable(1, 9, 10L, BODY)).contains("Signed in").doesNotContain("Comment secret", "Pass secret");
        when(comments.hasVisibleComment(1, 10)).thenReturn(true);
        when(passes.activePassRating(10)).thenReturn(Optional.of(ContentRating.ADULT));
        assertThat(access.readable(1, 9, 10L, BODY)).contains("Comment secret", "Pass secret");
        when(comments.hasVisibleComment(1, 10)).thenReturn(false);
        when(passes.activePassRating(10)).thenReturn(Optional.empty());
        assertThat(access.readable(1, 9, 10L, BODY)).doesNotContain("Comment secret", "Pass secret");
        assertThat(access.readable(1, 9, 9L, BODY)).contains("Comment secret", "Pass secret");
    }

    @Test
    void publicBodiesDoNotQueryMembershipOrParticipation() {
        assertThat(access.readable(1, 9, 10L, "<p>Public</p>")).isEqualTo("<p>Public</p>");
        verifyNoInteractions(comments, passes);
    }

    @Test
    void writesPreserveRulesAndQuoteTonesButRejectUnknownOrAlreadyLockedBodies() {
        var sanitizer = new JsoupRichTextSanitizer();
        String html = sanitizer.sanitize("<blockquote data-tone='red' style='color:red'>credit</blockquote>" + BODY);
        assertThat(html).contains("data-tone=\"red\"", "data-hide=\"pass\"").doesNotContain("style=");
        assertThat(sanitizer.sanitize(html)).isEqualTo(html);
        assertThat(ContentBodyMarkup.publicText(html)).isEqualTo("credit Public credit");
        assertThatThrownBy(() -> sanitizer.sanitize("<div data-hide='typo'>secret</div>"))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> sanitizer.sanitize("<div data-hide-locked='pass'></div>"))
                .isInstanceOf(BusinessException.class);
        assertThat(policy.gate("<div data-hide='typo'>secret</div>", java.util.Set.of("typo")))
                .doesNotContain("secret");
    }

    @Test
    void inlinePlaybackDoesNotAutomaticallyUnlockTheRestrictedDownloadOfTheSameFile() {
        MediaAssetVisibilityPort references = (id, rating) -> List.of(
                new MediaAssetVisibilityPort.Reference(1, 9, true, BODY));
        var media = new MediaAssetAccessService(references, policy, access, downloads,
                ContentPolicyTestFixture.allowingReads());
        when(downloads.readableReferences(42, ContentRating.GENERAL, null, 10L)).thenReturn(List.of(
                new com.eypasoft.euframe.content.application.port.out.ContentDownloadReader.Permission(1, 9,
                        com.eypasoft.euframe.content.domain.model.DownloadPolicy.PASS)));
        assertThat(media.isReadableBy(42, ContentRating.GENERAL, 10L)).isTrue();
        assertThat(media.isDownloadableBy(42, ContentRating.GENERAL, 10L)).isFalse();
        when(passes.activePassRating(10)).thenReturn(Optional.of(ContentRating.ADULT));
        assertThat(media.isDownloadableBy(42, ContentRating.GENERAL, 10L)).isTrue();
    }

    @Test
    void hiddenOnlyImagesAreNotReadableByGuessingTheirAssetId() {
        String image = "<div data-hide='reply'><div data-hide='pass'><img src='/api/content/media-assets/42/content'></div></div>";
        var media = new MediaAssetAccessService((id, rating) -> List.of(
                new MediaAssetVisibilityPort.Reference(1, 9, false, image)), policy, access, downloads,
                ContentPolicyTestFixture.allowingReads());
        assertThat(media.isReadableAt(42, ContentRating.ADULT)).isFalse();
        when(comments.hasVisibleComment(1, 10)).thenReturn(true);
        assertThat(media.isReadableBy(42, ContentRating.ADULT, 10L)).isFalse();
        when(passes.activePassRating(10)).thenReturn(Optional.of(ContentRating.ADULT));
        assertThat(media.isReadableBy(42, ContentRating.ADULT, 10L)).isTrue();
    }

    @Test
    void exportRefusesToCreateAnEbookContainingLockedChapters() {
        var books = mock(LiteratureExportReader.class);
        var writer = mock(LiteratureFileWriter.class);
        when(books.read(eq(1L), eq(10L), eq(ContentRating.GENERAL), anyLong())).thenReturn(Optional.of(
                new LiteratureExportBook(1, 9, "Book", "", List.of(new LiteratureExportBook.Chapter(1, "Chapter", BODY)))));
        when(downloads.settings(1)).thenReturn(new com.eypasoft.euframe.content.domain.model.ContentDownloadSettings(
                List.of(), com.eypasoft.euframe.content.domain.model.DownloadPolicy.ALLOW));
        var export = new LiteratureExportService(books, writer, mock(ArticleAuthorPort.class), access, downloads,
                ContentPolicyTestFixture.allowingReads());
        for (var format : LiteratureExportFormat.values()) {
            assertThatThrownBy(() -> export.export(1, 10L, ContentRating.GENERAL, format)).isInstanceOf(BusinessException.class);
        }
        verifyNoInteractions(writer);
    }
}
