package com.eypasoft.euframe.content.adapter.out.persistence;

/** Indexed projections cover published content, revisions and URL-backed site images. */
final class MediaAssetUsageSql {
    private MediaAssetUsageSql() { }

    static final String IN_USE = """
            (EXISTS (SELECT 1 FROM content.article_media WHERE asset_id = asset.id)
             OR EXISTS (SELECT 1 FROM content.article_revision_media WHERE asset_id = asset.id)
             OR EXISTS (SELECT 1 FROM content.site_media_reference WHERE asset_id = asset.id)
             OR EXISTS (SELECT 1 FROM commerce.product_description_image WHERE asset_id = asset.id)
             OR EXISTS (SELECT 1 FROM commerce.product_media_asset WHERE asset_id = asset.id)
             OR EXISTS (SELECT 1 FROM commerce.after_sale_event_evidence WHERE media_asset_id = asset.id)
             OR EXISTS (SELECT 1 FROM message.chat_message WHERE media_asset_id = asset.id AND recalled_at IS NULL)
             OR EXISTS (SELECT 1 FROM content.document_image WHERE asset_id = asset.id))
            """;
}
