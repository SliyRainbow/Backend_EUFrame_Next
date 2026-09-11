package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.application.port.out.ContentAdministrationPort;
import com.eypasoft.euframe.content.application.query.ContentAdministrationView;
import com.eypasoft.euframe.content.domain.model.ArticleStatus;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.HashMap;

@Repository
public class JdbcContentAdministrationAdapter implements ContentAdministrationPort {
    private final NamedParameterJdbcTemplate jdbc;

    public JdbcContentAdministrationAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Page<ContentAdministrationView.Item> find(ArticleStatus status, String titleKeyword, Pageable pageable) {
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("limit", pageable.getPageSize())
                .addValue("offset", pageable.getOffset());
        String predicate = " WHERE a.deleted_at IS NULL ";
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
                       a.created_at, a.updated_at, a.rejection_reason
                FROM content.article a
                JOIN identity.user_account u ON u.id = a.author_id
                LEFT JOIN content.article_stat s ON s.article_id = a.id
                """ + predicate + " ORDER BY a.created_at DESC, a.id DESC LIMIT :limit OFFSET :offset ",
                parameters, this::mapItem);
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM content.article a" + predicate,
                parameters, Long.class);
        return new PageImpl<>(items, pageable, total == null ? 0L : total);
    }

    /** 关键词里的 % 和 _ 是用户输入的普通字符，不该当通配符用。 */
    private static String escapeLike(String keyword) {
        return keyword.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    @Override
    public Optional<ReviewTarget> findReviewTarget(long articleId) {
        List<ReviewTarget> rows = jdbc.query("""
                SELECT id, article_type, status, version
                FROM content.article
                WHERE id = :articleId AND deleted_at IS NULL
                """, Map.of("articleId", articleId), (rs, rowNumber) -> new ReviewTarget(
                rs.getLong("id"), ArticleType.valueOf(rs.getString("article_type")),
                ArticleStatus.valueOf(rs.getString("status")), rs.getLong("version")
        ));
        return rows.stream().findFirst();
    }

    @Override
    public Optional<ContentAdministrationView.ReviewDetail> findReviewDetail(long articleId) {
        List<ReviewBase> rows = jdbc.query("""
                SELECT a.id, a.author_id, u.username, u.nickname, a.title, a.summary, a.body_html,
                       a.cover_asset_id,
                       a.article_type, a.status, a.visibility, a.content_rating, a.version,
                       a.created_at, a.updated_at, a.rejection_reason,
                       (SELECT COUNT(*) FROM content.article x WHERE x.author_id=a.author_id AND x.deleted_at IS NULL) submission_count,
                       (SELECT COUNT(*) FROM content.article x WHERE x.author_id=a.author_id AND x.status='REJECTED' AND x.deleted_at IS NULL) rejected_count
                FROM content.article a JOIN identity.user_account u ON u.id=a.author_id
                WHERE a.id=:articleId AND a.deleted_at IS NULL
                """, Map.of("articleId", articleId), (rs, n) -> new ReviewBase(
                rs.getLong("id"), rs.getLong("author_id"), rs.getString("username"), rs.getString("nickname"),
                rs.getLong("submission_count"), rs.getLong("rejected_count"), rs.getString("title"),
                rs.getString("summary"), rs.getString("body_html"), ArticleType.valueOf(rs.getString("article_type")),
                ArticleStatus.valueOf(rs.getString("status")), rs.getString("visibility"), rs.getString("content_rating"),
                rs.getLong("version"), instant(rs, "created_at"), instant(rs, "updated_at"),
                rs.getString("rejection_reason"), nullableLong(rs, "cover_asset_id")));
        if (rows.isEmpty()) return Optional.empty();
        ReviewBase b = rows.getFirst();
        List<String> tags = jdbc.query("""
                SELECT t.name FROM content.article_tag at
                JOIN content.tag t ON t.id=at.tag_id
                WHERE at.article_id=:articleId ORDER BY at.position,t.id
                """, Map.of("articleId", articleId), (rs, n) -> rs.getString("name"));
        // 原本是 11 路 UNION ALL 逐表枚举资产引用（实测规划 36ms / 执行 0.5ms），
        // 且与鉴权、替换校验、替换执行三处各写了一份不同形态的同一份枚举。
        // 现在统一读 content.article_media 注册表（V34 引入，由来源表触发器维护）：
        // 按 (article_id, role, position) 走 idx_article_media_article_role，
        // 再按主键回捞 media_asset，无需排序步骤。
        //
        // 与旧 UNION 的两处口径差异，都是刻意的：
        //   1. 封面只出现一次。旧写法把 article.cover_asset_id 和 article_asset 里
        //      那 931 行 COVER 残留都列出来，同一个封面在审核清单里显示两遍。
        //      V34 已删掉残留行，封面的唯一权威是 article.cover_asset_id。
        //   2. 排序补上 position。旧写法按 role, asset_id 排，于是 101 张图的图集
        //      在审核界面是按资产 id 乱序的；注册表带了作者声明的 position。
        List<ContentAdministrationView.MediaItem> media = jdbc.query("""
                SELECT m.id, media.role, m.original_filename, m.media_kind, m.mime_type, m.byte_size,
                       m.sha256, m.status, m.duration_ms, media.caption, TRUE AS editable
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
                       e.reason_code,e.reason,e.internal_note,e.created_at
                FROM content.article_review_event e LEFT JOIN identity.user_account u ON u.id=e.reviewer_id
                WHERE e.article_id=:articleId ORDER BY e.created_at DESC,e.id DESC
                """, Map.of("articleId", articleId), (rs, n) -> new ContentAdministrationView.ReviewEvent(
                rs.getLong("id"), rs.getLong("reviewer_id"), rs.getString("reviewer_name"), rs.getString("action"),
                rs.getString("from_status"), rs.getString("to_status"), rs.getString("reason_code"), rs.getString("reason"),
                rs.getString("internal_note"), instant(rs, "created_at")));
        return Optional.of(new ContentAdministrationView.ReviewDetail(b.id,b.authorId,b.username,b.nickname,b.submissions,b.rejected,
                b.title,b.summary,b.bodyHtml,b.type,b.status,b.visibility,b.rating,b.version,b.createdAt,b.updatedAt,b.rejectionReason,
                b.coverAssetId, mediaUrl(b.coverAssetId), tags, media,history,List.of()));
    }

    @Override
    public boolean isUsableReviewCover(long articleId, long assetId, long reviewerId) {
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

    /**
     * 替换是否成立：被替换的资产必须真的被这篇文章引用着，新资产必须属于作者或当前审核员、
     * 已就绪、且媒体类型与旧资产一致（不允许拿一张图换掉一个视频）。
     *
     * <p>「是否被引用」原本是 8 路 OR EXISTS 逐表试探，现在收敛成注册表上的一次
     * {@code (article_id, asset_id)} 主键前缀查找。</p>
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
                      )
                )
                """, Map.of("articleId", articleId, "oldAssetId", oldAssetId,
                "newAssetId", newAssetId, "reviewerId", reviewerId), Boolean.class);
        return Boolean.TRUE.equals(compatible);
    }

    @Override
    public int updateReviewRevision(long articleId, String title, String summary, String sanitizedBodyHtml,
                                    Long coverAssetId, long expectedVersion) {
        return jdbc.update("""
                UPDATE content.article
                SET title=:title, summary=:summary, body_html=:bodyHtml, cover_asset_id=:coverAssetId,
                    updated_at=CURRENT_TIMESTAMP, version=version+1
                WHERE id=:articleId AND deleted_at IS NULL AND status IN ('IN_REVIEW','PUBLISHED')
                  AND version=:expectedVersion
                """, new MapSqlParameterSource().addValue("articleId", articleId).addValue("title", title)
                .addValue("summary", summary).addValue("bodyHtml", sanitizedBodyHtml)
                .addValue("coverAssetId", coverAssetId).addValue("expectedVersion", expectedVersion));
    }

    @Override
    public void replaceReviewTags(long articleId, List<String> tags) {
        jdbc.update("DELETE FROM content.article_tag WHERE article_id=:articleId", Map.of("articleId", articleId));
        for (int position = 0; position < tags.size(); position++) {
            String name = tags.get(position);
            Long tagId = jdbc.queryForObject("""
                    INSERT INTO content.tag(name,normalized_name) VALUES(:name,:normalized)
                    ON CONFLICT(normalized_name) DO UPDATE SET name=EXCLUDED.name RETURNING id
                    """, Map.of("name", name, "normalized", name.toLowerCase(java.util.Locale.ROOT)), Long.class);
            jdbc.update("INSERT INTO content.article_tag(article_id,tag_id,position) VALUES(:articleId,:tagId,:position)",
                    Map.of("articleId", articleId, "tagId", tagId, "position", position));
        }
    }

    @Override
    public void replaceReviewAttachments(long articleId, List<ReviewAttachment> attachments) {
        jdbc.update("DELETE FROM content.article_asset WHERE article_id=:articleId AND asset_role IN ('ATTACHMENT','SOURCE','DOWNLOAD','PROMOTION')",
                Map.of("articleId", articleId));
        Map<String,Integer> positions = new HashMap<>();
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

    /**
     * 审核修订里的媒体替换：把这篇文章对 {@code oldAssetId} 的**每一处**引用改指到 {@code newAssetId}。
     *
     * <p>原本是对 10 张表各发一条盲目 UPDATE——一篇文学作品的一次封面替换也照跑 10 条，
     * 其中 9 条必然 0 行；而新增内容类型时要记得往这串 UPDATE 里补一条，漏了不报错，
     * 只是静默替换不全。</p>
     *
     * <p>现在先从注册表查出这个资产在这篇文章里的**实际**引用（通常 1 条），
     * 再按 {@code source_kind} + {@code role} 定向更新那一行。覆盖性由
     * {@link MediaSourceKind#updateStatement} 里不带 default 分支的 switch 在编译期保证。</p>
     *
     * <p>同一资产被多处引用（实测有 62 对同时是 article 封面与 episode 海报）时会更新全部引用，
     * 与旧行为一致。一处都没引用时静默无操作——调用方
     * {@code ContentAdministrationService} 已先用
     * {@link #isCompatibleReviewReplacement} 校验过，且它之前执行的
     * {@code replaceReviewAttachments} 可能刚把某条附件引用删掉。</p>
     *
     * <p>注册表由触发器在同一事务内维护，所以这里读到的一定是本次修订前面几步之后的最新状态
     * （附件重建会换掉 {@code article_asset.id}，读注册表正好拿到新的行号）。</p>
     */
    @Override
    public void replaceReviewAsset(long articleId, long oldAssetId, long newAssetId) {
        List<AssetReference> references = jdbc.query("""
                SELECT source_kind, source_id, role
                FROM content.article_media
                WHERE article_id = :articleId AND asset_id = :oldAssetId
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
            case LITERATURE, GALLERY, GAME -> "SELECT TRUE";
        };
        Boolean result = jdbc.queryForObject(sql, Map.of("articleId", articleId), Boolean.class);
        return Boolean.TRUE.equals(result);
    }

    @Override
    public int updateReview(long articleId, ArticleStatus status, String reason, long reviewerId, long expectedVersion) {
        return jdbc.update("""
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
    }

    @Override
    public void appendReviewEvent(long articleId, long reviewerId, String action, ArticleStatus fromStatus,
                                  ArticleStatus toStatus, String reasonCode, String reason, String internalNote) {
        jdbc.update("""
                INSERT INTO content.article_review_event(article_id,reviewer_id,action,from_status,to_status,reason_code,reason,internal_note)
                VALUES(:articleId,:reviewerId,:action,:fromStatus,:toStatus,:reasonCode,:reason,:internalNote)
                """, new MapSqlParameterSource().addValue("articleId",articleId).addValue("reviewerId",reviewerId)
                .addValue("action",action).addValue("fromStatus",fromStatus.name()).addValue("toStatus",toStatus.name())
                .addValue("reasonCode",reasonCode).addValue("reason",reason).addValue("internalNote",internalNote));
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
                rs.getLong("view_count"), rs.getLong("like_count"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                rs.getObject("updated_at", OffsetDateTime.class).toInstant(), rs.getString("rejection_reason")
        );
    }

    private static java.time.Instant instant(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, OffsetDateTime.class).toInstant();
    }
    private static Long nullableLong(ResultSet rs, String column) throws SQLException {
        return (Long) rs.getObject(column);
    }
    private static String mediaUrl(Long assetId) {
        return assetId == null ? null : "/api/content/media-assets/" + assetId + "/content";
    }
    private record ReviewBase(long id,long authorId,String username,String nickname,long submissions,long rejected,
            String title,String summary,String bodyHtml,ArticleType type,ArticleStatus status,String visibility,String rating,
            long version,java.time.Instant createdAt,java.time.Instant updatedAt,String rejectionReason,Long coverAssetId) {}
}
