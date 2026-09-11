-- 资产引用注册表：把「这个媒体属于哪篇文章」收敛到一处。
--
-- ============================================================================
-- 问题
-- ============================================================================
-- 这个事实此前散落在 8 张表的 12 个列里，其中两处还要 2 跳才能回到 article：
--
--     article.cover_asset_id
--     article_asset.asset_id
--     video_episode.video_asset_id / poster_asset_id
--     video_subtitle.asset_id            → 经 video_episode 才能拿到 article_id
--     music_track.audio_asset_id / cover_asset_id
--     music_lyrics.source_asset_id       → 经 music_track 才能拿到 article_id
--     gallery_image.image_asset_id / thumbnail_asset_id
--     game_package.asset_id
--
-- 于是同一套枚举在代码里以 4 种不同写法重复了 4 遍：
--     JdbcMediaAssetAccessReader.isAttachedToPublishedReadableArticle   8 路 UNION（鉴权）
--     JdbcContentAdministrationAdapter.findReviewDetail                 11 路 UNION（审核清单）
--     JdbcContentAdministrationAdapter.isCompatibleReviewReplacement    8 路 OR EXISTS
--     JdbcContentAdministrationAdapter.replaceReviewAsset               10 条串行 UPDATE
--
-- 实测代价（规划耗时是执行耗时的 50–100 倍，且随 schema 复杂度而非数据量变化）：
--     鉴权     规划 28–34ms / 执行 0.6ms   —— 每个媒体字节都走，图集页平均 30 张图
--     审核清单 规划 36ms    / 执行 0.5ms
--
-- 更要紧的是可维护性与安全：加一个内容类型要同时改 4 处、4 种写法，
-- 漏改鉴权那处就会让私有媒体泄露或公开媒体 403。没有任何约束能跨 8 张表守住这件事。
--
-- ============================================================================
-- 方案：投影表 + 触发器维护
-- ============================================================================
-- 业务数据仍然留在类型化的列里（video_episode.video_asset_id 就是"这一集的视频文件"，
-- 那是它天然的位置）；本表是**跨领域查询的权威入口**：鉴权、垃圾回收、管理端清单。
--
-- 为什么不让子表反过来指向本表（最初设想的方案）：
--   1. video_subtitle / music_lyrics 没有 article_id，要做复合外键得先反规范化
--   2. 存在合法的同资产多角色（62 对同时是 article.cover 与 episode.poster），
--      主键必须含 role，而 3 列主键无法被 2 列外键引用
--   3. 会给每次类型化读取多加一个 join，读路径变慢
--   4. 投影表对现有 reader/writer 零改动，对已有真实数据的回归风险最低
--
-- 失败方向是安全的：漏建触发器 → 资产不在注册表 → 鉴权返回 false → 403。
-- 功能明显不可用、开发期就会暴露，**不会泄露**。
-- 另有常驻集成测试以「旧的 8 路 UNION」为 oracle 全量重算并 diff，守住触发器 bug。


-- ============================================================================
-- 1) 注册表
-- ============================================================================
CREATE TABLE content.article_media (
    article_id  bigint NOT NULL,
    asset_id    bigint NOT NULL,
    -- 语义角色，决定管理端怎么展示、以及替换时改哪一列
    role        character varying(24) NOT NULL,
    -- 来源表 + 来源行：让「替换某个资产」能定向更新那一行，而不是对 10 张表各来一条 UPDATE
    source_kind character varying(24) NOT NULL,
    -- 0 是哨兵值，表示来源不是子表行（目前只有 article.cover_asset_id 这一种）。
    -- 用 NOT NULL DEFAULT 0 而不是可空列，是因为 PostgreSQL 的 PRIMARY KEY
    -- 不接受 COALESCE(...) 这类表达式，可空列会让主键失去去重能力。
    source_id   bigint NOT NULL DEFAULT 0,
    position    integer NOT NULL DEFAULT 0,
    -- 展示用摘要（分集标题 / 字幕语言 / 平台名…），口径与原审核清单 UNION 保持一致
    caption     character varying(500),
    CONSTRAINT pk_article_media PRIMARY KEY (article_id, asset_id, role, source_kind, source_id),
    CONSTRAINT fk_article_media_article FOREIGN KEY (article_id)
        REFERENCES content.article(id) ON DELETE CASCADE,
    -- CASCADE 而不是 RESTRICT：本表是投影，不该自带一套来源表没有的完整性策略。
    -- 各来源列的删除策略本来是有区别的、也是刻意的：
    --     video_episode.video_asset_id / article_asset.asset_id / gallery_image.image_asset_id …  RESTRICT（正片不能凭空消失）
    --     video_episode.poster_asset_id / music_track.cover_asset_id / gallery_image.thumbnail_asset_id  SET NULL（可选装饰，没了就没了）
    -- 如果这里写 RESTRICT，删一个只当过海报的资产就会被本表挡下——
    -- 而这在 V34 之前是允许的（实测已验证这条回归确实存在）。
    -- 写 CASCADE 之后结果完全由来源表的策略决定：被 RESTRICT 挡住时整条语句回滚、
    -- 报错也直接指向真正的那个约束；SET NULL 时投影行随之删除，与触发器重建的结果一致。
    CONSTRAINT fk_article_media_asset FOREIGN KEY (asset_id)
        REFERENCES content.media_asset(id) ON DELETE CASCADE,
    CONSTRAINT ck_article_media_role CHECK (role IN (
        'COVER',
        'ATTACHMENT', 'SOURCE', 'DOWNLOAD', 'PROMOTION',
        'VIDEO', 'POSTER', 'SUBTITLE',
        'AUDIO', 'TRACK_COVER', 'LYRICS',
        'GALLERY_IMAGE', 'GALLERY_THUMBNAIL',
        'GAME_PACKAGE'
    )),
    CONSTRAINT ck_article_media_source_kind CHECK (source_kind IN (
        'ARTICLE_COVER', 'ARTICLE_ASSET',
        'VIDEO_EPISODE', 'VIDEO_SUBTITLE',
        'MUSIC_TRACK', 'MUSIC_LYRICS',
        'GALLERY_IMAGE', 'GAME_PACKAGE'
    )),
    CONSTRAINT ck_article_media_position CHECK (position >= 0),
    CONSTRAINT ck_article_media_source_id CHECK (source_id >= 0)
);

-- 鉴权与垃圾回收的入口：按 asset_id 反查它被哪些文章引用。
CREATE INDEX idx_article_media_asset ON content.article_media (asset_id);
-- 管理端按文章列清单。
CREATE INDEX idx_article_media_article_role ON content.article_media (article_id, role, position, asset_id);
-- 替换资产时按来源定向更新。
CREATE INDEX idx_article_media_source ON content.article_media (source_kind, source_id);

COMMENT ON TABLE content.article_media IS
    '资产引用注册表：「哪个媒体被哪篇文章以什么角色引用」的唯一权威入口。'
    '由各来源表上的 content.sync_media_* 触发器自动维护，**不要**在应用代码里直接写本表。'
    '新增内容类型时必须同时加一个 sync_media_* 触发器，否则该类型的媒体会被鉴权判为不可访问。';
COMMENT ON COLUMN content.article_media.source_kind IS
    '来源表标识。与 role 一起唯一确定"资产存在哪张表的哪一列"，供 replaceReviewAsset 定向更新。';
COMMENT ON COLUMN content.article_media.source_id IS
    '来源行主键；0 表示来源不是子表行（article.cover_asset_id）。';


-- ============================================================================
-- 2) 清理 article_asset 的 COVER 残留
-- ============================================================================
-- 931 行 asset_role='COVER'，与 article.cover_asset_id **逐行完全一致**
-- （both_and_equal=931、both_but_differ=0、only_column=0、only_join_table=0）。
--
-- 而应用层从来不写这个角色：ContentAdministrationService 的附件白名单是
-- Set.of("ATTACHMENT","SOURCE","DOWNLOAD","PROMOTION")，明确不含 COVER；
-- replaceReviewAttachments 的 DELETE 也只清那四个角色。
-- 也就是说这 931 行是纯迁移残留，写进来之后再没人管过，
-- 唯一效果是让审核清单把封面显示两遍。
--
-- 封面的唯一权威是 content.article.cover_asset_id。
CREATE TABLE content._article_asset_backup_v34 AS
    SELECT * FROM content.article_asset;
COMMENT ON TABLE content._article_asset_backup_v34 IS
    'V34 清理 article_asset 前的完整快照。验证无误后可由后续迁移删除。';

DELETE FROM content.article_asset WHERE asset_role = 'COVER';

-- 把数据库约束与应用层已有的白名单对齐，防止 COVER 再被写回来。
ALTER TABLE content.article_asset DROP CONSTRAINT IF EXISTS ck_article_asset_role;
ALTER TABLE content.article_asset ADD CONSTRAINT ck_article_asset_role
    CHECK (asset_role IN ('ATTACHMENT', 'PROMOTION', 'SOURCE', 'DOWNLOAD'));

COMMENT ON TABLE content.article_asset IS
    '文章的附加文件（额外下载、源文件、宣传图）。封面不在这里——那是 article.cover_asset_id。'
    '注意：其中约 726 行 ATTACHMENT 与 845 行 SOURCE 的 (article_id, asset_id) 同时出现在'
    '类型化子表里（迁移时双写所致）。是否去重需要业务判断，V34 没有动它们，'
    '因为「同一文件既是分集视频又作为附件提供下载」也可能是有意的。';


-- ============================================================================
-- 3) 触发器：从各来源表同步到注册表
-- ============================================================================
-- 每个函数都是「先按来源删掉自己那几行，再按当前行状态重新插入」，
-- 这样 INSERT / UPDATE / DELETE 三种情况共用一套逻辑，也天然幂等。
-- 全部是 AFTER ... FOR EACH ROW 且 RETURN NULL（AFTER 触发器的返回值被忽略）。

-- 3.1 article.cover_asset_id
CREATE FUNCTION content.sync_media_article_cover() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    DELETE FROM content.article_media
    WHERE source_kind = 'ARTICLE_COVER' AND article_id = NEW.id;

    IF NEW.cover_asset_id IS NOT NULL THEN
        INSERT INTO content.article_media (article_id, asset_id, role, source_kind, source_id)
        VALUES (NEW.id, NEW.cover_asset_id, 'COVER', 'ARTICLE_COVER', 0);
    END IF;
    RETURN NULL;
END;
$$;

-- DELETE 不需要触发器：article_media.article_id 的外键是 ON DELETE CASCADE。
-- 用 UPDATE OF cover_asset_id 而非裸 UPDATE：改这一列必然要把它写进 SET 子句，
-- 所以不会漏，同时避免每次无关的文章更新都跑一遍。
CREATE TRIGGER trg_sync_media_article_cover
    AFTER INSERT OR UPDATE OF cover_asset_id ON content.article
    FOR EACH ROW EXECUTE FUNCTION content.sync_media_article_cover();

-- 3.2 article_asset
CREATE FUNCTION content.sync_media_article_asset() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP <> 'INSERT' THEN
        DELETE FROM content.article_media
        WHERE source_kind = 'ARTICLE_ASSET' AND source_id = OLD.id;
    END IF;
    IF TG_OP <> 'DELETE' THEN
        INSERT INTO content.article_media (
            article_id, asset_id, role, source_kind, source_id, position, caption
        ) VALUES (
            NEW.article_id, NEW.asset_id, NEW.asset_role, 'ARTICLE_ASSET', NEW.id,
            NEW.position, NEW.caption
        );
    END IF;
    RETURN NULL;
END;
$$;

CREATE TRIGGER trg_sync_media_article_asset
    AFTER INSERT OR UPDATE OR DELETE ON content.article_asset
    FOR EACH ROW EXECUTE FUNCTION content.sync_media_article_asset();

-- 3.3 video_episode（一行贡献 VIDEO 与可选的 POSTER 两个角色）
CREATE FUNCTION content.sync_media_video_episode() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP <> 'INSERT' THEN
        DELETE FROM content.article_media
        WHERE source_kind = 'VIDEO_EPISODE' AND source_id = OLD.id;
    END IF;
    IF TG_OP <> 'DELETE' THEN
        INSERT INTO content.article_media (
            article_id, asset_id, role, source_kind, source_id, position, caption
        ) VALUES (
            NEW.article_id, NEW.video_asset_id, 'VIDEO', 'VIDEO_EPISODE', NEW.id,
            NEW.position, NEW.title
        );
        IF NEW.poster_asset_id IS NOT NULL THEN
            INSERT INTO content.article_media (
                article_id, asset_id, role, source_kind, source_id, position, caption
            ) VALUES (
                NEW.article_id, NEW.poster_asset_id, 'POSTER', 'VIDEO_EPISODE', NEW.id,
                NEW.position, NEW.title
            );
        END IF;
    END IF;
    RETURN NULL;
END;
$$;

CREATE TRIGGER trg_sync_media_video_episode
    AFTER INSERT OR UPDATE OR DELETE ON content.video_episode
    FOR EACH ROW EXECUTE FUNCTION content.sync_media_video_episode();

-- 3.4 video_subtitle（2 跳：经 video_episode 取 article_id）
CREATE FUNCTION content.sync_media_video_subtitle() RETURNS trigger
    LANGUAGE plpgsql AS $$
DECLARE
    owning_article bigint;
BEGIN
    IF TG_OP <> 'INSERT' THEN
        DELETE FROM content.article_media
        WHERE source_kind = 'VIDEO_SUBTITLE' AND source_id = OLD.id;
    END IF;
    IF TG_OP <> 'DELETE' THEN
        SELECT e.article_id INTO owning_article
        FROM content.video_episode e WHERE e.id = NEW.episode_id;
        INSERT INTO content.article_media (
            article_id, asset_id, role, source_kind, source_id, position, caption
        ) VALUES (
            owning_article, NEW.asset_id, 'SUBTITLE', 'VIDEO_SUBTITLE', NEW.id,
            NEW.position, NEW.label
        );
    END IF;
    RETURN NULL;
END;
$$;

CREATE TRIGGER trg_sync_media_video_subtitle
    AFTER INSERT OR UPDATE OR DELETE ON content.video_subtitle
    FOR EACH ROW EXECUTE FUNCTION content.sync_media_video_subtitle();

-- 3.5 music_track（一行贡献 AUDIO 与可选的 TRACK_COVER）
CREATE FUNCTION content.sync_media_music_track() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP <> 'INSERT' THEN
        DELETE FROM content.article_media
        WHERE source_kind = 'MUSIC_TRACK' AND source_id = OLD.id;
    END IF;
    IF TG_OP <> 'DELETE' THEN
        INSERT INTO content.article_media (
            article_id, asset_id, role, source_kind, source_id, position, caption
        ) VALUES (
            NEW.article_id, NEW.audio_asset_id, 'AUDIO', 'MUSIC_TRACK', NEW.id,
            NEW.position, NEW.title
        );
        IF NEW.cover_asset_id IS NOT NULL THEN
            INSERT INTO content.article_media (
                article_id, asset_id, role, source_kind, source_id, position, caption
            ) VALUES (
                NEW.article_id, NEW.cover_asset_id, 'TRACK_COVER', 'MUSIC_TRACK', NEW.id,
                NEW.position, NEW.title
            );
        END IF;
    END IF;
    RETURN NULL;
END;
$$;

CREATE TRIGGER trg_sync_media_music_track
    AFTER INSERT OR UPDATE OR DELETE ON content.music_track
    FOR EACH ROW EXECUTE FUNCTION content.sync_media_music_track();

-- 3.6 music_lyrics（2 跳：经 music_track 取 article_id；source_asset_id 可空）
CREATE FUNCTION content.sync_media_music_lyrics() RETURNS trigger
    LANGUAGE plpgsql AS $$
DECLARE
    owning_article bigint;
BEGIN
    IF TG_OP <> 'INSERT' THEN
        DELETE FROM content.article_media
        WHERE source_kind = 'MUSIC_LYRICS' AND source_id = OLD.id;
    END IF;
    IF TG_OP <> 'DELETE' AND NEW.source_asset_id IS NOT NULL THEN
        SELECT t.article_id INTO owning_article
        FROM content.music_track t WHERE t.id = NEW.track_id;
        INSERT INTO content.article_media (
            article_id, asset_id, role, source_kind, source_id, caption
        ) VALUES (
            owning_article, NEW.source_asset_id, 'LYRICS', 'MUSIC_LYRICS', NEW.id,
            NEW.language_tag
        );
    END IF;
    RETURN NULL;
END;
$$;

CREATE TRIGGER trg_sync_media_music_lyrics
    AFTER INSERT OR UPDATE OR DELETE ON content.music_lyrics
    FOR EACH ROW EXECUTE FUNCTION content.sync_media_music_lyrics();

-- 3.7 gallery_image（一行贡献 GALLERY_IMAGE 与可选的 GALLERY_THUMBNAIL）
CREATE FUNCTION content.sync_media_gallery_image() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP <> 'INSERT' THEN
        DELETE FROM content.article_media
        WHERE source_kind = 'GALLERY_IMAGE' AND source_id = OLD.id;
    END IF;
    IF TG_OP <> 'DELETE' THEN
        INSERT INTO content.article_media (
            article_id, asset_id, role, source_kind, source_id, position, caption
        ) VALUES (
            NEW.article_id, NEW.image_asset_id, 'GALLERY_IMAGE', 'GALLERY_IMAGE', NEW.id,
            NEW.position, NEW.title
        );
        IF NEW.thumbnail_asset_id IS NOT NULL THEN
            INSERT INTO content.article_media (
                article_id, asset_id, role, source_kind, source_id, position, caption
            ) VALUES (
                NEW.article_id, NEW.thumbnail_asset_id, 'GALLERY_THUMBNAIL', 'GALLERY_IMAGE', NEW.id,
                NEW.position, NEW.title
            );
        END IF;
    END IF;
    RETURN NULL;
END;
$$;

CREATE TRIGGER trg_sync_media_gallery_image
    AFTER INSERT OR UPDATE OR DELETE ON content.gallery_image
    FOR EACH ROW EXECUTE FUNCTION content.sync_media_gallery_image();

-- 3.8 game_package
CREATE FUNCTION content.sync_media_game_package() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP <> 'INSERT' THEN
        DELETE FROM content.article_media
        WHERE source_kind = 'GAME_PACKAGE' AND source_id = OLD.id;
    END IF;
    IF TG_OP <> 'DELETE' THEN
        INSERT INTO content.article_media (
            article_id, asset_id, role, source_kind, source_id, position, caption
        ) VALUES (
            NEW.article_id, NEW.asset_id, 'GAME_PACKAGE', 'GAME_PACKAGE', NEW.id,
            NEW.position, NEW.platform
        );
    END IF;
    RETURN NULL;
END;
$$;

CREATE TRIGGER trg_sync_media_game_package
    AFTER INSERT OR UPDATE OR DELETE ON content.game_package
    FOR EACH ROW EXECUTE FUNCTION content.sync_media_game_package();


-- ============================================================================
-- 4) 全量回填
-- ============================================================================
-- 口径与上面的触发器逐一对应；caption 沿用原审核清单 UNION 的取值，
-- 保证管理端展示不变。
INSERT INTO content.article_media (article_id, asset_id, role, source_kind, source_id, position, caption)
SELECT id, cover_asset_id, 'COVER', 'ARTICLE_COVER', 0, 0, NULL
FROM content.article WHERE cover_asset_id IS NOT NULL

UNION ALL
SELECT article_id, asset_id, asset_role, 'ARTICLE_ASSET', id, position, caption
FROM content.article_asset

UNION ALL
SELECT article_id, video_asset_id, 'VIDEO', 'VIDEO_EPISODE', id, position, title
FROM content.video_episode

UNION ALL
SELECT article_id, poster_asset_id, 'POSTER', 'VIDEO_EPISODE', id, position, title
FROM content.video_episode WHERE poster_asset_id IS NOT NULL

UNION ALL
SELECT e.article_id, s.asset_id, 'SUBTITLE', 'VIDEO_SUBTITLE', s.id, s.position, s.label
FROM content.video_subtitle s JOIN content.video_episode e ON e.id = s.episode_id

UNION ALL
SELECT article_id, audio_asset_id, 'AUDIO', 'MUSIC_TRACK', id, position, title
FROM content.music_track

UNION ALL
SELECT article_id, cover_asset_id, 'TRACK_COVER', 'MUSIC_TRACK', id, position, title
FROM content.music_track WHERE cover_asset_id IS NOT NULL

UNION ALL
SELECT t.article_id, l.source_asset_id, 'LYRICS', 'MUSIC_LYRICS', l.id, 0, l.language_tag
FROM content.music_lyrics l JOIN content.music_track t ON t.id = l.track_id
WHERE l.source_asset_id IS NOT NULL

UNION ALL
SELECT article_id, image_asset_id, 'GALLERY_IMAGE', 'GALLERY_IMAGE', id, position, title
FROM content.gallery_image

UNION ALL
SELECT article_id, thumbnail_asset_id, 'GALLERY_THUMBNAIL', 'GALLERY_IMAGE', id, position, title
FROM content.gallery_image WHERE thumbnail_asset_id IS NOT NULL

UNION ALL
SELECT article_id, asset_id, 'GAME_PACKAGE', 'GAME_PACKAGE', id, position, platform
FROM content.game_package;
