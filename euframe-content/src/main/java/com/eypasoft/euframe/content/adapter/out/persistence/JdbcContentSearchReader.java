package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.application.query.ContentAccessPolicy;

import com.eypasoft.euframe.common.model.PageWindow;

import com.eypasoft.euframe.common.model.PageResult;

import com.eypasoft.euframe.content.application.port.out.ContentSearchReader;
import com.eypasoft.euframe.content.application.port.out.ContentFeedReader;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.content.domain.model.ArticleStatus;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Repository
public class JdbcContentSearchReader implements ContentSearchReader {
    /**
     * 作品文本与小说章节联合检索谓词：匹配作品标题、简介、正文，或关联小说章节的标题与正文。
     *
     * <p>通过 {@code a.id IN (... UNION ...)} 使作品主表部分索引与章节三元组（trigram）子串索引各自独立命中，
     * 避免顶层 {@code OR} 子查询导致作品主表索引失效；命中章节归并回作品 ID 后统一由外层可见性谓词校验访问权限。</p>
     */
    private static final String TEXT_MATCH = """
            a.id IN (
                SELECT matched.id FROM content.article matched
                WHERE matched.status = 'PUBLISHED' AND matched.visibility = 'PUBLIC' AND matched.deleted_at IS NULL
                  AND (
                      matched.search_vector @@ websearch_to_tsquery('simple', :query)
                      OR matched.search_text ILIKE :keyword ESCAPE '\\'
                      OR matched.title ILIKE :keyword ESCAPE '\\'
                  )
                UNION
                SELECT chapter.article_id FROM content.literature_chapter chapter
                WHERE chapter.search_text ILIKE :keyword ESCAPE '\\'
            )
            """;

    /** 综合搜索分组展示的品类；小说按作品与章节正文一起命中 */
    private static final List<ArticleType> OVERVIEW_TYPES =
            List.of(ArticleType.values());

    /** 建议列表也走这条谓词：标题本身就可能是分级内容的泄露面。 */
    private static final String PUBLIC_PREDICATE = ContentVisibilitySql.VISIBLE_TO_VIEWER + " AND " + TEXT_MATCH;

    private static final String SEARCH_SELECT = """
                SELECT a.id, a.author_id, a.title, a.summary, a.article_type, a.status, a.content_rating,
                       a.created_at, a.updated_at, a.published_at,
                       COALESCE(s.view_count, 0) AS view_count,
                       COALESCE(s.like_count, 0) AS like_count,
                       COALESCE(s.comment_count, 0) AS comment_count,
                       COALESCE(s.favorite_count, 0) AS favorite_count,
                       video.duration_ms AS video_duration_ms,
                       COALESCE(music.artist, album.album_artist) AS music_artist,
                       album.album_title, music.duration_ms AS music_duration_ms,
                       literature.word_count, literature.reading_minutes, gallery_article.layout_style, game.engine,
                       COALESCE(a.cover_asset_id,
                           CASE a.article_type
                               WHEN 'VIDEO' THEN video.poster_asset_id
                               WHEN 'MUSIC' THEN music.cover_asset_id
                               WHEN 'GALLERY' THEN COALESCE(gallery.thumbnail_asset_id, gallery.image_asset_id)
                               ELSE NULL
                           END
                       ) AS effective_cover_asset_id,
                       COALESCE(tags.names, ARRAY[]::VARCHAR[]) AS tags
                FROM content.article a
                LEFT JOIN content.article_stat s ON s.article_id = a.id
                LEFT JOIN LATERAL (
                    SELECT poster_asset_id, duration_ms FROM content.video_episode
                    WHERE article_id = a.id ORDER BY position, id LIMIT 1
                ) video ON TRUE
                LEFT JOIN LATERAL (
                    SELECT cover_asset_id, artist, duration_ms FROM content.music_track
                    WHERE article_id = a.id ORDER BY position, id LIMIT 1
                ) music ON TRUE
                LEFT JOIN LATERAL (
                    SELECT thumbnail_asset_id, image_asset_id FROM content.gallery_image
                    WHERE article_id = a.id ORDER BY position, id LIMIT 1
                ) gallery ON TRUE
                LEFT JOIN content.music_article album ON album.article_id = a.id
                LEFT JOIN content.literature_article literature ON literature.article_id = a.id
                LEFT JOIN content.gallery_article gallery_article ON gallery_article.article_id = a.id
                LEFT JOIN content.game_article game ON game.article_id = a.id
                LEFT JOIN LATERAL (
                    SELECT array_agg(t.name ORDER BY at.position, t.id) AS names
                    FROM content.article_tag at JOIN content.tag t ON t.id = at.tag_id
                    WHERE at.article_id = a.id
                ) tags ON TRUE
                """;

    private final NamedParameterJdbcTemplate jdbc;
    private final ContentAccessPolicy access;

    public JdbcContentSearchReader(NamedParameterJdbcTemplate jdbc,
                                  ContentAccessPolicy access) {
        this.jdbc = jdbc;
        this.access = access;
    }

    @Override
    public java.util.Map<ArticleType, PageResult<SearchRow>> overview(String keyword, int size, ContentRating viewerRating) {
        var parameters = new MapSqlParameterSource()
                .addValue("keyword", pattern(keyword)).addValue("query", keyword.trim())
                .addValue("viewerRatings", ratingNames(viewerRating)).addValue("limit", size)
                .addValue("overviewTypes", OVERVIEW_TYPES.stream().map(ArticleType::name).toList());
        String ranked = """
                WITH matched AS MATERIALIZED (
                    SELECT a.id,a.article_type,COALESCE(s.like_count,0) AS likes
                    FROM content.article a LEFT JOIN content.article_stat s ON s.article_id=a.id
                    WHERE
                """ + PUBLIC_PREDICATE + ContentVisibilitySql.enabledTypes(access, parameters) + """
                    AND a.article_type IN (:overviewTypes)
                ), totals AS (SELECT article_type,count(*) AS total FROM matched GROUP BY article_type),
                selected AS MATERIALIZED (
                    SELECT top.id,totals.total,top.likes FROM totals CROSS JOIN LATERAL (
                        SELECT id,likes FROM matched WHERE article_type=totals.article_type
                        ORDER BY likes DESC,id DESC LIMIT :limit
                    ) top
                )
                """;
        String cards = selectedCardSelect().replace("SELECT a.id,", "SELECT selected.total, a.id,");
        var rows = jdbc.query(ranked + cards + " ORDER BY a.article_type,selected.likes DESC,a.id DESC", parameters,
                (row, index) -> new OverviewRow(mapRow(row, index), row.getLong("total")));
        var result = new java.util.EnumMap<ArticleType, PageResult<SearchRow>>(ArticleType.class);
        for (ArticleType type : OVERVIEW_TYPES) {
            var selected = rows.stream().filter(row -> row.item().type() == type).toList();
            List<SearchRow> pageItems = selected.stream().map(OverviewRow::item).toList();
            if (type == ArticleType.GAME) pageItems = enrichGames(pageItems);
            result.put(type, PageResult.of(pageItems,
                    new PageWindow(0, size), selected.isEmpty() ? 0 : selected.getFirst().total()));
        }
        return java.util.Map.copyOf(result);
    }

    private record OverviewRow(SearchRow item, long total) { }

    @Override
    public List<String> suggestions(String keyword, int size, ContentRating viewerRating) {
        var parameters = new MapSqlParameterSource()
                .addValue("keyword", pattern(keyword)).addValue("query", keyword.trim())
                .addValue("viewerRatings", ratingNames(viewerRating)).addValue("limit", size);
        return jdbc.queryForList("""
                SELECT a.title
                FROM content.article a
                WHERE """ + " " + PUBLIC_PREDICATE + ContentVisibilitySql.enabledTypes(access, parameters) + """
                ORDER BY a.published_at DESC, a.id DESC
                LIMIT :limit
                """, parameters, String.class);
    }

    @Override
    public PageResult<SearchRow> search(String keyword, ArticleType type, PageWindow pageable, boolean popularFirst, ContentRating viewerRating) {
        return searchPage(keyword, type, pageable, popularFirst, viewerRating, null);
    }

    @Override
    public PageResult<SearchRow> findByTag(String tag, String keyword, ArticleType type, PageWindow pageable, ContentRating viewerRating) {
        return searchPage(keyword, type, pageable, false, viewerRating, tag);
    }

    private PageResult<SearchRow> searchPage(String keyword, ArticleType type, PageWindow pageable, boolean popularFirst,
                                            ContentRating viewerRating, String tag) {
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("keyword", pattern(keyword))
                .addValue("query", keyword.trim())
                .addValue("viewerRatings", ratingNames(viewerRating))
                .addValue("limit", pageable.size())
                .addValue("offset", pageable.offset());
        String predicate = keyword.isBlank() ? ContentVisibilitySql.VISIBLE_TO_VIEWER : PUBLIC_PREDICATE;
        predicate += ContentVisibilitySql.enabledTypes(access, parameters);
        if (tag != null) {
            parameters.addValue("tag", tag);
            predicate += """
                     AND a.id IN (
                        SELECT article_id FROM content.article_tag WHERE tag_id = (
                            SELECT COALESCE(alias.canonical_tag_id, tag.id)
                            FROM content.tag tag LEFT JOIN content.tag_alias alias ON alias.tag_id = tag.id
                            WHERE tag.normalized_name = :tag
                        )
                     )
                    """;
        }
        String typePredicate = "";
        if (type != null) {
            typePredicate = " AND a.article_type = :articleType ";
            parameters.addValue("articleType", type.name());
        }
        String order = popularFirst
                ? " ORDER BY COALESCE(s.like_count, 0) DESC, a.id DESC "
                : " ORDER BY a.published_at DESC, a.id DESC ";
        // Page lightweight candidates before loading media previews and tags. Otherwise a deep
        // offset can hydrate every matching article merely to discard it during the final sort.
        String selected = """
                WITH selected AS MATERIALIZED (
                    SELECT a.id, a.published_at, COALESCE(s.like_count, 0) AS likes
                    FROM content.article a LEFT JOIN content.article_stat s ON s.article_id = a.id
                    WHERE
                """ + predicate + typePredicate + order + " LIMIT :limit OFFSET :offset) ";
        String selectedOrder = popularFirst
                ? " ORDER BY selected.likes DESC, selected.id DESC "
                : " ORDER BY selected.published_at DESC, selected.id DESC ";
        List<SearchRow> items = enrichGames(jdbc.query(selected + selectedCardSelect() + selectedOrder, parameters, this::mapRow));
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM content.article a WHERE "
                + predicate + typePredicate, parameters, Long.class);
        return PageResult.of(items, pageable, total == null ? 0L : total);
    }

    @Override
    public PageResult<SearchRow> findByAuthor(long authorId, ArticleType type, PageWindow pageable, ContentRating viewerRating) {
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("authorId", authorId)
                .addValue("viewerRatings", ratingNames(viewerRating))
                .addValue("limit", pageable.size())
                .addValue("offset", pageable.offset());
        String typePredicate = "";
        if (type != null) {
            typePredicate = " AND a.article_type = :articleType ";
            parameters.addValue("articleType", type.name());
        }
        String predicate = " a.author_id = :authorId AND " + ContentVisibilitySql.VISIBLE_TO_VIEWER + typePredicate
                + ContentVisibilitySql.enabledTypes(access, parameters);
        List<SearchRow> items = enrichGames(jdbc.query(cardSelect() + " WHERE " + predicate
                + " ORDER BY a.published_at DESC, a.id DESC LIMIT :limit OFFSET :offset ", parameters, this::mapRow));
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM content.article a WHERE " + predicate,
                parameters, Long.class);
        return PageResult.of(items, pageable, total == null ? 0L : total);
    }

    @Override
    public PageResult<SearchRow> findOwned(long ownerId, ArticleType type, PageWindow pageable) {
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("ownerId", ownerId)
                .addValue("limit", pageable.size())
                .addValue("offset", pageable.offset());
        String typePredicate = "";
        if (type != null) {
            typePredicate = " AND a.article_type = :articleType ";
            parameters.addValue("articleType", type.name());
        }
        String predicate = """
                a.author_id = :ownerId
                AND a.deleted_at IS NULL
                """ + typePredicate;
        List<SearchRow> items = enrichGames(jdbc.query(cardSelect() + " WHERE " + predicate
                + " ORDER BY a.updated_at DESC, a.id DESC LIMIT :limit OFFSET :offset ", parameters, this::mapRow));
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM content.article a WHERE " + predicate,
                parameters, Long.class);
        return PageResult.of(items, pageable, total == null ? 0L : total);
    }

    @Override
    public PageResult<SearchRow> findFavorites(long ownerId, Long viewerId, PageWindow pageable, ContentRating viewerRating) {
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("ownerId", ownerId)
                .addValue("viewerId", viewerId == null ? -1L : viewerId)
                .addValue("viewerRatings", ratingNames(viewerRating))
                .addValue("limit", pageable.size())
                .addValue("offset", pageable.offset());
        String joins = """
                JOIN collection.collection_article favorite ON favorite.article_id = a.id
                JOIN collection.user_collection collection ON collection.id = favorite.collection_id
                """;
        // 内容分级始终按当前查看者（viewerRatings）而非收藏夹所有者过滤，防止越级暴露历史收藏中的成人分级作品；
        // 非公开列出（UNLISTED）的作品仅对收藏夹所有者本人可见。
        String predicate = """
                collection.owner_id = :ownerId
                AND (collection.visibility = 'PUBLIC' OR collection.owner_id = :viewerId)
                AND (a.visibility = 'PUBLIC' OR collection.owner_id = :viewerId)
                """ + "AND " + ContentVisibilitySql.READABLE_BY_MEMBER + " AND a.content_rating IN (:viewerRatings)"
                + ContentVisibilitySql.enabledTypes(access, parameters);
        List<SearchRow> items = enrichGames(jdbc.query(cardSelect() + joins + " WHERE " + predicate
                + " ORDER BY favorite.created_at DESC, a.id DESC LIMIT :limit OFFSET :offset ",
                parameters, this::mapRow));
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM content.article a " + joins + " WHERE " + predicate,
                parameters, Long.class);
        return PageResult.of(items, pageable, total == null ? 0L : total);
    }

    private List<SearchRow> enrichGames(List<SearchRow> items) {
        if (items.isEmpty()) return items;
        Map<Long, Long> coverByGameId = new LinkedHashMap<>();
        items.forEach(row -> {
            if (row.type() == ArticleType.GAME) coverByGameId.put(row.id(), row.coverAssetId());
        });
        if (coverByGameId.isEmpty()) return items;
        Map<Long, JdbcGamePreviewBatchLoader.GameExtras> extrasByGame = JdbcGamePreviewBatchLoader.load(jdbc, coverByGameId);
        return items.stream().map(row -> {
            if (!(row.preview() instanceof ContentFeedReader.GameData game)) return row;
            var extras = extrasByGame.getOrDefault(row.id(), JdbcGamePreviewBatchLoader.GameExtras.EMPTY);
            var enriched = new ContentFeedReader.GameData(game.engine(), extras.platforms(), extras.screenshotAssetIds());
            return new SearchRow(row.id(), row.authorId(), row.title(), row.summary(), row.coverAssetId(),
                    row.type(), row.status(), row.rating(), row.tags(), row.viewCount(), row.likeCount(),
                    row.createdAt(), row.updatedAt(), enriched, row.commentCount(), row.favoriteCount(), row.publishedAt());
        }).toList();
    }

    private static String cardSelect() {
        return SEARCH_SELECT;
    }

    private static String selectedCardSelect() {
        // Keep the bounded page as the driving relation; OFFSET 0 prevents flattening the
        // indexed article lookup back into a scan of the full article table.
        return SEARCH_SELECT.replace("FROM content.article a",
                "FROM selected JOIN LATERAL (SELECT * FROM content.article WHERE id=selected.id OFFSET 0) a ON TRUE");
    }

    private SearchRow mapRow(ResultSet rs, int rowNumber) throws SQLException {
        ArticleType type = ArticleType.valueOf(rs.getString("article_type"));
        ContentFeedReader.PreviewData preview = switch (type) {
            case VIDEO -> new ContentFeedReader.VideoData(nullableLong(rs, "video_duration_ms"));
            case MUSIC -> new ContentFeedReader.MusicData(rs.getString("music_artist"), rs.getString("album_title"),
                    nullableLong(rs, "music_duration_ms"));
            case LITERATURE -> new ContentFeedReader.LiteratureData(rs.getInt("word_count"), rs.getInt("reading_minutes"));
            case GALLERY -> new ContentFeedReader.GalleryData(rs.getString("layout_style"));
            case GAME -> new ContentFeedReader.GameData(rs.getString("engine"));
        };
        OffsetDateTime published = rs.getObject("published_at", OffsetDateTime.class);
        return new SearchRow(
                rs.getLong("id"), rs.getLong("author_id"), rs.getString("title"), rs.getString("summary"),
                nullableLong(rs, "effective_cover_asset_id"), type,
                ArticleStatus.valueOf(rs.getString("status")),
                ContentRating.valueOf(rs.getString("content_rating")), tags(rs.getArray("tags")),
                rs.getLong("view_count"), rs.getLong("like_count"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                rs.getObject("updated_at", OffsetDateTime.class).toInstant(), preview,
                rs.getLong("comment_count"), rs.getLong("favorite_count"), published == null ? null : published.toInstant()
        );
    }

    private static List<String> tags(Array array) throws SQLException {
        if (array == null) return List.of();
        Object raw = array.getArray();
        return raw instanceof String[] values ? Arrays.asList(values) : List.of();
    }

    private static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    private static String pattern(String keyword) {
        return "%" + keyword.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
    }

    /** 上限缺失按最严（GENERAL）处理：门禁的失败方向必须是收紧。 */
    private static List<String> ratingNames(ContentRating viewerRating) {
        return (viewerRating == null ? ContentRating.GENERAL : viewerRating).atMostNames();
    }
}
