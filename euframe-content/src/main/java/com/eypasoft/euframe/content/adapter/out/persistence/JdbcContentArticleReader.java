package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.application.port.out.ContentArticleReader;
import com.eypasoft.euframe.content.domain.model.*;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Repository
public class JdbcContentArticleReader implements ContentArticleReader {

    private static final String SELECT_ARTICLE = """
            SELECT a.id, a.author_id, a.article_type, a.status, a.visibility, a.slug, a.title,
                   a.summary, a.body_html, a.cover_asset_id, a.content_rating, a.published_at,
                   a.created_at, a.updated_at, a.version,
                   COALESCE(s.view_count, 0) AS view_count,
                   COALESCE(s.like_count, 0) AS like_count,
                   COALESCE(s.comment_count, 0) AS comment_count,
                   COALESCE(s.favorite_count, 0) AS favorite_count
            FROM content.article a
            LEFT JOIN content.article_stat s ON s.article_id = a.id
            WHERE a.id = :id AND a.deleted_at IS NULL
            """;

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcContentArticleReader(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<ContentArticle> findById(long articleId) {
        if (articleId <= 0) return Optional.empty();
        Map<String, Object> parameters = Map.of("id", articleId);
        Optional<ArticleRow> row = jdbc.query(SELECT_ARTICLE, parameters, this::mapArticleRow).stream().findFirst();
        if (row.isEmpty()) return Optional.empty();

        ArticleRow article = row.get();
        List<String> tags = jdbc.query("""
                SELECT t.name
                FROM content.article_tag at
                JOIN content.tag t ON t.id = at.tag_id
                WHERE at.article_id = :id
                ORDER BY at.position, t.id
                """, parameters, (rs, rowNumber) -> rs.getString("name"));

        ArticleContent typedContent = switch (article.type()) {
            case VIDEO -> readVideoContent(articleId, parameters);
            case MUSIC -> readMusicContent(articleId, parameters);
            case LITERATURE -> readLiteratureContent(articleId, parameters);
            case GALLERY -> readGalleryContent(articleId, parameters);
            case GAME -> readGameContent(articleId, parameters);
        };

        return Optional.of(new ContentArticle(
                article.id(), article.authorId(), article.type(), article.status(), article.visibility(),
                article.slug(), article.title(), article.summary(), article.bodyHtml(), article.coverAssetId(),
                article.rating(), article.publishedAt(), article.createdAt(), article.updatedAt(), article.version(),
                tags, article.statistics(), typedContent
        ));
    }

    private VideoContent readVideoContent(long articleId, Map<String, Object> parameters) {
        requireExtension("content.video_article", articleId, parameters);
        Map<Long, List<VideoContent.VideoSubtitle>> subtitles = new LinkedHashMap<>();
        jdbc.query("""
                SELECT s.id, s.episode_id, s.asset_id, s.language_tag, s.label, s.subtitle_format,
                       s.is_default, s.position
                FROM content.video_subtitle s
                JOIN content.video_episode e ON e.id = s.episode_id
                WHERE e.article_id = :id
                ORDER BY e.position, s.position, s.id
                """, parameters, rs -> {
            while (rs.next()) {
                long episodeId = rs.getLong("episode_id");
                subtitles.computeIfAbsent(episodeId, ignored -> new ArrayList<>()).add(new VideoContent.VideoSubtitle(
                        rs.getLong("id"), rs.getLong("asset_id"), rs.getString("language_tag"),
                        rs.getString("label"), SubtitleFormat.valueOf(rs.getString("subtitle_format")),
                        rs.getBoolean("is_default"), rs.getInt("position")
                ));
            }
            return null;
        });

        List<VideoContent.VideoEpisode> episodes = jdbc.query("""
                SELECT id, title, position, video_asset_id, poster_asset_id, duration_ms, is_preview
                FROM content.video_episode
                WHERE article_id = :id
                ORDER BY position, id
                """, parameters, (rs, rowNumber) -> {
            long episodeId = rs.getLong("id");
            return new VideoContent.VideoEpisode(
                    episodeId, rs.getString("title"), rs.getInt("position"), rs.getLong("video_asset_id"),
                    nullableLong(rs, "poster_asset_id"), nullableLong(rs, "duration_ms"),
                    rs.getBoolean("is_preview"), subtitles.getOrDefault(episodeId, List.of())
            );
        });
        return new VideoContent(episodes);
    }

    private MusicContent readMusicContent(long articleId, Map<String, Object> parameters) {
        MusicHeader header = jdbc.query("""
                SELECT album_title, album_artist, release_date
                FROM content.music_article WHERE article_id = :id
                """, parameters, (rs, rowNumber) -> new MusicHeader(
                rs.getString("album_title"), rs.getString("album_artist"), rs.getObject("release_date", LocalDate.class)
        )).stream().findFirst().orElseThrow(() -> missingExtension(articleId, ArticleType.MUSIC));

        Map<Long, List<MusicContent.MusicLyrics>> lyrics = new LinkedHashMap<>();
        jdbc.query("""
                SELECT l.id, l.track_id, l.language_tag, l.lyrics_format, l.content_text,
                       l.source_asset_id, l.offset_ms, l.is_default
                FROM content.music_lyrics l
                JOIN content.music_track t ON t.id = l.track_id
                WHERE t.article_id = :id
                ORDER BY t.position, l.is_default DESC, l.id
                """, parameters, rs -> {
            while (rs.next()) {
                long trackId = rs.getLong("track_id");
                lyrics.computeIfAbsent(trackId, ignored -> new ArrayList<>()).add(new MusicContent.MusicLyrics(
                        rs.getLong("id"), rs.getString("language_tag"), LyricsFormat.valueOf(rs.getString("lyrics_format")),
                        rs.getString("content_text"), nullableLong(rs, "source_asset_id"), rs.getInt("offset_ms"),
                        rs.getBoolean("is_default")
                ));
            }
            return null;
        });

        List<MusicContent.MusicTrack> tracks = jdbc.query("""
                SELECT id, title, artist, disc_number, track_number, position, audio_asset_id,
                       cover_asset_id, duration_ms
                FROM content.music_track
                WHERE article_id = :id
                ORDER BY position, id
                """, parameters, (rs, rowNumber) -> {
            long trackId = rs.getLong("id");
            return new MusicContent.MusicTrack(
                    trackId, rs.getString("title"), rs.getString("artist"), rs.getInt("disc_number"),
                    rs.getInt("track_number"), rs.getInt("position"), rs.getLong("audio_asset_id"),
                    nullableLong(rs, "cover_asset_id"), nullableLong(rs, "duration_ms"),
                    lyrics.getOrDefault(trackId, List.of())
            );
        });
        return new MusicContent(header.albumTitle(), header.albumArtist(), header.releaseDate(), tracks);
    }

    private LiteratureContent readLiteratureContent(long articleId, Map<String, Object> parameters) {
        return jdbc.query("""
                SELECT word_count, reading_minutes
                FROM content.literature_article WHERE article_id = :id
                """, parameters, (rs, rowNumber) -> new LiteratureContent(
                rs.getInt("word_count"), rs.getInt("reading_minutes")
        )).stream().findFirst().orElseThrow(() -> missingExtension(articleId, ArticleType.LITERATURE));
    }

    private GalleryContent readGalleryContent(long articleId, Map<String, Object> parameters) {
        String layout = jdbc.query("SELECT layout_style FROM content.gallery_article WHERE article_id = :id",
                parameters, (rs, rowNumber) -> rs.getString("layout_style"))
                .stream().findFirst().orElseThrow(() -> missingExtension(articleId, ArticleType.GALLERY));
        List<GalleryContent.GalleryImage> images = jdbc.query("""
                SELECT id, image_asset_id, thumbnail_asset_id, position, title, caption, alt_text
                FROM content.gallery_image WHERE article_id = :id ORDER BY position, id
                """, parameters, (rs, rowNumber) -> new GalleryContent.GalleryImage(
                rs.getLong("id"), rs.getLong("image_asset_id"), nullableLong(rs, "thumbnail_asset_id"),
                rs.getInt("position"), rs.getString("title"), rs.getString("caption"), rs.getString("alt_text")
        ));
        return new GalleryContent(layout, images);
    }

    private GameContent readGameContent(long articleId, Map<String, Object> parameters) {
        GameHeader header = jdbc.query("""
                SELECT developer, engine, release_date FROM content.game_article WHERE article_id = :id
                """, parameters, (rs, rowNumber) -> new GameHeader(
                rs.getString("developer"), rs.getString("engine"), rs.getObject("release_date", LocalDate.class)
        )).stream().findFirst().orElseThrow(() -> missingExtension(articleId, ArticleType.GAME));
        List<GameContent.GamePackage> packages = jdbc.query("""
                SELECT id, asset_id, platform, architecture, version_name, position
                FROM content.game_package WHERE article_id = :id ORDER BY position, id
                """, parameters, (rs, rowNumber) -> new GameContent.GamePackage(
                rs.getLong("id"), rs.getLong("asset_id"), rs.getString("platform"),
                rs.getString("architecture"), rs.getString("version_name"), rs.getInt("position")
        ));
        return new GameContent(header.developer(), header.engine(), header.releaseDate(), packages);
    }

    private void requireExtension(String table, long articleId, Map<String, Object> parameters) {
        Boolean exists = jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM " + table + " WHERE article_id = :id)", parameters, Boolean.class);
        if (!Boolean.TRUE.equals(exists)) throw missingExtension(articleId, ArticleType.VIDEO);
    }

    private ArticleRow mapArticleRow(ResultSet rs, int rowNumber) throws SQLException {
        return new ArticleRow(
                rs.getLong("id"), rs.getLong("author_id"), ArticleType.valueOf(rs.getString("article_type")),
                ArticleStatus.valueOf(rs.getString("status")), ArticleVisibility.valueOf(rs.getString("visibility")),
                rs.getString("slug"), rs.getString("title"), rs.getString("summary"), rs.getString("body_html"),
                nullableLong(rs, "cover_asset_id"), ContentRating.valueOf(rs.getString("content_rating")),
                nullableInstant(rs, "published_at"), rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                rs.getObject("updated_at", OffsetDateTime.class).toInstant(), rs.getLong("version"),
                new ArticleStatistics(rs.getLong("view_count"), rs.getLong("like_count"),
                        rs.getLong("comment_count"), rs.getLong("favorite_count"))
        );
    }

    private static IllegalStateException missingExtension(long articleId, ArticleType type) {
        return new IllegalStateException("Article " + articleId + " is missing its " + type + " extension row");
    }

    private static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    private static java.time.Instant nullableInstant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private record ArticleRow(
            long id, long authorId, ArticleType type, ArticleStatus status, ArticleVisibility visibility,
            String slug, String title, String summary, String bodyHtml, Long coverAssetId, ContentRating rating,
            java.time.Instant publishedAt, java.time.Instant createdAt, java.time.Instant updatedAt, long version,
            ArticleStatistics statistics
    ) { }

    private record MusicHeader(String albumTitle, String albumArtist, LocalDate releaseDate) { }
    private record GameHeader(String developer, String engine, LocalDate releaseDate) { }
}
