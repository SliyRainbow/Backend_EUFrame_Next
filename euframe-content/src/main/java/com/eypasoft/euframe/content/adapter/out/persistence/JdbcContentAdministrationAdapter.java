package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.content.application.command.ContentArticleWriteModel;
import com.eypasoft.euframe.content.application.port.out.ContentAdministrationPort;
import com.eypasoft.euframe.content.application.query.ContentAdministrationView;
import com.eypasoft.euframe.content.domain.model.ArticleRevisionStatus;
import com.eypasoft.euframe.content.domain.model.ArticleStatus;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.content.domain.model.ArticleVisibility;
import com.eypasoft.euframe.content.domain.model.ContentDownloadSettings;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.content.domain.model.GalleryLayout;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Repository
public class JdbcContentAdministrationAdapter implements ContentAdministrationPort {
    private final NamedParameterJdbcTemplate jdbc;
    private final JdbcArticleTagWriter tagWriter;
    private final JdbcArticleBodyImageWriter bodyImageWriter;
    private final JdbcLiteratureContentWriter literatureWriter;
    private final JdbcArticleDownloadWriter downloadWriter;

    public JdbcContentAdministrationAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.tagWriter = new JdbcArticleTagWriter(jdbc);
        this.bodyImageWriter = new JdbcArticleBodyImageWriter(jdbc);
        this.literatureWriter = new JdbcLiteratureContentWriter(jdbc);
        this.downloadWriter = new JdbcArticleDownloadWriter(jdbc);
    }

    @Override
    public PageResult<ContentAdministrationView.Item> find(ArticleStatus status, String titleKeyword, PageWindow pageable) {
        return find(null, status, titleKeyword, pageable);
    }

    @Override
    public PageResult<ContentAdministrationView.Item> find(
            ArticleType type, ArticleStatus status, String titleKeyword, PageWindow pageable
    ) {
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("limit", pageable.size())
                .addValue("offset", pageable.offset());
        String predicate = " WHERE a.deleted_at IS NULL ";
        if (type != null) {
            predicate += " AND a.article_type = :type ";
            parameters.addValue("type", type.name());
        }
        if (status != null) {
            predicate += " AND a.status = :status ";
            parameters.addValue("status", status.name());
        }
        String keyword = titleKeyword == null ? "" : titleKeyword.trim();
        if (!keyword.isEmpty()) {
            // 只搜标题：COUNT 查询不 join 作者表，扩到作者名会让两条 SQL 的谓词对不上
            predicate += " AND a.title ILIKE :keyword ESCAPE '\\' ";
            parameters.addValue("keyword", "%" + escapeLike(keyword) + "%");
        }
        List<ContentAdministrationView.Item> items = jdbc.query("""
                SELECT a.id, a.author_id, u.username, u.nickname, a.title, a.summary,
                       a.cover_asset_id, a.article_type, a.status,
                       COALESCE(s.view_count, 0) AS view_count,
                       COALESCE(s.like_count, 0) AS like_count,
                       a.created_at, a.updated_at, a.rejection_reason, revision.status AS revision_status
                FROM content.article a
                JOIN identity.user_account u ON u.id = a.author_id
                LEFT JOIN content.article_stat s ON s.article_id = a.id
                LEFT JOIN content.article_revision revision ON revision.article_id = a.id
                """ + predicate + " ORDER BY a.created_at DESC, a.id DESC LIMIT :limit OFFSET :offset ",
                parameters, this::mapItem);
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM content.article a" + predicate,
                parameters, Long.class);
        return PageResult.of(items, pageable, total == null ? 0L : total);
    }

    /** 关键词里的 % 和 _ 是用户输入的普通字符，不该当通配符用。 */
    private static String escapeLike(String keyword) {
        return keyword.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    /**
     * 两路各走各的部分索引：待审作品按最后一次提交（提交即保存，updated_at 就是送审时间），
     * 修订稿按 submitted_at。修订稿显示改后的标题——审核员审的是改后的样子；
     * 标题取自修订稿 JSON 的 title 字段，与 {@link JdbcArticleRevisionAdapter} 存的命令同一结构。
     */
    @Override
    public PageResult<ContentAdministrationView.QueueItem> findReviewQueue(PageWindow pageable) {
        List<ContentAdministrationView.QueueItem> items = jdbc.query("""
                SELECT queue.id, queue.subject, queue.article_type, queue.title, queue.author_id, u.username, u.nickname,
                       queue.cover_asset_id, queue.submitted_at, queue.version
                FROM (
                    SELECT a.id, 'SUBMISSION' AS subject, a.article_type, a.title, a.author_id, a.cover_asset_id,
                           a.updated_at AS submitted_at, a.version
                    FROM content.article a
                    WHERE a.status = 'IN_REVIEW' AND a.deleted_at IS NULL
                    UNION ALL
                    SELECT a.id, 'REVISION', a.article_type, COALESCE(revision.content->>'title', a.title), a.author_id,
                           a.cover_asset_id, revision.submitted_at, a.version
                    FROM content.article_revision revision
                    JOIN content.article a ON a.id = revision.article_id
                    WHERE revision.status = 'IN_REVIEW' AND a.deleted_at IS NULL
                ) queue
                JOIN identity.user_account u ON u.id = queue.author_id
                ORDER BY queue.submitted_at, queue.id
                LIMIT :limit OFFSET :offset
                """, Map.of("limit", pageable.size(), "offset", pageable.offset()), (rs, rowNumber) ->
                new ContentAdministrationView.QueueItem(
                        rs.getLong("id"), ContentAdministrationView.ReviewSubject.valueOf(rs.getString("subject")),
                        ArticleType.valueOf(rs.getString("article_type")), rs.getString("title"), rs.getLong("author_id"),
                        rs.getString("username"), rs.getString("nickname"), mediaUrl(nullableLong(rs, "cover_asset_id")),
                        instant(rs, "submitted_at"), rs.getLong("version")
                ));
        return PageResult.of(items, pageable, countReviewQueue());
    }

    @Override
    public long countReviewQueue() {
        Long count = jdbc.queryForObject("""
                SELECT (SELECT COUNT(*) FROM content.article WHERE status = 'IN_REVIEW' AND deleted_at IS NULL)
                     + (SELECT COUNT(*) FROM content.article_revision revision
                        JOIN content.article a ON a.id = revision.article_id
                        WHERE revision.status = 'IN_REVIEW' AND a.deleted_at IS NULL)
                """, Map.of(), Long.class);
        return count == null ? 0L : count;
    }

    @Override
    public Optional<ReviewTarget> findReviewTarget(long articleId) {
        List<ReviewTarget> rows = jdbc.query("""
                SELECT a.id, a.author_id, a.article_type, a.status, a.version, a.title, revision.status AS revision_status
                FROM content.article a
                LEFT JOIN content.article_revision revision ON revision.article_id = a.id
                WHERE a.id = :articleId AND a.deleted_at IS NULL
                """, Map.of("articleId", articleId), (rs, rowNumber) -> new ReviewTarget(
                rs.getLong("id"), rs.getLong("author_id"), ArticleType.valueOf(rs.getString("article_type")),
                ArticleStatus.valueOf(rs.getString("status")), rs.getLong("version"), rs.getString("title"),
                revisionStatus(rs)
        ));
        return rows.stream().findFirst();
    }

    @Override
    public Optional<ReviewRecord> findReviewRecord(long articleId) {
        List<ReviewRecord> rows = jdbc.query("""
                SELECT a.id, a.author_id, u.username, u.nickname, a.article_type, a.status, a.version,
                       a.created_at, a.updated_at, a.published_at, a.rejection_reason,
                       (SELECT COUNT(*) FROM content.article x WHERE x.author_id=a.author_id AND x.deleted_at IS NULL) submission_count,
                       (SELECT COUNT(*) FROM content.article x WHERE x.author_id=a.author_id AND x.status='REJECTED' AND x.deleted_at IS NULL) rejected_count
                FROM content.article a JOIN identity.user_account u ON u.id=a.author_id
                WHERE a.id=:articleId AND a.deleted_at IS NULL
                """, Map.of("articleId", articleId), (rs, n) -> new ReviewRecord(
                rs.getLong("id"), ArticleType.valueOf(rs.getString("article_type")),
                ArticleStatus.valueOf(rs.getString("status")), rs.getLong("version"), instant(rs, "created_at"),
                instant(rs, "updated_at"), nullableInstant(rs, "published_at"), rs.getString("rejection_reason"),
                new ContentAdministrationView.ReviewAuthor(rs.getLong("author_id"), rs.getString("username"),
                        rs.getString("nickname"), rs.getLong("submission_count"), rs.getLong("rejected_count")),
                List.of(), List.of()));
        if (rows.isEmpty()) return Optional.empty();
        ReviewRecord base = rows.getFirst();
        // 统一读 content.article_media 注册表（V34 引入，由来源表触发器维护）：
        // 按 (article_id, role, position) 走 idx_article_media_article_role，再按主键回捞 media_asset，无需排序步骤。
        // 封面只出现一次（唯一权威是 article.cover_asset_id），排序带作者声明的 position。
        List<ContentAdministrationView.MediaItem> media = jdbc.query("""
                SELECT m.id, media.role, m.original_filename, m.media_kind, m.mime_type, m.byte_size,
                       m.sha256, m.status, m.duration_ms, media.caption,
                       media.role <> 'BODY_IMAGE' AS editable
                FROM content.article_media media
                JOIN content.media_asset m ON m.id = media.asset_id
                WHERE media.article_id = :articleId
                ORDER BY media.role, media.position, media.asset_id
                """, Map.of("articleId", articleId), (rs, n) -> new ContentAdministrationView.MediaItem(
                rs.getLong("id"), rs.getString("role"), rs.getString("original_filename"), rs.getString("media_kind"),
                rs.getString("mime_type"), rs.getLong("byte_size"), rs.getString("sha256"), rs.getString("status"),
                (Long) rs.getObject("duration_ms"), "/api/content/media-assets/" + rs.getLong("id") + "/content",
                rs.getString("caption"), rs.getBoolean("editable")));
        List<ContentAdministrationView.ReviewEvent> history = jdbc.query("""
                SELECT e.id,e.reviewer_id,COALESCE(u.nickname,u.username) reviewer_name,e.action,e.from_status,e.to_status,
                       e.reason_code,e.reason,e.internal_note,e.created_at,e.target = 'REVISION' AS revision
                FROM content.article_review_event e LEFT JOIN identity.user_account u ON u.id=e.reviewer_id
                WHERE e.article_id=:articleId ORDER BY e.created_at DESC,e.id DESC
                """, Map.of("articleId", articleId), (rs, n) -> new ContentAdministrationView.ReviewEvent(
                rs.getLong("id"), rs.getLong("reviewer_id"), rs.getString("reviewer_name"), rs.getString("action"),
                rs.getString("from_status"), rs.getString("to_status"), rs.getString("reason_code"), rs.getString("reason"),
                rs.getString("internal_note"), instant(rs, "created_at"), rs.getBoolean("revision")));
        return Optional.of(new ReviewRecord(base.id(), base.type(), base.status(), base.version(), base.createdAt(),
                base.updatedAt(), base.publishedAt(), base.rejectionReason(), base.author(), media, history));
    }

    @Override
    public boolean isUsableReviewImage(long articleId, long assetId, long reviewerId) {
        Boolean usable = jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1
                    FROM content.article a
                    JOIN content.media_asset m ON m.id=:assetId AND m.owner_id IN (a.author_id,:reviewerId)
                    WHERE a.id=:articleId AND a.deleted_at IS NULL
                      AND m.status='READY' AND m.media_kind='IMAGE'
                )
                """, Map.of("articleId", articleId, "assetId", assetId, "reviewerId", reviewerId), Boolean.class);
        return Boolean.TRUE.equals(usable);
    }

    @Override
    public boolean isUsableReviewAsset(long articleId, long assetId, long reviewerId) {
        Boolean usable = jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM content.article a JOIN content.media_asset m
                    ON m.id=:assetId AND m.owner_id IN (a.author_id,:reviewerId) AND m.status='READY'
                    WHERE a.id=:articleId AND a.deleted_at IS NULL)
                """, Map.of("articleId", articleId, "assetId", assetId, "reviewerId", reviewerId), Boolean.class);
        return Boolean.TRUE.equals(usable);
    }

    @Override
    public boolean isUsableReviewDownloadAsset(long articleId, long assetId, long reviewerId) {
        Boolean usable = jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM content.article a
                    JOIN content.media_asset m ON m.id = :assetId
                    WHERE a.id = :articleId AND a.deleted_at IS NULL
                      AND (
                          (m.owner_id IN (a.author_id, :reviewerId) AND m.status = 'READY')
                          OR EXISTS (
                              SELECT 1 FROM content.article_media media
                              WHERE media.article_id = a.id AND media.asset_id = :assetId
                          )
                      )
                )
                """, Map.of("articleId", articleId, "assetId", assetId, "reviewerId", reviewerId), Boolean.class);
        return Boolean.TRUE.equals(usable);
    }

    /**
     * 替换是否成立：被替换的资产必须真的被这篇文章引用着，新资产必须属于作者或当前审核员、
     * 已就绪、且媒体类型与旧资产一致（不允许拿一张图换掉一个视频）。
     *
     * <p>「是否被引用」原本是 8 路 OR EXISTS 逐表试探，现在收敛成注册表上的一次
     * {@code (article_id, asset_id)} 主键前缀查找。</p>
     *
     * <p>正文插图（BODY_IMAGE）不算可替换的引用：它的来源是正文 HTML 里的地址，
     * 只改登记行会让正文仍指向旧图、登记却换成新图。要换插图，审核员直接改正文。</p>
     */
    @Override
    public boolean isCompatibleReviewReplacement(long articleId, long oldAssetId, long newAssetId, long reviewerId) {
        Boolean compatible = jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM content.article a
                    JOIN content.media_asset old_asset ON old_asset.id=:oldAssetId
                    JOIN content.media_asset new_asset ON new_asset.id=:newAssetId
                      AND new_asset.owner_id IN (a.author_id,:reviewerId) AND new_asset.status='READY'
                      AND new_asset.media_kind=old_asset.media_kind
                    WHERE a.id=:articleId AND a.deleted_at IS NULL
                      AND EXISTS (
                        SELECT 1 FROM content.article_media media
                        WHERE media.article_id = a.id AND media.asset_id = :oldAssetId
                          AND media.role <> 'BODY_IMAGE'
                      )
                )
                """, Map.of("articleId", articleId, "oldAssetId", oldAssetId,
                "newAssetId", newAssetId, "reviewerId", reviewerId), Boolean.class);
        return Boolean.TRUE.equals(compatible);
    }

    @Override
    public int updateReviewRevision(long articleId, String title, String summary, String sanitizedBodyHtml,
                                    Long coverAssetId, ContentRating rating, long expectedVersion) {
        return jdbc.update("""
                UPDATE content.article
                SET title=:title, summary=:summary, body_html=:bodyHtml, search_text=:searchText,
                    cover_asset_id=:coverAssetId, content_rating=COALESCE(:rating, content_rating),
                    updated_at=CURRENT_TIMESTAMP, version=version+1
                WHERE id=:articleId AND deleted_at IS NULL AND status IN ('IN_REVIEW','PUBLISHED')
                  AND version=:expectedVersion
                """, new MapSqlParameterSource().addValue("articleId", articleId).addValue("title", title)
                .addValue("summary", summary).addValue("bodyHtml", sanitizedBodyHtml)
                .addValue("searchText", ArticleSearchText.from(title, summary, sanitizedBodyHtml))
                .addValue("coverAssetId", coverAssetId)
                .addValue("rating", rating == null ? null : rating.name(), Types.VARCHAR)
                .addValue("expectedVersion", expectedVersion));
    }

    @Override
    public void updateReviewVisibility(long articleId, ArticleVisibility visibility) {
        jdbc.update("""
                UPDATE content.article
                SET visibility = :visibility
                WHERE id = :articleId AND deleted_at IS NULL
                """, Map.of("articleId", articleId, "visibility", visibility.name()));
    }

    @Override
    public void replaceReviewTags(long articleId, List<String> tags) {
        jdbc.update("DELETE FROM content.article_tag WHERE article_id=:articleId", Map.of("articleId", articleId));
        tagWriter.write(articleId, tags);
    }

    @Override
    public void replaceReviewTaxonomy(
            long articleId, ArticleType type, List<ContentArticleWriteModel.TaxonomyAssignment> taxonomy
    ) {
        jdbc.update("DELETE FROM content.article_taxonomy WHERE article_id = :articleId", Map.of("articleId", articleId));
        for (ContentArticleWriteModel.TaxonomyAssignment assignment : taxonomy) {
            jdbc.update("""
                    INSERT INTO content.article_taxonomy (article_id, article_type, dimension_id, term_id, position)
                    VALUES (:articleId, :articleType, :dimensionId, :termId, :position)
                    """, new MapSqlParameterSource()
                    .addValue("articleId", articleId)
                    .addValue("articleType", type.name())
                    .addValue("dimensionId", assignment.dimensionId())
                    .addValue("termId", assignment.termId())
                    .addValue("position", assignment.position()));
        }
    }

    @Override
    public void replaceReviewAttachments(long articleId, List<ReviewAttachment> attachments) {
        jdbc.update("DELETE FROM content.article_asset WHERE article_id=:articleId AND asset_role IN ('ATTACHMENT','SOURCE','DOWNLOAD','PROMOTION')",
                Map.of("articleId", articleId));
        Map<String, Integer> positions = new HashMap<>();
        for (ReviewAttachment attachment : attachments) {
            int position = positions.getOrDefault(attachment.role(), 0);
            jdbc.update("""
                    INSERT INTO content.article_asset(article_id,asset_id,asset_role,position,caption)
                    VALUES(:articleId,:assetId,:role,:position,:caption)
                    """, new MapSqlParameterSource().addValue("articleId", articleId)
                    .addValue("assetId", attachment.assetId()).addValue("role", attachment.role())
                    .addValue("position", position).addValue("caption", attachment.caption()));
            positions.put(attachment.role(), position + 1);
        }
    }

    @Override
    public void replaceBodyImages(long articleId, List<Long> assetIds) {
        bodyImageWriter.replace(articleId, assetIds);
    }

    /**
     * 替换作品对指定资产的全部结构化引用。
     *
     * <p>从事务内维护的引用注册表读取实际来源，再由 {@link MediaSourceKind#updateStatement} 定向更新。
     * 无引用时不执行更新；正文插图不属于此操作的替换范围，兼容性由 {@link #isCompatibleReviewReplacement} 校验。</p>
     */
    @Override
    public void replaceReviewAsset(long articleId, long oldAssetId, long newAssetId) {
        List<AssetReference> references = jdbc.query("""
                SELECT source_kind, source_id, role
                FROM content.article_media
                WHERE article_id = :articleId AND asset_id = :oldAssetId AND role <> 'BODY_IMAGE'
                ORDER BY source_kind, source_id, role
                """, Map.of("articleId", articleId, "oldAssetId", oldAssetId),
                (rs, n) -> new AssetReference(MediaSourceKind.parse(rs.getString("source_kind")),
                        rs.getLong("source_id"), rs.getString("role")));
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("articleId", articleId)
                .addValue("oldAssetId", oldAssetId)
                .addValue("newAssetId", newAssetId);
        for (AssetReference reference : references) {
            jdbc.update(reference.kind().updateStatement(reference.role()),
                    new MapSqlParameterSource(parameters.getValues())
                            .addValue("sourceId", reference.sourceId()));
        }
    }

    /** 注册表里的一条资产引用：它在哪张表（{@code kind}）的哪一行（{@code sourceId}）的哪个列（{@code role}）。 */
    private record AssetReference(MediaSourceKind kind, long sourceId, String role) { }

    @Override
    public void updateReviewLiteratureChapters(long articleId, List<RevisedChapter> chapters) {
        literatureWriter.updateReviewChapters(articleId, chapters);
    }

    @Override
    public void updateReviewGameMetadata(long articleId, String developer, String engine, LocalDate releaseDate) {
        int updated = jdbc.update("""
                UPDATE content.game_article
                SET developer = :developer, engine = :engine, release_date = :releaseDate
                WHERE article_id = :articleId
                """, new MapSqlParameterSource()
                .addValue("articleId", articleId)
                .addValue("developer", developer)
                .addValue("engine", engine)
                .addValue("releaseDate", releaseDate));
        if (updated != 1) {
            throw new IllegalStateException("Article " + articleId + " is missing its GAME extension row");
        }
    }

    @Override
    public void updateReviewMusicMetadata(long articleId, String albumTitle, String albumArtist, LocalDate releaseDate) {
        int updated = jdbc.update("""
                UPDATE content.music_article
                SET album_title = :albumTitle, album_artist = :albumArtist, release_date = :releaseDate
                WHERE article_id = :articleId
                """, new MapSqlParameterSource()
                .addValue("articleId", articleId)
                .addValue("albumTitle", albumTitle)
                .addValue("albumArtist", albumArtist)
                .addValue("releaseDate", releaseDate));
        if (updated != 1) {
            throw new IllegalStateException("Article " + articleId + " is missing its MUSIC extension row");
        }
    }

    @Override
    public void updateReviewGalleryLayout(long articleId, GalleryLayout layoutStyle) {
        int updated = jdbc.update("""
                UPDATE content.gallery_article
                SET layout_style = :layoutStyle
                WHERE article_id = :articleId
                """, Map.of("articleId", articleId, "layoutStyle", layoutStyle.name()));
        if (updated != 1) {
            throw new IllegalStateException("Article " + articleId + " is missing its GALLERY extension row");
        }
    }

    @Override
    public void updateReviewDownloads(long articleId, ContentDownloadSettings downloads) {
        downloadWriter.write(articleId, downloads);
    }

    @Override
    public void updateReviewGameLinkPolicies(long articleId, List<GameLinkPolicy> policies) {
        for (GameLinkPolicy item : policies) {
            int updated = jdbc.update("""
                    UPDATE content.game_download_link
                    SET download_policy = :downloadPolicy
                    WHERE id = :linkId AND article_id = :articleId
                    """, new MapSqlParameterSource()
                    .addValue("articleId", articleId)
                    .addValue("linkId", item.linkId())
                    .addValue("downloadPolicy", item.downloadPolicy().name()));
            if (updated != 1) {
                throw new BusinessException("提交了不属于当前游戏的网盘链接 ID");
            }
        }
    }

    @Override
    public boolean hasPublishableMedia(long articleId, ArticleType type) {
        String sql = switch (type) {
            case VIDEO -> """
                    SELECT EXISTS (
                        SELECT 1 FROM content.video_episode episode
                        JOIN content.media_asset asset ON asset.id = episode.video_asset_id
                        WHERE episode.article_id = :articleId
                          AND asset.status = 'READY' AND asset.media_kind = 'VIDEO'
                    )
                    """;
            case MUSIC -> """
                    SELECT EXISTS (
                        SELECT 1 FROM content.music_track track
                        JOIN content.media_asset asset ON asset.id = track.audio_asset_id
                        WHERE track.article_id = :articleId
                          AND asset.status = 'READY' AND asset.media_kind = 'AUDIO'
                    )
                    """;
            case GALLERY -> """
                    SELECT EXISTS (
                        SELECT 1 FROM content.gallery_image image
                        JOIN content.media_asset asset ON asset.id = image.image_asset_id
                        WHERE image.article_id = :articleId
                          AND asset.status = 'READY' AND asset.media_kind = 'IMAGE'
                    )
                    """;
            // 游戏的资源可以只是网盘链接；老站迁入的资源文件记作 OTHER
            case GAME -> """
                    SELECT EXISTS (
                        SELECT 1 FROM content.game_package package
                        JOIN content.media_asset asset ON asset.id = package.asset_id
                        WHERE package.article_id = :articleId
                          AND asset.status = 'READY' AND asset.media_kind IN ('ARCHIVE', 'OTHER')
                    ) OR EXISTS (
                        SELECT 1 FROM content.game_download_link link WHERE link.article_id = :articleId
                    )
                    """;
            // 小说至少要有一章（章节正文不能为空由提交时的校验保证）
            case LITERATURE -> """
                    SELECT EXISTS (SELECT 1 FROM content.literature_chapter chapter WHERE chapter.article_id = :articleId)
                    """;
        };
        Boolean result = jdbc.queryForObject(sql, Map.of("articleId", articleId), Boolean.class);
        return Boolean.TRUE.equals(result);
    }

    @Override
    public int updateReview(long articleId, ArticleStatus status, String reason, long reviewerId, long expectedVersion) {
        int updated = jdbc.update("""
                UPDATE content.article
                SET status = :status,
                    published_at = CASE WHEN :status = 'PUBLISHED'
                        THEN COALESCE(published_at, CURRENT_TIMESTAMP) ELSE published_at END,
                    rejection_reason = :reason,
                    reviewed_by = :reviewerId,
                    reviewed_at = CURRENT_TIMESTAMP,
                    updated_at = CURRENT_TIMESTAMP,
                    version = version + 1
                WHERE id = :articleId AND deleted_at IS NULL AND status='IN_REVIEW' AND version=:expectedVersion
                """, new MapSqlParameterSource()
                .addValue("articleId", articleId).addValue("status", status.name())
                .addValue("reason", reason).addValue("reviewerId", reviewerId).addValue("expectedVersion", expectedVersion));
        // 小说的章节随作品一起对读者可见：还没记过首次发布时间的章节从这时算起（其它品类这条语句命中零行）
        if (updated == 1 && status == ArticleStatus.PUBLISHED) {
            jdbc.update("""
                    UPDATE content.literature_chapter SET published_at = CURRENT_TIMESTAMP
                    WHERE article_id = :articleId AND published_at IS NULL
                    """, Map.of("articleId", articleId));
        }
        return updated;
    }

    /** 下架不改 updated_at：那是作品内容最近一次更新的时间，下架不是编辑 */
    @Override
    public int takeDown(long articleId, String reason, long reviewerId, long expectedVersion) {
        return jdbc.update("""
                UPDATE content.article
                SET status = 'REJECTED', rejection_reason = :reason, reviewed_by = :reviewerId,
                    reviewed_at = CURRENT_TIMESTAMP, version = version + 1
                WHERE id = :articleId AND deleted_at IS NULL AND status = 'PUBLISHED' AND version = :expectedVersion
                """, new MapSqlParameterSource().addValue("articleId", articleId).addValue("reason", reason)
                .addValue("reviewerId", reviewerId).addValue("expectedVersion", expectedVersion));
    }

    @Override
    public int softDelete(long articleId, long expectedVersion) {
        return jdbc.update("""
                UPDATE content.article SET deleted_at = CURRENT_TIMESTAMP, version = version + 1
                WHERE id = :articleId AND deleted_at IS NULL AND version = :expectedVersion
                """, Map.of("articleId", articleId, "expectedVersion", expectedVersion));
    }

    @Override
    public void appendReviewEvent(long articleId, long reviewerId, String action, ArticleStatus fromStatus,
                                  ArticleStatus toStatus, String reasonCode, String reason, String internalNote,
                                  boolean revision) {
        jdbc.update("""
                INSERT INTO content.article_review_event(
                    article_id,reviewer_id,action,from_status,to_status,reason_code,reason,internal_note,target
                )
                VALUES(:articleId,:reviewerId,:action,:fromStatus,:toStatus,:reasonCode,:reason,:internalNote,:target)
                """, new MapSqlParameterSource().addValue("articleId", articleId).addValue("reviewerId", reviewerId)
                .addValue("action", action).addValue("fromStatus", fromStatus.name()).addValue("toStatus", toStatus.name())
                .addValue("reasonCode", reasonCode).addValue("reason", reason).addValue("internalNote", internalNote)
                .addValue("target", revision ? "REVISION" : "ARTICLE"));
    }

    @Override
    public long countAll() {
        Long count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM content.article WHERE deleted_at IS NULL", Map.of(), Long.class);
        return count == null ? 0L : count;
    }

    @Override
    public long countByStatus(ArticleStatus status) {
        Long count = jdbc.queryForObject("""
                SELECT COUNT(*) FROM content.article
                WHERE status = :status AND deleted_at IS NULL
                """, Map.of("status", status.name()), Long.class);
        return count == null ? 0L : count;
    }

    private ContentAdministrationView.Item mapItem(ResultSet rs, int rowNumber) throws SQLException {
        return new ContentAdministrationView.Item(
                rs.getLong("id"), rs.getLong("author_id"), rs.getString("username"), rs.getString("nickname"),
                rs.getString("title"), rs.getString("summary"), nullableLong(rs, "cover_asset_id"),
                mediaUrl(nullableLong(rs, "cover_asset_id")),
                ArticleType.valueOf(rs.getString("article_type")), ArticleStatus.valueOf(rs.getString("status")),
                rs.getLong("view_count"), rs.getLong("like_count"), instant(rs, "created_at"), instant(rs, "updated_at"),
                rs.getString("rejection_reason"), revisionStatus(rs)
        );
    }

    private static ArticleRevisionStatus revisionStatus(ResultSet rs) throws SQLException {
        String value = rs.getString("revision_status");
        return value == null ? null : ArticleRevisionStatus.valueOf(value);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, OffsetDateTime.class).toInstant();
    }

    private static Instant nullableInstant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static Long nullableLong(ResultSet rs, String column) throws SQLException {
        return (Long) rs.getObject(column);
    }

    private static String mediaUrl(Long assetId) {
        return assetId == null ? null : "/api/content/media-assets/" + assetId + "/content";
    }
}
