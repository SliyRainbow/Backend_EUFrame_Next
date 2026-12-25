package com.eypasoft.euframe.content.domain.model;

import com.eypasoft.euframe.content.api.model.MediaKind;

import com.eypasoft.euframe.content.api.model.MediaAssetStatus;

import com.eypasoft.euframe.content.api.model.ContentRating;

import com.eypasoft.euframe.content.api.model.ArticleVisibility;

import com.eypasoft.euframe.content.api.model.ArticleType;

import com.eypasoft.euframe.content.api.model.ArticleStatus;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ContentArticleTest {

    @Test
    void modelsMultipleEpisodesAndCopiesMutableLists() {
        List<VideoContent.VideoEpisode> episodes = new ArrayList<>();
        episodes.add(new VideoContent.VideoEpisode(1, "Episode 1", 0, 101, null, 1_000L, List.of()));
        episodes.add(new VideoContent.VideoEpisode(2, "Episode 2", 1, 102, null, 2_000L, List.of()));

        ContentArticle article = article(ArticleType.VIDEO, new VideoContent(episodes));
        episodes.clear();

        assertEquals(2, ((VideoContent) article.content()).episodes().size());
    }

    @Test
    void rejectsTypedContentThatDoesNotMatchArticleType() {
        MusicContent music = new MusicContent(null, null, null, List.of());

        assertThrows(IllegalArgumentException.class, () -> article(ArticleType.VIDEO, music));
    }

    @Test
    void rejectsDuplicateEpisodePositions() {
        List<VideoContent.VideoEpisode> episodes = List.of(
                new VideoContent.VideoEpisode(1, "Episode 1", 0, 101, null, null, List.of()),
                new VideoContent.VideoEpisode(2, "Episode 2", 0, 102, null, null, List.of())
        );

        assertThrows(IllegalArgumentException.class, () -> new VideoContent(episodes));
    }

    @Test
    void mediaAssetsUseStorageIdentityInsteadOfPersistedUrls() {
        Instant now = Instant.parse("2026-07-18T12:00:00Z");
        MediaAsset asset = new MediaAsset(
                1, 10, "S3", "content", "video/episode.mp4", null, "episode.mp4",
                MediaKind.VIDEO, "video/mp4", 100, "a".repeat(64), 1920, 1080, 1_000L,
                MediaAssetStatus.READY, Map.of(), now, now, 0
        );

        assertEquals("video/episode.mp4", asset.storageKey());
    }

    private ContentArticle article(ArticleType type, ArticleContent content) {
        Instant now = Instant.parse("2026-07-18T12:00:00Z");
        return new ContentArticle(
                1,
                10,
                type,
                ArticleStatus.PUBLISHED,
                ArticleVisibility.PUBLIC,
                "Article",
                "Summary",
                "<p>Body</p>",
                null,
                ContentRating.GENERAL,
                now,
                now,
                now,
                0,
                List.of("tag", "tag"),
                new ArticleStatistics(1, 2, 3, 4),
                content,
                null
        );
    }
}
