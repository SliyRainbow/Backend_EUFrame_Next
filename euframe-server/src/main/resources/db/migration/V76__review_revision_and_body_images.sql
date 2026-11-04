-- ============================================================================
-- V76：审核员修订的审计动作 + 正文插图登记
-- ============================================================================

-- 1) 审核员修订（POST /api/admin/content/{id}/revision）落审计时写 action = 'REVISE'，
--    但 V11 的约束只放行 APPROVE / REJECT：修订事务每次都在最后一步回滚，功能从未真正可用。
--    只是放宽约束，已有行（只可能是 APPROVE / REJECT）不受影响。
ALTER TABLE content.article_review_event DROP CONSTRAINT ck_article_review_event_action;
ALTER TABLE content.article_review_event ADD CONSTRAINT ck_article_review_event_action
    CHECK (action IN ('APPROVE', 'REJECT', 'REVISE'));

-- 2) 正文插图：作者在正文里插入的本站图片（<img src="/api/content/media-assets/{id}/content">）。
--    媒体鉴权只认 article_media 注册表，不登记的插图读者访问会被拒。
--    登记沿用 article_asset → sync_media_article_asset 触发器 → article_media 这条既有链路，只新增一个角色；
--    BODY_IMAGE 行是正文的派生物，由作者保存与审核员修订按正文整组重建，不能在审核附件里增删。
ALTER TABLE content.article_asset DROP CONSTRAINT ck_article_asset_role;
ALTER TABLE content.article_asset ADD CONSTRAINT ck_article_asset_role
    CHECK (asset_role IN ('ATTACHMENT', 'PROMOTION', 'SOURCE', 'DOWNLOAD', 'BODY_IMAGE'));

ALTER TABLE content.article_media DROP CONSTRAINT ck_article_media_role;
ALTER TABLE content.article_media ADD CONSTRAINT ck_article_media_role CHECK (role IN (
    'COVER',
    'ATTACHMENT', 'SOURCE', 'DOWNLOAD', 'PROMOTION', 'BODY_IMAGE',
    'VIDEO', 'POSTER', 'SUBTITLE',
    'AUDIO', 'TRACK_COVER', 'LYRICS',
    'GALLERY_IMAGE', 'GALLERY_THUMBNAIL',
    'GAME_PACKAGE'
));

COMMENT ON COLUMN content.article_asset.asset_role IS
    'ATTACHMENT/PROMOTION/SOURCE/DOWNLOAD：审核附件，可由审核员增删；'
    'BODY_IMAGE：正文里的本站插图，按正文自动重建。';
