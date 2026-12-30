package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.application.port.out.MediaAssetVisibilityPort;
import com.eypasoft.euframe.content.api.model.ContentRating;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Map;

/**
 * Reads asset references through the indexed article_media registry and applies publication/rating rules.
 * Ordinary bodies never leave the database; only works containing hidden blocks supply HTML for the
 * application policy. All occurrences within a work are considered together so a playback reference
 * cannot accidentally grant the separate download restricted in its body.
 */
@Repository
public class JdbcMediaAssetVisibilityReader implements MediaAssetVisibilityPort {

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcMediaAssetVisibilityReader(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public java.util.List<Reference> readableReferences(long assetId, ContentRating viewerRating) {
        return readableReferences(assetId, viewerRating, null);
    }

    @Override
    public java.util.List<Reference> readableReferences(long assetId, ContentRating viewerRating, Long viewerId) {
        if (assetId <= 0) return java.util.List.of();
        ContentRating effective = viewerRating == null ? ContentRating.GENERAL : viewerRating;
        long authenticatedViewerId = viewerId == null || viewerId <= 0 ? 0L : viewerId;
        return jdbc.query("""
                WITH public_match AS MATERIALIZED (
                    SELECT 0::bigint AS article_id, 0::bigint AS author_id, true AS inline_public,
                           NULL::text AS body_html, false AS viewer_scoped
                    WHERE EXISTS (
                        SELECT 1 FROM content.media_asset asset
                        WHERE asset.id = :assetId AND asset.publicly_readable
                    )
                    OR EXISTS (
                        SELECT 1 FROM content.site_media_reference ref
                        JOIN content.media_asset asset ON asset.id = ref.asset_id
                        WHERE ref.source_kind = 'system.configuration'
                          AND ref.asset_id = :assetId
                          AND asset.status = 'READY'
                          AND asset.media_kind = 'IMAGE'
                    )
                    OR EXISTS (
                        SELECT 1 FROM content.document_image i
                        JOIN content.document d ON d.id = i.document_id
                        WHERE i.asset_id = :assetId AND d.status = 'PUBLISHED'
                    )
                    OR EXISTS (
                        SELECT 1 FROM commerce.product_description_image image
                        JOIN commerce.product product ON product.id = image.product_id
                        JOIN commerce.merchant merchant ON merchant.id = product.merchant_id
                        WHERE image.asset_id = :assetId AND product.status = 'LISTED'
                          AND merchant.status = 'ACTIVE'
                    )
                    OR EXISTS (
                        SELECT 1 FROM commerce.product_media_asset image
                        JOIN commerce.product product ON product.id = image.product_id
                        JOIN commerce.merchant merchant ON merchant.id = product.merchant_id
                        WHERE image.asset_id = :assetId AND product.status = 'LISTED'
                          AND merchant.status = 'ACTIVE'
                    )
                )
                SELECT article_id, author_id, inline_public, body_html, viewer_scoped
                FROM public_match
                UNION ALL
                SELECT 0::bigint, 0::bigint, true, NULL::text, true
                WHERE NOT EXISTS (SELECT 1 FROM public_match)
                  AND :viewerId > 0
                  AND (
                      EXISTS (
                          SELECT 1 FROM content.site_media_reference ref
                          JOIN commerce.order_line line
                              ON ref.source_kind = 'commerce.order_line' AND line.id = ref.source_id::bigint
                          JOIN commerce.shop_order ord ON ord.id = line.order_id
                          LEFT JOIN commerce.merchant merchant ON merchant.id = ord.merchant_id
                          WHERE ref.asset_id = :assetId
                            AND (ord.buyer_user_id = :viewerId OR merchant.owner_user_id = :viewerId)
                      )
                      OR EXISTS (
                          SELECT 1 FROM commerce.after_sale_event_evidence ev
                          JOIN commerce.after_sale_event evt ON evt.id = ev.event_id
                          JOIN commerce.after_sale sale ON sale.id = evt.after_sale_id
                          JOIN commerce.shop_order ord ON ord.id = sale.order_id
                          LEFT JOIN commerce.merchant merchant ON merchant.id = ord.merchant_id
                          WHERE ev.media_asset_id = :assetId
                            AND (ord.buyer_user_id = :viewerId OR merchant.owner_user_id = :viewerId)
                      )
                      OR EXISTS (
                          SELECT 1 FROM message.chat_message msg
                          WHERE msg.media_asset_id = :assetId
                            AND msg.recalled_at IS NULL
                            AND (msg.sender_id = :viewerId OR msg.receiver_id = :viewerId)
                      )
                  )
                UNION ALL
                SELECT a.id, a.author_id,
                    bool_or(media.source_kind NOT IN ('ARTICLE_ASSET', 'LITERATURE_CHAPTER_IMAGE')
                        OR media.role = 'PROMOTION') AS inline_public,
                    CASE WHEN a.article_type = 'LITERATURE' THEN
                             CASE WHEN a.body_html LIKE '%%data-hide%%' OR EXISTS (
                                 SELECT 1 FROM content.literature_chapter ch
                                 JOIN content.literature_chapter_image cbi ON cbi.chapter_id = ch.id
                                 WHERE ch.article_id = a.id AND cbi.asset_id = :assetId
                                     AND ch.body_html LIKE '%%data-hide%%')
                             THEN concat_ws('', a.body_html, (SELECT string_agg(ch.body_html, '')
                                 FROM content.literature_chapter ch
                                 JOIN content.literature_chapter_image cbi ON cbi.chapter_id = ch.id
                                 WHERE ch.article_id = a.id AND cbi.asset_id = :assetId)) END
                         WHEN a.body_html LIKE '%%data-hide%%' THEN a.body_html END AS body_html,
                    (a.visibility = 'MEMBERS_ONLY') AS viewer_scoped
                FROM content.article_media media
                JOIN content.article a ON a.id = media.article_id
                WHERE NOT EXISTS (SELECT 1 FROM public_match)
                  AND media.asset_id = :assetId AND %s
                  AND media.source_kind <> 'ARTICLE_DOWNLOAD'
                  AND (media.source_kind <> 'ARTICLE_ASSET' OR media.role IN ('BODY_IMAGE', 'PROMOTION') OR NOT EXISTS (
                      SELECT 1 FROM content.article_download d WHERE d.article_id = a.id AND d.asset_id = :assetId)) GROUP BY a.id
                """.formatted(ContentVisibilitySql.READABLE_BY_MEMBER + " AND a.content_rating IN (:viewerRatings)"),
                Map.of("assetId", assetId, "viewerRatings", effective.atMostNames(), "viewerId", authenticatedViewerId),
                (rs, row) -> new Reference(rs.getLong("article_id"), rs.getLong("author_id"),
                        rs.getBoolean("inline_public"), rs.getString("body_html"), rs.getBoolean("viewer_scoped")));
    }
}
