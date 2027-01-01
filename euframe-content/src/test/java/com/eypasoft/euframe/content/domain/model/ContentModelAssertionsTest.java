package com.eypasoft.euframe.content.domain.model;

import com.eypasoft.euframe.content.api.model.GameArchitecture;
import com.eypasoft.euframe.content.api.model.GamePlatform;
import com.eypasoft.euframe.content.api.model.MediaAssetStatus;
import com.eypasoft.euframe.content.api.model.MediaKind;
import com.eypasoft.euframe.content.api.model.SubtitleFormat;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ContentModelAssertionsTest {

    private static final Instant NOW = Instant.parse("2026-07-18T12:00:00Z");

    @Test
    void requireTextTrimsValidTextAndRejectsNullOrBlank() {
        assertEquals("trimmed", ContentModelAssertions.requireText("  trimmed  ", "sample field"));

        IllegalArgumentException nullError = assertThrows(
                IllegalArgumentException.class,
                () -> ContentModelAssertions.requireText(null, "sample field")
        );
        assertEquals("sample field must not be blank", nullError.getMessage());

        IllegalArgumentException blankError = assertThrows(
                IllegalArgumentException.class,
                () -> ContentModelAssertions.requireText("   ", "sample field")
        );
        assertEquals("sample field must not be blank", blankError.getMessage());
    }

    @Test
    void requireUniquePositionsAcceptsUniqueAndRejectsDuplicates() {
        assertDoesNotThrow(() -> ContentModelAssertions.requireUniquePositions(
                List.<Integer>of(), Integer::intValue, "positions must be unique"));
        assertDoesNotThrow(() -> ContentModelAssertions.requireUniquePositions(
                List.of(0, 1, 2), Integer::intValue, "positions must be unique"));

        IllegalArgumentException duplicateError = assertThrows(
                IllegalArgumentException.class,
                () -> ContentModelAssertions.requireUniquePositions(
                        List.of(0, 1, 0), Integer::intValue, "duplicate position error")
        );
        assertEquals("duplicate position error", duplicateError.getMessage());
    }

    @Test
    void mediaAssetPreservesBlankFieldValidationAndTrimming() {
        MediaAsset trimmed = new MediaAsset(
                1, 10, "  S3  ", " content ", "  video/episode.mp4  ", null, "episode.mp4",
                MediaKind.VIDEO, "  video/mp4  ", 100, "a".repeat(64), 1920, 1080, 1_000L,
                MediaAssetStatus.READY, Map.of(), NOW, NOW, 0
        );
        assertEquals("S3", trimmed.storageLocationCode());
        assertEquals("video/episode.mp4", trimmed.storageKey());
        assertEquals("video/mp4", trimmed.mimeType());

        IllegalArgumentException locationError = assertThrows(
                IllegalArgumentException.class,
                () -> new MediaAsset(
                        1, 10, "   ", "content", "video/episode.mp4", null, "episode.mp4",
                        MediaKind.VIDEO, "video/mp4", 100, null, null, null, null,
                        MediaAssetStatus.READY, Map.of(), NOW, NOW, 0
                )
        );
        assertEquals("storage location code must not be blank", locationError.getMessage());

        IllegalArgumentException keyError = assertThrows(
                IllegalArgumentException.class,
                () -> new MediaAsset(
                        1, 10, "S3", "content", "", null, "episode.mp4",
                        MediaKind.VIDEO, "video/mp4", 100, null, null, null, null,
                        MediaAssetStatus.READY, Map.of(), NOW, NOW, 0
                )
        );
        assertEquals("storage key must not be blank", keyError.getMessage());

        IllegalArgumentException mimeError = assertThrows(
                IllegalArgumentException.class,
                () -> new MediaAsset(
                        1, 10, "S3", "content", "video/episode.mp4", null, "episode.mp4",
                        MediaKind.VIDEO, null, 100, null, null, null, null,
                        MediaAssetStatus.READY, Map.of(), NOW, NOW, 0
                )
        );
        assertEquals("MIME type must not be blank", mimeError.getMessage());
    }

    @Test
    void videoContentPreservesTextAndPositionValidationMessages() {
        VideoContent.VideoSubtitle subtitle = new VideoContent.VideoSubtitle(
                1, 201, "  zh-CN  ", "Chinese", SubtitleFormat.VTT, true, 0);
        assertEquals("zh-CN", subtitle.languageTag());

        VideoContent.VideoEpisode episode = new VideoContent.VideoEpisode(
                1, "  Episode 1  ", 0, 101, null, 1_000L, List.of(subtitle));
        assertEquals("Episode 1", episode.title());

        IllegalArgumentException blankTitle = assertThrows(
                IllegalArgumentException.class,
                () -> new VideoContent.VideoEpisode(1, "  ", 0, 101, null, null, List.of())
        );
        assertEquals("episode title must not be blank", blankTitle.getMessage());

        IllegalArgumentException blankLanguage = assertThrows(
                IllegalArgumentException.class,
                () -> new VideoContent.VideoSubtitle(1, 201, null, "Chinese", SubtitleFormat.VTT, false, 0)
        );
        assertEquals("subtitle language tag must not be blank", blankLanguage.getMessage());

        IllegalArgumentException duplicateSubtitles = assertThrows(
                IllegalArgumentException.class,
                () -> new VideoContent.VideoEpisode(1, "Episode 1", 0, 101, null, null, List.of(
                        new VideoContent.VideoSubtitle(1, 201, "zh-CN", "ZH", SubtitleFormat.VTT, true, 0),
                        new VideoContent.VideoSubtitle(2, 202, "en", "EN", SubtitleFormat.SRT, false, 0)
                ))
        );
        assertEquals("video subtitle positions must be unique", duplicateSubtitles.getMessage());

        IllegalArgumentException duplicateEpisodes = assertThrows(
                IllegalArgumentException.class,
                () -> new VideoContent(List.of(
                        new VideoContent.VideoEpisode(1, "Episode 1", 1, 101, null, null, List.of()),
                        new VideoContent.VideoEpisode(2, "Episode 2", 1, 102, null, null, List.of())
                ))
        );
        assertEquals("video episode positions must be unique", duplicateEpisodes.getMessage());
    }

    @Test
    void gameContentPreservesDuplicatePositionMessages() {
        GameContent.GameRelease release1 = new GameContent.GameRelease(
                1, "1.0", LocalDate.of(2026, 1, 1), "", 0, List.of(), List.of());
        GameContent.GameRelease release2 = new GameContent.GameRelease(
                2, "1.1", LocalDate.of(2026, 2, 1), "", 0, List.of(), List.of());

        IllegalArgumentException duplicateReleases = assertThrows(
                IllegalArgumentException.class,
                () -> new GameContent("Dev", "Unity", LocalDate.of(2026, 1, 1), List.of(release1, release2))
        );
        assertEquals("game release positions must be unique", duplicateReleases.getMessage());

        IllegalArgumentException duplicateMedia = assertThrows(
                IllegalArgumentException.class,
                () -> new GameContent("Dev", "Unity", LocalDate.of(2026, 1, 1), List.of(release1), List.of(
                        new GameContent.GameMedia(10, 0, "shot 1"),
                        new GameContent.GameMedia(11, 0, "shot 2")
                ))
        );
        assertEquals("game media positions must be unique", duplicateMedia.getMessage());

        IllegalArgumentException duplicatePackages = assertThrows(
                IllegalArgumentException.class,
                () -> new GameContent.GameRelease(1, "1.0", null, "", 0, List.of(
                        new GameContent.GamePackage(1, 100, "win", GamePlatform.WINDOWS, GameArchitecture.X64, 0),
                        new GameContent.GamePackage(2, 101, "linux", GamePlatform.LINUX, GameArchitecture.X64, 0)
                ), List.of())
        );
        assertEquals("game package positions must be unique", duplicatePackages.getMessage());

        IllegalArgumentException duplicateLinks = assertThrows(
                IllegalArgumentException.class,
                () -> new GameContent.GameRelease(1, "1.0", null, "", 0, List.of(), List.of(
                        new GameContent.GameDownloadLink(1, "Mirror A", "https://example.com/a", null, GamePlatform.WINDOWS, 0),
                        new GameContent.GameDownloadLink(2, "Mirror B", "https://example.com/b", null, GamePlatform.WINDOWS, 0)
                ))
        );
        assertEquals("game download link positions must be unique", duplicateLinks.getMessage());
    }
}
