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
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.content.api.model.DownloadPolicy;
import com.eypasoft.euframe.content.api.query.ContentArticleDetailView;
import com.eypasoft.euframe.content.application.port.out.ContentDownloadReader;
import com.eypasoft.euframe.content.domain.model.LiteratureExportFormat;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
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
            <div data-hide="pass"><a href="/api/v1/media/42/content">Pass secret</a></div>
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
                        com.eypasoft.euframe.content.api.model.DownloadPolicy.PASS)));
        assertThat(media.isReadableBy(42, ContentRating.GENERAL, 10L)).isTrue();
        assertThat(media.isDownloadableBy(42, ContentRating.GENERAL, 10L)).isFalse();
        when(passes.activePassRating(10)).thenReturn(Optional.of(ContentRating.ADULT));
        assertThat(media.isDownloadableBy(42, ContentRating.GENERAL, 10L)).isTrue();
    }

    @Test
    void hiddenOnlyImagesAreNotReadableByGuessingTheirAssetId() {
        String image = "<div data-hide='reply'><div data-hide='pass'><img src='/api/v1/media/42/content'></div></div>";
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
        when(downloads.settings(1)).thenReturn(new com.eypasoft.euframe.content.api.model.ContentDownloadSettings(
                List.of(), com.eypasoft.euframe.content.api.model.DownloadPolicy.ALLOW));
        var export = new LiteratureExportService(books, writer, mock(ArticleAuthorPort.class), access, downloads,
                ContentPolicyTestFixture.allowingReads());
        for (var format : LiteratureExportFormat.values()) {
            assertThatThrownBy(() -> export.export(1, 10L, ContentRating.GENERAL, format)).isInstanceOf(BusinessException.class);
        }
        verifyNoInteractions(writer);
    }

    @Test
    void sharedGrantResolverChecksPassAndCommentAtMostOnceAcrossBodyAndDownloads() {
        when(comments.hasVisibleComment(1, 10)).thenReturn(true);
        when(passes.activePassRating(10)).thenReturn(Optional.of(ContentRating.ADULT));

        var view = new ContentArticleDetailView.DownloadsView(
                List.of(
                        new ContentArticleDetailView.DownloadResourceView(
                                "42", "bonus.zip", "ARCHIVE", 128L, DownloadPolicy.REPLY, false),
                        new ContentArticleDetailView.DownloadResourceView(
                                "43", "pass.zip", "ARCHIVE", 256L, DownloadPolicy.PASS, false)),
                DownloadPolicy.PASS,
                false);

        ContentBodyAccessService.GrantResolver resolver = access.resolver(10L);
        String renderedBody = resolver.readable(1, 9, BODY);
        ContentArticleDetailView.DownloadsView renderedDownloads = resolver.downloads(1, 9, view);

        assertThat(renderedBody).contains("Comment secret", "Pass secret");
        assertThat(renderedDownloads.ebookAllowed()).isTrue();
        assertThat(renderedDownloads.resources()).allSatisfy(resource -> assertThat(resource.allowed()).isTrue());
        verify(comments, times(1)).hasVisibleComment(1, 10);
        verify(passes, times(1)).activePassRating(10);
    }

    @Test
    void grantResolverWithPrefetchedCommentIdsSkipsParticipationQueries() {
        when(passes.activePassRating(10)).thenReturn(Optional.of(ContentRating.ADULT));

        ContentBodyAccessService.GrantResolver resolver = access.resolver(10L, Set.of(1L));
        assertThat(resolver.grants(1L, 9L, Set.of("reply", "pass"))).containsExactlyInAnyOrder("signin", "reply", "pass");
        assertThat(resolver.grants(2L, 9L, Set.of("reply", "pass"))).containsExactlyInAnyOrder("signin", "pass");

        verifyNoInteractions(comments);
        verify(passes, times(1)).activePassRating(10);
    }

    @Test
    void evaluateReadAccessAndFallbackDownloadAccessBatchCommentsAndMemoizePassAcrossMultipleReferences() {
        String gatedImage = "<div data-hide='reply'><div data-hide='pass'><img src='/api/v1/media/42/content'></div></div>";
        MediaAssetVisibilityPort references = (id, rating) -> List.of(
                new MediaAssetVisibilityPort.Reference(1, 9, false, gatedImage),
                new MediaAssetVisibilityPort.Reference(2, 9, false, gatedImage),
                new MediaAssetVisibilityPort.Reference(3, 9, false, gatedImage));
        when(downloads.readableReferences(42, ContentRating.ADULT, null, 10L)).thenReturn(List.of(
                new ContentDownloadReader.Permission(1, 9, DownloadPolicy.REPLY),
                new ContentDownloadReader.Permission(2, 9, DownloadPolicy.PASS),
                new ContentDownloadReader.Permission(3, 9, DownloadPolicy.REPLY)));
        when(comments.commentedArticleIds(anyCollection(), eq(10L))).thenReturn(Set.of(3L));
        when(passes.activePassRating(10L)).thenReturn(Optional.empty());

        var media = new MediaAssetAccessService(references, policy, access, downloads,
                ContentPolicyTestFixture.allowingReads());

        var decision = media.evaluateReadAccess(42, ContentRating.ADULT, 10L, ContentRating.GENERAL);

        assertThat(decision.readable()).isTrue();
        assertThat(decision.publiclyReadable()).isFalse();
        verify(passes, times(1)).activePassRating(10L);
        verify(comments, times(1)).commentedArticleIds(anyCollection(), eq(10L));
        verify(comments, never()).hasVisibleComment(anyLong(), anyLong());
    }

    @Test
    void isReadableByAndIsDownloadableByBatchCommentsAndMemoizePassAcrossThreeGatedReferences() {
        String gatedImage = "<div data-hide='reply'><div data-hide='pass'><img src='/api/v1/media/42/content'></div></div>";
        MediaAssetVisibilityPort references = (id, rating) -> List.of(
                new MediaAssetVisibilityPort.Reference(1, 9, false, gatedImage),
                new MediaAssetVisibilityPort.Reference(2, 9, false, gatedImage),
                new MediaAssetVisibilityPort.Reference(3, 9, false, gatedImage));
        when(comments.commentedArticleIds(anyCollection(), eq(10L))).thenReturn(Set.of(3L));
        when(passes.activePassRating(10L)).thenReturn(Optional.of(ContentRating.ADULT));

        var media = new MediaAssetAccessService(references, policy, access, downloads,
                ContentPolicyTestFixture.allowingReads());

        assertThat(media.isReadableBy(42, ContentRating.ADULT, 10L)).isTrue();
        verify(passes, times(1)).activePassRating(10L);
        verify(comments, times(1)).commentedArticleIds(anyCollection(), eq(10L));
        verify(comments, never()).hasVisibleComment(anyLong(), anyLong());
    }

    @Test
    void isDownloadableByBatchesCommentsAndMemoizesPassAcrossThreeGatedReferences() {
        when(downloads.readableReferences(42, ContentRating.GENERAL, null, 10L)).thenReturn(List.of(
                new ContentDownloadReader.Permission(1, 9, DownloadPolicy.REPLY),
                new ContentDownloadReader.Permission(2, 9, DownloadPolicy.PASS),
                new ContentDownloadReader.Permission(3, 9, DownloadPolicy.REPLY)));
        when(comments.commentedArticleIds(anyCollection(), eq(10L))).thenReturn(Set.of(3L));
        when(passes.activePassRating(10L)).thenReturn(Optional.empty());

        var media = new MediaAssetAccessService((id, rating) -> List.of(), policy, access, downloads,
                ContentPolicyTestFixture.allowingReads());

        assertThat(media.isDownloadableBy(42, ContentRating.GENERAL, 10L)).isTrue();
        verify(passes, times(1)).activePassRating(10L);
        verify(comments, times(1)).commentedArticleIds(anyCollection(), eq(10L));
        verify(comments, never()).hasVisibleComment(anyLong(), anyLong());
    }
}
