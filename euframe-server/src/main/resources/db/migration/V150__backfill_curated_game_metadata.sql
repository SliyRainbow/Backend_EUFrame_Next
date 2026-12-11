-- 存量游戏作品元数据考证回填与安装包平台归类规范化：
--   1. 依据官方商店接口（Steam、itch.io、GameJolt、GameBanana、GitHub）及作品原始署名，
--      为缺失元数据的存量 GAME 作品补齐 developer（开发者/制作组）、engine（游戏引擎或宿主平台）与 release_date（首发日期）；
--      同时将 3 款已确认具体代际的笼统 'RPG Maker' 记录精确化为对应版本（XP / MV / MZ），并修正 1 处开发者拼写笔误（RaconProbe -> ReconProbe）。
--   2. 为 3 款存在独立发行商主体的游戏作品在 content.article_credit 中补充标准 PUBLISHER 署名记录。
--   3. 依据已上传资源包原始文件名及对应运行环境，将历史迁移遗留为 OTHER 的 81 条 content.game_package 记录
--      归类至准确的目标平台与处理器架构，使作品列表卡片规格栏与详情页平台信息正常展示。
--
-- 幂等与环境隔离约束：
--   - 所有更新均同时校验 article_id、article_type = 'GAME' 与作品标题（安装包同时校验 media_asset.original_filename），
--     确保在空白集成测试库或合成测试夹具下零误匹配、零外键异常；
--   - 仅当目标列为空（或处于已知待升级的旧值）时写入，不覆盖创作者后续手动维护的数据；
--   - 表级触发器 game_article_credit_source 与 content_cache_revision 将在同一事务内自动同步 DEVELOPER 署名并推进缓存版本号；
--   - 执行写入前自动校准因历史显式主键导入而落后于表内最大 ID 的自增序列（仅向前推进，不回退），防止触发器或后续业务写入发生主键冲突。

DO $$
DECLARE
    seq_record record;
    table_max_id bigint;
    current_seq_val bigint;
BEGIN
    FOR seq_record IN
        SELECT c.table_schema,
               c.table_name,
               c.column_name,
               pg_get_serial_sequence(format('%I.%I', c.table_schema, c.table_name), c.column_name) AS seq_name
        FROM information_schema.columns c
        WHERE c.table_schema NOT IN ('pg_catalog', 'information_schema')
          AND pg_get_serial_sequence(format('%I.%I', c.table_schema, c.table_name), c.column_name) IS NOT NULL
    LOOP
        EXECUTE format('SELECT COALESCE(max(%I), 0) FROM %I.%I',
                       seq_record.column_name, seq_record.table_schema, seq_record.table_name)
            INTO table_max_id;
        IF table_max_id > 0 THEN
            SELECT COALESCE(ps.last_value, 0)
            INTO current_seq_val
            FROM pg_sequences ps
            WHERE format('%I.%I', ps.schemaname, ps.sequencename) = seq_record.seq_name
               OR (ps.schemaname || '.' || ps.sequencename) = seq_record.seq_name;
            IF table_max_id > COALESCE(current_seq_val, 0) THEN
                PERFORM setval(seq_record.seq_name, table_max_id, true);
            END IF;
        END IF;
    END LOOP;
END $$;

WITH curated_game_metadata (article_id, expected_title, developer, engine, release_date) AS (
    VALUES
        (963::bigint, '【推荐/26.7.10/生/Win/动作冒险】冬日归途 Ambient Bound（冬日传说2）', NULL, 'Unreal Engine', DATE '2026-07-09'),
        (962::bigint, '【23.10.2/SL/模型生成器】Open Pony（Second Life外链）', NULL, 'Second Life', NULL::date),
        (961::bigint, '【夏促推荐/26.2.21/熟/Win/视觉小说】小马物语：娓尾道来 / 溃不成驹（steam外链）', NULL, 'GameMaker', NULL::date),
        (960::bigint, '基于频段能量峰值检测的谱面生成小游戏', NULL, NULL, DATE '2026-06-30'),
        (950::bigint, '【已弃坑/汉化/类逆转检事/Win&Mac】小马调查员/小马检事 My Little Investigations', NULL, 'C++ / SDL2', DATE '2014-04-09'),
        (917::bigint, '【24.12.24/生/Win/搞笑恐游】DelikesProject两部曲（雾云的冒险&“猩红黎明”）', NULL, 'RPG Maker MZ', NULL::date),
        (915::bigint, '【推荐/25.12.19/生/多端/MMO】小马国传奇 Legends of Equestria', NULL, 'Unity', NULL::date),
        (914::bigint, '【26.1.12/生/Win/3D(VR)模拟器】Besti 9.128 & EQCY 2.3', 'Skunkfrakker', 'Unity', NULL::date),
        (913::bigint, '【23.8.11/生/Flash/动画】Mittsies作品集（7部）', 'Mittsies', 'Adobe Flash', NULL::date),
        (912::bigint, '【16.5.18/生/Flash/城市建造】马托邦 Cloptopia', 'Mittsies', 'Adobe Flash', NULL::date),
        (911::bigint, '【17.6.x/生/Flash/增量&RPG】Highlight三部曲（小马镇青楼1&2、琥珀之夜）', 'Highlight', 'Adobe Flash', NULL::date),
        (910::bigint, '【26.1.31/生/Win/3D(VR)模拟器】枝言翩语 Ramage 2.073', 'Plumage', 'Unity', NULL::date),
        (892::bigint, '【推荐/25.7.23/双端/2D射击】谵妄 D''lirium（steam外链）', NULL, 'GameMaker', DATE '2017-08-25'),
        (889::bigint, '披萨塔新版小马宝莉模组！', NULL, 'GameMaker', DATE '2025-12-29'),
        (874::bigint, '【推荐/25.7.25/双端/联机恐游】伪马派对：合订集 Creepy Ponyvile:Multiverse', NULL, 'Unreal Engine', DATE '2024-03-22'),
        (873::bigint, '萍琪派塔/Pinkie pie Tower', NULL, 'GameMaker', DATE '2025-10-03'),
        (845::bigint, '【英文/win】Ashes of Equestria (小马国余烬) 第六波开发构建一（5.9.1）', NULL, NULL, DATE '2016-02-23'),
        (835::bigint, 'Harmony Eclipsed | 谐律蚀变', NULL, NULL, DATE '2019-08-12'),
        (793::bigint, '【21.12.13/Html5/动画】戳一戳 No Touching & Royal Boop', '4as', 'Haxe / OpenFL', DATE '2021-11-06'),
        (789::bigint, '【22.3.28/生/Win/JRPG】幻影复仇 Phantom''s Revenge', NULL, 'RPG Maker', DATE '2022-03-17'),
        (788::bigint, '【24.12.20/生/三端/视觉小说】疫病般的爱 Pestilential Passion', 'Killerqueen1911', 'Ren''Py', DATE '2024-12-20'),
        (783::bigint, '【25.7.6/双端/烹饪】落日冰沙 Sunset Smoothies', NULL, NULL, DATE '2025-07-06'),
        (780::bigint, '【23.4.27/生/Win/JRPG】节律失衡 Out of Season', 'FibS (Pomegranate Eclipse)', 'RPG Maker MV', DATE '2023-04-26'),
        (778::bigint, '【21.4.10/生/Win/DD】小马国栋梁 Pillars of Equestria', NULL, 'Godot', NULL::date),
        (776::bigint, '【24.1.13/生/Win/RPG】最终幻想：艾奎斯陲亚 序 FFF:Harmony''s End', NULL, 'RPG Maker XP', DATE '2023-06-23'),
        (774::bigint, '【23.6.7/RPGmaker系统】辐马制作大师 Fallout Equestria:Maker', NULL, NULL, DATE '2021-01-13'),
        (773::bigint, '【24.4.6/生/双端/视觉小说】晴晴的梦 Sunny''s Dream', NULL, NULL, DATE '2023-03-31'),
        (772::bigint, '【25.5.29/生/Html5/互动小说】做个派吧：Gala Making a Pie:Gala', NULL, 'RPG Maker MV', NULL::date),
        (771::bigint, '【22.4.12/生/Html5/冒险】小马宝可梦 Ponymon', NULL, 'RPG Maker MZ', DATE '2022-04-10'),
        (770::bigint, '【24.7.3/双端/音游】松饼之爱 Muffin Love', NULL, NULL, DATE '2024-07-01'),
        (769::bigint, '【24.1.27/生/Win/生存】星尘危机 Stardust', NULL, 'Godot', DATE '2022-10-23'),
        (768::bigint, '【20.8.7/生/Win/推理】萍卡罗娜 Pinkamena 1&2', NULL, 'AppGameKit', NULL::date),
        (767::bigint, '【19.8.7/Win/生存FPS】小马末日 Ponypocalypsis', NULL, 'Unity', DATE '2019-04-20'),
        (766::bigint, '【17.12.28/生/三端/视觉小说】你我之间 The Difference Between Us', 'Robin Daydream', 'Ren''Py', DATE '2017-03-29'),
        (764::bigint, '【25.5.16/三端/搞笑】一路向北 All The Way Through', NULL, NULL, DATE '2024-02-29'),
        (761::bigint, '【25.6.1/生/Win/恐游】暮光的伊甸园 Ponyville', NULL, 'Scratch / TurboWarp', DATE '2025-05-26'),
        (756::bigint, '【Bukkit插件】PonyRace 小马种族', NULL, 'Paper / Spigot', NULL::date),
        (754::bigint, '【25.4.10/生/四端/视觉小说】挚友之上 Friendship with Benefits 1&2', 'TwistedScarlett60', 'Ren''Py', DATE '2020-11-04'),
        (753::bigint, '【安卓 生肉 】friendship with bebefits2 1.1.1', 'TwistedScarlett60', 'Ren''Py', DATE '2025-04-10'),
        (738::bigint, '【25.7.21/生/Win/平台】拉娜·内达 Rana Neida', NULL, NULL, DATE '2024-05-30'),
        (694::bigint, '【PC】【生肉】【小型游戏】小呆的房子Derpy''s Fun House', NULL, 'Unity', NULL::date),
        (693::bigint, '【Minecraft存档】EQAD服务器创造世界存档', 'EQAD Network (马国乐土)', 'Minecraft Java', DATE '2024-12-15'),
        (676::bigint, '【推荐/20.12.26/三端/平台】北欧之风的暖炉夜 Nordic Wind''s HWE', NULL, NULL, DATE '2020-12-25'),
        (675::bigint, '【22.3.27/生/Win/类LISA】正义元素 Element of Justice', NULL, NULL, DATE '2020-08-31'),
        (659::bigint, 'War of Harmony IV 1.111a (Simplified Chinese)谐律战争', NULL, 'RPG Maker VX Ace', DATE '2014-07-21'),
        (637::bigint, 'Friendship with Benefits', 'TwistedScarlett60', 'Ren''Py', DATE '2020-11-04'),
        (632::bigint, '马国银行/BankOfEquestria', 'ReconProbe', 'Unity', DATE '2022-06-08'),
        (513::bigint, '【推荐/25.11.6/熟/双端/视觉小说】暗夜雾堡 Night Haze Castle 1.02', 'LunarLace', 'Ren''Py', DATE '2025-01-29'),
        (321::bigint, '【24.2.14/生/三端/视觉小说】糖果告白 Confection Confession（PTA）', 'SNUSNU Studio / Sneaky Kitty Studio', 'Ren''Py', DATE '2024-02-14'),
        (320::bigint, '【22.4.9/生/Win/视觉小说】感情处理师 Matchmakers Inc', 'BnBigus', NULL, DATE '2022-04-08'),
        (319::bigint, '【19.9.11/生/Flash/增量】爱意搜集者 Love Collector', 'DaiLevy / B.B.', 'Adobe Flash', DATE '2019-09-11'),
        (318::bigint, '（已废弃）Ramage旧版', 'Plumage', 'Unity', NULL::date),
        (316::bigint, '【Win】Desktop Ponies（桌面小马）', NULL, 'C# / .NET', DATE '2011-04-15'),
        (314::bigint, '小呆的白日梦', 'horror_n_oates (sonicboy112)', NULL, DATE '2018-01-16'),
        (313::bigint, 'Pinkie Pies Cupcake Party 萍奇派的蛋糕派对', NULL, NULL, DATE '2019-11-28'),
        (312::bigint, 'Pink Marmalade 霓虹幻想', NULL, 'Unity', DATE '2018-01-04'),
        (310::bigint, '【游戏/翻译】Twilight Wing', NULL, NULL, DATE '2013-07-25'),
        (306::bigint, 'Ashes of Equestria 小马国余烬', NULL, NULL, DATE '2016-02-23'),
        (297::bigint, 'Funkin is magic + DLC（放克即是魔法）', NULL, 'HaxeFlixel', DATE '2022-05-29'),
        (295::bigint, '【23.7.22/Win/搞笑】燕麦寻迹 Oat Quest', NULL, NULL, DATE '2023-07-02'),
        (291::bigint, 'MareQuest: An Interactive Tail', NULL, 'GameMaker', NULL::date),
        (288::bigint, 'MAREQUEST（像素小马游戏）', NULL, 'GameMaker', NULL::date),
        (273::bigint, '【15.8.20/熟/双端/模拟】马镇三天/小马国禁止事项 Banned From Equestria', 'Pokehidden', 'Adobe Flash / AIR', DATE '2012-07-02'),
        (258::bigint, '【英文游戏】小马创造者Pony CreatorV3', NULL, NULL, DATE '2015-07-12'),
        (253::bigint, '[英文游戏]Filly Astray-迷途雌驹', NULL, 'Unity', NULL::date),
        (243::bigint, '【25.12.31/熟/六端/视觉小说】暖心荡漾 Hearthswarming Heat', 'StudioWhy', 'Unity', DATE '2021-04-30'),
        (209::bigint, 'HorseGame-马游戏/小马历险记', NULL, NULL, DATE '2015-01-25'),
        (203::bigint, '【26.3.19/生/双端/沙盒】秘密影像 Secret Horse Files 38', 'Levy Dai (DaiLevy)', 'HTML5 / PixiJS', DATE '2017-08-25'),
        (190::bigint, 'Stomping Grounds/ 蹄跺地', 'ReconProbe', NULL, DATE '2021-07-08'),
        (187::bigint, '【25.12.31/熟/六端/视觉小说】高清马三 Pony Waifu Sim 6.2.2.2', 'StudioWhy', 'Unity', DATE '2018-03-01'),
        (185::bigint, 'MineLittlePony系列Minecraft游戏模组', NULL, 'Minecraft Java (Fabric)', DATE '2011-10-29'),
        (170::bigint, 'Ambient.White-冬日传说', NULL, 'Unreal Engine 4', DATE '2015-11-10'),
        (169::bigint, '【轻微性暗示/英语】Get Your Tentacles Off My Waifu!', 'Flying Realms', 'Unity', DATE '2022-08-22'),
        (154::bigint, '披萨塔萍琪派mod', 'Peachy Pie (Gravity)', 'GameMaker', DATE '2023-08-01'),
        (147::bigint, 'mugen格斗是魔法', 'Dylanius9000 / RockRage8962（原作：Mane6）', NULL, NULL::date),
        (67::bigint, 'Ponyvania:Order of Equestria —— 小马恶魔城', NULL, NULL, DATE '2018-07-23'),
        (53::bigint, 'Twilight Escape-暮光逃脱', NULL, 'Unity', DATE '2015-03-20'),
        (52::bigint, 'Friendship is Epic-友谊是史诗', NULL, 'Unity', DATE '2018-11-05'),
        (51::bigint, '辐射小马国-Remains', NULL, NULL, DATE '2019-11-03'),
        (19::bigint, '【胆小勿入】露娜游戏系列（Luna Game） —— MLP恐怖游戏的鼻祖', 'Anonymous / CertaintyPrinciple / Anomalocalis', 'GameMaker', DATE '2011-04-03')
)
UPDATE content.game_article ga
SET developer = CASE
        WHEN c.developer IS NOT NULL
             AND (NULLIF(btrim(ga.developer), '') IS NULL
                  OR (ga.article_id = 190 AND btrim(ga.developer) = 'RaconProbe'))
            THEN c.developer
        ELSE ga.developer
    END,
    engine = CASE
        WHEN c.engine IS NOT NULL
             AND (NULLIF(btrim(ga.engine), '') IS NULL
                  OR (btrim(ga.engine) = 'RPG Maker' AND c.engine IN ('RPG Maker XP', 'RPG Maker MV', 'RPG Maker MZ')))
            THEN c.engine
        ELSE ga.engine
    END,
    release_date = COALESCE(ga.release_date, c.release_date)
FROM curated_game_metadata c
JOIN content.article a ON a.id = c.article_id
WHERE ga.article_id = c.article_id
  AND a.article_type = 'GAME'
  AND a.deleted_at IS NULL
  AND a.title = c.expected_title
  AND (
      (c.developer IS NOT NULL AND (NULLIF(btrim(ga.developer), '') IS NULL OR (ga.article_id = 190 AND btrim(ga.developer) = 'RaconProbe')))
      OR (c.engine IS NOT NULL AND (NULLIF(btrim(ga.engine), '') IS NULL OR (btrim(ga.engine) = 'RPG Maker' AND c.engine IN ('RPG Maker XP', 'RPG Maker MV', 'RPG Maker MZ'))))
      OR (c.release_date IS NOT NULL AND ga.release_date IS NULL)
  );

WITH curated_publishers (article_id, expected_title, publisher_name) AS (
    VALUES
        (914::bigint, '【26.1.12/生/Win/3D(VR)模拟器】Besti 9.128 & EQCY 2.3', 'Silly Hoofprint LLC'),
        (768::bigint, '【20.8.7/生/Win/推理】萍卡罗娜 Pinkamena 1&2', 'Catsmeat Studios'),
        (169::bigint, '【轻微性暗示/英语】Get Your Tentacles Off My Waifu!', 'indie.io')
)
INSERT INTO content.article_credit (article_id, credited_name, role, source_field, position)
SELECT cp.article_id,
       cp.publisher_name,
       'PUBLISHER',
       'MANUAL',
       COALESCE((
           SELECT max(existing.position) + 1
           FROM content.article_credit existing
           WHERE existing.article_id = cp.article_id
       ), 0)
FROM curated_publishers cp
JOIN content.article a ON a.id = cp.article_id
WHERE a.article_type = 'GAME'
  AND a.deleted_at IS NULL
  AND a.title = cp.expected_title
  AND NOT EXISTS (
      SELECT 1
      FROM content.article_credit existing
      WHERE existing.article_id = cp.article_id
        AND existing.role = 'PUBLISHER'
        AND lower(btrim(existing.credited_name)) = lower(btrim(cp.publisher_name))
  );

WITH curated_package_platforms (pkg_id, article_id, expected_filename, target_platform, target_architecture) AS (
    VALUES
        (114::bigint, 960::bigint, '20260701011753724-FuraiMusic.zip', 'WINDOWS', 'ANY'),
        (110::bigint, 950::bigint, '20260528061217299-My-Little-Investigations-True-Blue-Scootaloo-OST.zip', 'WINDOWS', 'ANY'),
        (100::bigint, 914::bigint, '20260325043538197-Besti启动器.zip', 'WINDOWS', 'ANY'),
        (101::bigint, 914::bigint, '20260325044349876-主要项目.zip', 'WINDOWS', 'ANY'),
        (102::bigint, 914::bigint, '20260325045359899-主要视频.zip', 'WINDOWS', 'ANY'),
        (99::bigint, 913::bigint, '20260324011007793-Mittsies作品集.zip', 'WEB', 'ANY'),
        (96::bigint, 912::bigint, '20260323223413570-马托邦-Cloptopia.zip', 'WEB', 'ANY'),
        (97::bigint, 912::bigint, '20260323224007447-Flash播放器.zip', 'WINDOWS', 'ANY'),
        (98::bigint, 912::bigint, '20260323224134292-一周目毕业存档.zip', 'WINDOWS', 'ANY'),
        (91::bigint, 911::bigint, '20260323183950502-小马镇青楼1-Ponyville-Brothel-1.zip', 'WEB', 'ANY'),
        (92::bigint, 911::bigint, '20260323183959705-小马镇青楼2-Ponyville-Brothel-2.zip', 'WEB', 'ANY'),
        (93::bigint, 911::bigint, '20260323184009607-琥珀之夜-Amber-Nights.zip', 'WEB', 'ANY'),
        (94::bigint, 911::bigint, '20260323192927858-配套字体.zip', 'WINDOWS', 'ANY'),
        (95::bigint, 911::bigint, '20260323223941522-Flash播放器.zip', 'WINDOWS', 'ANY'),
        (89::bigint, 910::bigint, '20260317213346589-枝言翩语-Ramage-2.073-SFW.zip', 'WINDOWS', 'ANY'),
        (90::bigint, 910::bigint, '20260317213941243-枝言翩语-Ramage-2.073-NSFW.zip', 'WINDOWS', 'ANY'),
        (88::bigint, 889::bigint, '20251228175127929-PPmodV1.0.zip', 'WINDOWS', 'ANY'),
        (87::bigint, 874::bigint, '20251004171121983-伪马派对-合订集-Creepy-Ponyvile-Multiverse-OST.zip', 'WINDOWS', 'ANY'),
        (84::bigint, 873::bigint, '20251003165426131-Pinkiepie-Tower.zip', 'WINDOWS', 'ANY'),
        (77::bigint, 694::bigint, '20241223152051456-Derpys-Fun-House.7z', 'WINDOWS', 'ANY'),
        (76::bigint, 693::bigint, '【纯净服】创造服存档12.15.zip', 'WINDOWS', 'ANY'),
        (75::bigint, 676::bigint, '20241126020843965-Nordic-Winds-HWE-北欧之风的暖炉夜-1.4.zip', 'WINDOWS', 'ANY'),
        (71::bigint, 637::bigint, '20240806222142871-马头人Friendship-with-Benefits.zip', 'WINDOWS', 'ANY'),
        (70::bigint, 632::bigint, '20240729002051117-BankOfEquestriaV1_2.rar', 'WINDOWS', 'ANY'),
        (62::bigint, 513::bigint, '20240404014433331-Night-Haze-Castle-PC-0.11.zip', 'WINDOWS', 'ANY'),
        (63::bigint, 513::bigint, '20240404014851313-Night-Haze-Castle-Mac-0.1.zip', 'MACOS', 'ANY'),
        (64::bigint, 513::bigint, '20240530003955979-Night-Haze-Castle-暗夜雾堡-0.12-PC.zip', 'WINDOWS', 'ANY'),
        (65::bigint, 513::bigint, '20240530010130991-Night-Haze-Castle-暗夜雾堡-0.12-MAC.zip', 'MACOS', 'ANY'),
        (66::bigint, 513::bigint, '20240619205208277-Night-Haze-Castle-暗夜雾堡-0.12-pc.zip', 'WINDOWS', 'ANY'),
        (67::bigint, 513::bigint, '20240619205732922-Night-Haze-Castle-暗夜雾堡-0.12-mac.zip', 'MACOS', 'ANY'),
        (68::bigint, 513::bigint, '20251222015147744-暗夜雾堡-Night-Haze-Castle-Win-1.02.zip', 'WINDOWS', 'ANY'),
        (69::bigint, 513::bigint, '20251222015312295-暗夜雾堡-Night-Haze-Castle-MAC-1.02.zip', 'MACOS', 'ANY'),
        (56::bigint, 321::bigint, '20240107213603968-PonyTale-Adventures-Windows-NSFW.zip', 'WINDOWS', 'ANY'),
        (57::bigint, 321::bigint, '20240107220919992-Pony-Tale-Adventures-0.02-Windows-SFW.zip', 'WINDOWS', 'ANY'),
        (58::bigint, 321::bigint, '20240107224330442-Pony-Tale-Adventures-0.02-Windows-NSFW.zip', 'WINDOWS', 'ANY'),
        (59::bigint, 321::bigint, '20240222182326240-Confection-Confession-Windows.zip', 'WINDOWS', 'ANY'),
        (60::bigint, 321::bigint, '20240222192918423-Confection-Confession-Android.zip', 'ANDROID', 'ANY'),
        (61::bigint, 321::bigint, '20240222195221812-Confection-Confession-MAC.zip', 'MACOS', 'ANY'),
        (55::bigint, 320::bigint, '20240107005107667-Matchmakers-Inc.zip', 'WINDOWS', 'ANY'),
        (53::bigint, 319::bigint, '20240106201206451-Love-Collector.zip', 'WEB', 'ANY'),
        (54::bigint, 319::bigint, '20240106202051393-Flash-Player.zip', 'WINDOWS', 'ANY'),
        (52::bigint, 318::bigint, '20240105183846564-3D小马（VR）.rar', 'WINDOWS', 'ANY'),
        (41::bigint, 310::bigint, '20240105144315570-Twilight_Wing_futzi01.zip', 'WEB', 'ANY'),
        (40::bigint, 306::bigint, '20231231222753464-Ashes-of-Equestria-Wave-5.5.zip', 'WINDOWS', 'ANY'),
        (38::bigint, 297::bigint, '20231204113318954-Funkin-is-magic.zip', 'WINDOWS', 'ANY'),
        (39::bigint, 297::bigint, '20231205182535337-手机版.zip', 'ANDROID', 'ANY'),
        (27::bigint, 273::bigint, '20231118152208102-Banned-From-Equestria-Flash-1.5-English.zip', 'WEB', 'ANY'),
        (28::bigint, 273::bigint, '20231118152338151-Banned-From-Equestria-Flash-Halloween-English-.zip', 'WEB', 'ANY'),
        (29::bigint, 273::bigint, '20231118152522607-Banned-From-Equestria-Android-1.6-English.zip', 'ANDROID', 'ANY'),
        (30::bigint, 273::bigint, '20231118152634989-Banned-From-Equestria-Android-1.6-Chinese.zip', 'ANDROID', 'ANY'),
        (31::bigint, 273::bigint, '20231118174833696-BFE-Android-Chinese-1.6.zip', 'ANDROID', 'ANY'),
        (32::bigint, 273::bigint, '20231118175145453-BFE-OldAndroid-Chinese-1.6.zip', 'ANDROID', 'ANY'),
        (33::bigint, 273::bigint, '20231118175249262-BFE-OldAndroid-English-1.6.zip', 'ANDROID', 'ANY'),
        (34::bigint, 273::bigint, '20231118175337424-BFE-Flash-English-1.5.zip', 'WEB', 'ANY'),
        (35::bigint, 273::bigint, '20231118175702526-BFE-Flash-English-Halloween.zip', 'WEB', 'ANY'),
        (36::bigint, 273::bigint, '20231118193233687-Flash-Player.zip', 'WINDOWS', 'ANY'),
        (15::bigint, 243::bigint, '20231029111500424-Hearthswarming-Heat-Windows.zip', 'WINDOWS', 'ANY'),
        (16::bigint, 243::bigint, '20231029135112115-Hearthswarming-Heat-Windows64.zip', 'WINDOWS', 'X64'),
        (17::bigint, 243::bigint, '20231029141148718-Hearthswarming-Heat-Android.zip', 'ANDROID', 'ANY'),
        (18::bigint, 243::bigint, '20231029145603747-Hearthswarming-Heat-Windows32.zip', 'WINDOWS', 'X86'),
        (19::bigint, 243::bigint, '20231029150211529-Hearthswarming-Heat-Linux.zip', 'LINUX', 'ANY'),
        (20::bigint, 243::bigint, '20231029151039672-Hearthswarming-Heat-OSX.zip', 'MACOS', 'ANY'),
        (21::bigint, 243::bigint, '20260109224808580-暖心荡漾-Hearthswarming-Heat-Android.zip', 'ANDROID', 'ANY'),
        (22::bigint, 243::bigint, '20260109225048266-暖心荡漾-Hearthswarming-Heat-Mac.zip', 'MACOS', 'ANY'),
        (23::bigint, 243::bigint, '20260109225245763-暖心荡漾-Hearthswarming-Heat-Win64.zip', 'WINDOWS', 'X64'),
        (24::bigint, 243::bigint, '20260109225505182-暖心荡漾-Hearthswarming-Heat-Win32.zip', 'WINDOWS', 'X86'),
        (25::bigint, 243::bigint, '20260109225612598-暖心荡漾-Hearthswarming-Heat-WinARM.zip', 'WINDOWS', 'ARM64'),
        (26::bigint, 243::bigint, '20260109225722531-暖心荡漾-Hearthswarming-Heat-Linux.zip', 'LINUX', 'ANY'),
        (14::bigint, 203::bigint, '20231023000843308-Secret-Horse-Files.zip', 'WINDOWS', 'ANY'),
        (8::bigint, 187::bigint, '20260110000135495-高清马三-Pony-Waifu-Sim-Win64-6.2.2.2.zip', 'WINDOWS', 'X64'),
        (9::bigint, 187::bigint, '20260110001446339-高清马三-Pony-Waifu-Sim-Win32-6.2.2.2.zip', 'WINDOWS', 'X86'),
        (10::bigint, 187::bigint, '20260110002635622-高清马三-Pony-Waifu-Sim-Mac-6.2.2.2.zip', 'MACOS', 'ANY'),
        (11::bigint, 187::bigint, '20260110004312390-高清马三-Pony-Waifu-Sim-Android-6.2.2.2.zip', 'ANDROID', 'ANY'),
        (12::bigint, 187::bigint, '20260110005401330-高清马三-Pony-Waifu-Sim-WinARM-6.2.2.2.zip', 'WINDOWS', 'ARM64'),
        (13::bigint, 187::bigint, '20260110010550551-高清马三-Pony-Waifu-Sim-Linux-6.2.2.2.zip', 'LINUX', 'ANY'),
        (6::bigint, 67::bigint, '20231016112835370-languageChinese.zip', 'WINDOWS', 'ANY'),
        (7::bigint, 67::bigint, '20240626123622942-languageChinese.zip', 'WINDOWS', 'ANY'),
        (4::bigint, 52::bigint, '20231012173823944-Friendship-is-Epic-Dev-version-17-02-05.zip', 'WINDOWS', 'ANY'),
        (1::bigint, 19::bigint, '20231024155353165-bloodline系列1-2.zip', 'WINDOWS', 'ANY'),
        (2::bigint, 19::bigint, '20231012092141184-20231005193405521-luna-game合集.zip', 'WINDOWS', 'ANY'),
        (3::bigint, 19::bigint, '20231012092645929-20231005201421731-the_lunar_game_by_certaintyprinciple_d4h75z1.zip', 'WINDOWS', 'ANY')
)
UPDATE content.game_package gp
SET platform = cpp.target_platform,
    architecture = CASE
        WHEN gp.architecture = 'ANY' THEN cpp.target_architecture
        ELSE gp.architecture
    END
FROM curated_package_platforms cpp
JOIN content.media_asset ma ON ma.original_filename = cpp.expected_filename
WHERE gp.id = cpp.pkg_id
  AND gp.article_id = cpp.article_id
  AND gp.asset_id = ma.id
  AND gp.platform = 'OTHER';
