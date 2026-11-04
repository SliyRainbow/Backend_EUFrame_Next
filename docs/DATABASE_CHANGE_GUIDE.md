# EUFrame NEXT 数据库变更规范

业务复核中的 V49 草稿问题已修，经过迁移历史核验才修订尚未执行的草稿；V50 支持保留字幕身份的来源键交换，详见 [实施记录](ARCHITECTURE_DIAGNOSIS.md)。表存在、行数相同、保留旧列均不足以证明迁移安全。BASELINE 的空 checksum 正常；已应用 SQL 的不匹配必须查来源与实际结构，保留备份和演练证据后才进行有记录的修复，禁止关闭校验掩盖问题。

## 当前结构

工作区正式迁移已至 Flyway V50，本地保留数据库已在备份、结构核验与副本演练后顺序升级到 V50，包含 identity、growth、ledger、content、interaction、collection、forum、moderation、message、system 十个业务 schema。此后的迁移另增 commerce（商城）与 recommendation（V66：浏览历史、推荐隐私开关；V69：不感兴趣三表、兴趣选项、用户选的兴趣、引导答过；V70：浏览历史按作品取最近看客的索引），content 增加标签同义词表（V67 content.tag_alias）；V71 让封禁账号的作品对别人不可见（identity.user_account 不正常账号的部分索引，封禁/解封同事务推进作品缓存版本）；V72 账号状态加上系统占位（2），老站游客评论的署名表 interaction.legacy_guest_attribution，作品评论两层结构由触发器守住；V73 下线按累计播放量排序的索引；V74 标题相近（content.bare_title 函数与 pg_trgm 的 GiST 索引）；V75 首页推荐的线上指标表 recommendation.home_feed_daily_stat；V76 审核修订的审计动作 REVISE 与正文插图角色 BODY_IMAGE；V77 老站图集的正文图片转成图集图片（数据迁移）；V78 已有图集图片的老图集清掉正文里重复的图（数据迁移）；V79 游戏资源分成版本（content.game_release）与其下的资源文件、网盘链接（content.game_download_link），老资源包挂到每个游戏的未标注版本下；V80 小说分章节（content.literature_chapter、修改稿 content.literature_chapter_revision、章节插图 content.literature_chapter_image），审核记录加上针对的章节，老作品的正文各自成为第一章。V81 把章节并回作品（去掉按章审核的状态、修改稿表与逐行字数触发器），五类作品发布后的修改走作品修订稿 content.article_revision，审核记录的 target 改为 ARTICLE / REVISION，并加上下架退回、删除两种动作。V82 给后台删除评论留下记录（interaction.comment 的 deleted_by / deleted_at / delete_reason，检查约束限定只有已删除的评论才带这三项；删除人账号注销时置空、记录保留），并加上全站最新评论的列表索引。V83 邮箱验证码（identity 下只存带服务端密钥的 HMAC 摘要，同一用途、邮箱、账号一行，十分钟过期、错五次作废）。V84 商户只卖实物、一家店只由店主管理：删掉虚拟商品的形态与发放列和 commerce.merchant_member。V85 现金支付加固：支付尝试的 CLOSED / UNAPPLIED 两个状态、订单的付款方式 payment_method、数量与价格上限，见下文「商城的支付」。正式结构以迁移和自动生成的集成测试快照为准，已删除过期静态 JSON 快照。V42、V48、V65、V68 位于 `euframe-server/src/main/java/db/migration`，版本检查不能只扫描 SQL 目录。

标签同义词的约定：合并时在同一事务里锁住两个标签行、把挂别名的作品改挂规范标签、登记别名；此后没有作品再挂别名，读作品标签的查询不解析别名。别名不成链（规范标签自身不能是别名，旧别名改指向新规范标签），撤销别名只删这一行。跨模块存下的标签 id（推荐的屏蔽标签、兴趣选项、用户选的兴趣）可能早于合并，读取时经 `ContentTagQuery.canonicalTags` 换成规范标签再用。

## 新表设计

先写业务不变量，再写表。每张表至少明确：主键、创建/更新时间、删除策略、状态枚举、版本或幂等字段、所属 schema、引用关系和查询入口。

- 主表保存稳定事实，扩展表保存类型特有字段。
- 多对多关系使用独立关联表，不在 JSON 数组里保存可查询关系。
- 金额使用 `numeric` 或最小货币单位整数；时间统一使用 `timestamptz`。
- 状态字段使用 CHECK 约束或数据库枚举约束，禁止依赖字符串约定。
- 跨 schema 外键需要说明删除策略；同一 schema 的实体引用原则上必须有 FK。
- 软删除字段必须与唯一索引、公开查询条件和恢复策略一起设计。

## 索引设计

索引顺序按查询谓词和排序决定。游标分页通常使用 `(过滤列..., 排序时间, id)`；只取公开数据时使用部分索引。每个新增索引都要提供对应 SQL 和 `EXPLAIN (ANALYZE, BUFFERS)` 结果。

不要为每个字段单独建索引，不要仅凭测试数据的 `idx_scan=0` 删除索引。索引会增加写放大、vacuum 成本和备份体积；大表上线前必须用接近生产规模的数据验证。

## Flyway 流程

1. 检查 SQL 与 Java migration 目录，使用下一个未占用版本号。已执行脚本和 Java migration 的固定 checksum 不得原地更改。
2. 只追加迁移，不修改已经提交并可能执行过的脚本。
3. DDL、数据修补和索引变更写清楚锁和耗时风险。
4. 为迁移添加集成测试，覆盖空库、已有数据和重复执行保护。
5. **重新生成集成测试快照**（见下节），不要手工编辑或手工追加片段。
6. 运行 `DatabaseMigrationTest`、`DatabaseBaselineConsistencyTest` 和受影响模块的 JDBC 集成测试。
7. 生产发布前检查 checksum、备份和回滚方案。

## 集成测试快照必须从迁移复现

`euframe-testkit/.../euframe-integration-schema.sql` 是全部 JDBC 集成测试的建库脚本。它**必须**等于
「空库跑完全部 Flyway 迁移」的结果：

```
mvn test -pl euframe-server -am -Dtest=IntegrationSchemaSnapshotTest -Deuframe.regen.snapshot=true
```

**不要用 `pg_dump --schema-only` 导 dev 库，也不要手工往快照末尾追加迁移片段。** 两条都踩过：

- `--schema-only` 会**丢掉迁移播下的种子行**。实测空库迁移后有 10 张表带数据
  （`system.cache_revision`、`system.storage_location`、`content.taxonomy_dimension`/`taxonomy_term`、
  `forum.board`/`board_category`/`hot_score_refresh`、`growth.level_rule`/`sign_in_config`/`task_rule`）。
  其中 `system.cache_revision` 缺行会让应用直接抛
  `Missing authoritative cache revision`——`RevisionCacheResolver` 要求这三行存在。
- 手工追加片段能让人**误以为**快照是同步的：旧快照就是这样只带上了 `cache_revision` 的 INSERT，
  其余九张表的种子行一直缺失，集成测试长期跑在一个没有默认分类、没有默认板块、没有成长规则的库上。

工具在 PostgreSQL 16 容器里导出（与集成测试同版本），所以产物天然不含 PG17 `pg_dump` 的
`SET transaction_timeout` 与 `\restrict` 元命令——Testcontainers 用纯 JDBC 执行脚本，认不了那两类行。

## 查询规范

- 所有用户输入都通过命名参数绑定。
- `ORDER BY` 只能从枚举映射到固定 SQL 片段。
- 公开列表必须有上限；后台列表也必须限制单页大小。
- 避免 `OFFSET` 深分页；优先使用稳定游标。
- 读多表数据时先确定 projection，避免返回 `body_html`、密码哈希或无关大字段。
- 写入统计值时说明是否实时、最终一致或定时刷新。
- 任何 `FOR UPDATE` 都必须有明确锁顺序和事务边界，避免死锁。

## 审查清单

- 是否破坏第三范式或引入无法重建的派生数据？
- 是否补齐主外键、唯一约束、CHECK 和必要索引？
- 删除用户、文章、订单时是否会产生悬空引用？
- 查询是否会全表扫描、返回无限结果或重复 COUNT？
- 迁移是否可观测、可重试、可在 preview 验证？
- 是否同步更新 Java projection、TypeScript model、契约测试和架构文档？

## V42/V48 的发布与回退边界

`V42__forum_public_search_text` 增加 `forum.topic.search_text`，用 Jsoup 删除全部 `div[data-hide]` 后生成纯文本；读取游标每批 500、更新批次 500，内存不随全表增长。它是可重建投影，正文仍是唯一事实来源。普通创建/更新在同一 SQL/事务维护投影；其他导入工具必须同样维护。

迁移运行在单一数据库事务中，ALTER/回填锁会持续到提交。批处理减少内存和往返，并不消除长事务。大型生产表必须先在等量脱敏数据上估计耗时/WAL/锁等待，必要时另设计分阶段迁移；未测量前不得零停机上线。没有删除数据，回滚应用可保留新增列，但新旧版本混写时旧程序不会维护投影，所以禁止无计划滚动混写。

需要回退时保留迁移历史和新列，恢复兼容应用；不可删 history 记录伪造回退。安全搜索修复不能通过回滚到读取隐藏正文的旧版本抵消。验证包含空库、pre-Flyway 升级、嵌套隐藏块和实体解码测试。

V43 为事务缓存命名空间版本；V44 为媒体完成、清理、确认工作和分片租约；V45 为系统敏感配置密文；V46 为论坛热度刷新游标；V47/V48 为内容纯文本搜索列、三元索引和批量回填。V44 工作表是媒体状态机的事实补偿记录，不能手工删除 pending/processing 行；V45 更换密钥时先设置 `app.security.configuration-previous-master-key`，启动迁移完成后再移除旧密钥。V46 刷新游标允许跨实例继续执行，不能通过重置 `cursor_id` 伪造完成。

## 锁、幂等与性能

禁言续期按目标用户、私信发送/已读按排序后的双方 ID 使用事务级 advisory lock。锁 key 必须带领域前缀，同类操作都要参与；进程内 synchronized 无法替代跨实例约束。哈希碰撞只允许额外串行，不能改变授权结果。未来高流量场景可改有版本的专用状态行，但必须保留不变量。

单条幂等写优先使用唯一约束 + `ON CONFLICT`。捕获 PostgreSQL DuplicateKeyException 不会恢复失败事务；仅在明确保存点/独立事务设计下才能继续。退款、支付、库存须另有业务幂等键，不能使用“客户端没收到响应所以再扣一次”的协议。

任何性能结论附测试数据量、选择率、并发、缓存冷热、p95/p99 和实际执行计划。小样本顺序扫描可以是正确计划；单次 LIMIT 不代表聚合/排序成本有界。未经容量测量，本轮不新增大表全文索引或删除现有 GIN。

## 跨限界上下文的共享表

`content.article_stat` 是已登记的跨模块共享写表。列的所有权是切分好的，**改它之前必须
按这张表核对影响范围**——`euframe-interaction` 与 `euframe-collection` 的 `pom.xml` 并没有声明对
content 的依赖，Maven 模块图和编译器都不会告诉你它们受影响。

| 列 | 唯一写入方 |
| --- | --- |
| `view_count`、行的创建与生命周期 | euframe-content |
| `like_count`、`comment_count` | euframe-interaction |
| `favorite_count` | euframe-collection |

写入一律用单语句 CTE（事实变更与计数变更同事务原子），不要拆成「先写事实再更新计数」两条语句。
这是刻意保留的实现：同步端口调用仍可以加入同一事务，只有异步事件等改变提交边界时才引入新的最终一致性问题；理由见
[模块边界基线](MODULE_BOUNDARY_BASELINE.md)的数据与一致性规则。不得新增第四个写入方，也不得跨列写入。

`identity.user_account.status` 是已登记的跨模块**只读**依赖。取值由 euframe-user-contract 的 `AccountStatus` 定义
（约束 `ck_user_account_status`）：0 封禁、1 正常、2 系统占位（不对应真人，如承接老站游客评论的「历史访客」）。
一个状态回答三个问题，各有一处判定，别的模块都从那里取，不各写一份 status 条件：

- 能不能登录：只有正常账号（`AccountStatus.canSignIn()`、`IdentityAccountView.active()`，登录各处只认 1）；
- 名下内容给不给别人看：封禁以外都给——`AccountStandingSql.inGoodStanding(列)`，SQL 是 `status NOT IN (1, 2)` 的反连接；
- 算不算一个人：系统占位以外都算——`AccountStandingSql.isPerson(列)`，按人数的统计（推荐的协同过滤共现）用它。

| 消费方 | 封禁账号的内容怎么处理 |
| --- | --- |
| euframe-content（`ContentVisibilitySql.AUTHOR_IN_GOOD_STANDING`） | 作品对别人不可见：列表、搜索、推荐召回、详情、媒体、互动门禁 |
| euframe-forum | 帖子不进公开列表、搜索、收藏、主页计数与评分汇总；详情和楼层照常读出并带 `author_in_good_standing` 列，应用层对普通读者换成屏蔽提示（版主、管理员看原文），也不再接受收藏、评分、投票、点赞 |
| euframe-interaction | 作品评论带 `author_in_good_standing` 列，楼层照留、内容屏蔽、不能再点赞；评论者主页不列封禁账号的评论，也不列封禁作者作品下的评论。协同过滤的共现只数真人（`isPerson`） |
| euframe-message | 弹幕历史不下发封禁账号的弹幕 |

用户模块自己：系统占位账号后台只读（`IdentityAdministrationService` 拒绝修改与调账），不能被新关注；
它和封禁账号的公开主页都只给昵称、头像与状态（`standing`），不给简介、横幅、计数和关注状态。

改动账号状态的取值或含义时必须同时核对：

- 两个判定都写成「不存在那一小类的这个账号」，各依赖一个只收极少数行的部分索引：
  `idx_user_account_banned`（`status NOT IN (1, 2)`）与 `idx_user_account_system`（`status = 2`），反连接的成本不随账号数增长。
  新增状态值时它自动归入「封禁」一侧，内容随之屏蔽（失败方向是收紧），要展示就得同时改 `AccountStatus`、
  约束与 `idx_user_account_banned` 的谓词。找不到账号行按正常、按真人算：forum 的 `author_id` 没有外键，
  一条孤儿记录不该把帖子藏掉。
- 老站迁移的账号归入系统占位不写进版本化迁移（那是这份库的迁移数据，不是每个环境都有）：
  由 `db-export/seed/oldwp-guest-comment-attribution.sql`（工作区 `.tools/migrate-oldwp-guest-comment-attribution.mjs` 生成）按用户名处理，
  同一脚本恢复游客署名，每行都要恰好对上一条评论，否则整份回滚。
- 参数必须是带表别名的列（如 `t.author_id`）：不带别名的列名在子查询里会先按 identity.user_account 的列解析，
  那张表有（或将来加了）同名列时条件就悄悄变成跟自己比。`AccountStandingSql` 拒绝这种写法，`AccountStandingSqlTest` 钉住。
- V71 的 `author_cache_revision` 触发器看 status：封禁、解封与作品详情、列表的缓存版本同事务推进。
  论坛、评论、弹幕这几处查询不缓存，封禁即时生效。
- 逐条走真实 SQL 的测试：`ContentAuthorStandingIntegrationTest`、`JdbcForumBannedAuthorIntegrationTest`、
  `JdbcInteractionPersistenceIntegrationTest`（封禁两例、系统占位一例）、`JdbcVideoEpisodeDanmakuIntegrationTest`（封禁一例）、
  `JdbcEngagementSignalAdapterIntegrationTest`（系统占位不算人）；哪条查询漏用、拼错都会在那里失败。
  V72 在已有数据上的效果由 `LegacyGuestCommentMigrationTest` 钉住。

## 老站游客评论与评论两层结构

`interaction.legacy_guest_attribution` 按评论记老站游客的署名：游客写的评论记 `author_name`，回复游客的评论记
`reply_to_name`（被回复者的账号也是那个占位账号，分不出是哪位游客）。游客不是账号，署名是那条评论自己的属性，
所以记在评论一侧、不为每位游客造账号；也不按游客填的邮箱认领到注册账号上——那个邮箱没验证过，认领等于冒名。
新评论必须登录，不会再写这张表。评论读取时左连接它（主键即 `comment_id`）。

作品评论只有两层：楼中楼都挂在主评论下（写入按主评论归线程，列表只取主评论的直接子评论）。V72 把迁移时留下的
深层回复挂回所在的主评论，并加了触发器 `trg_comment_two_level_thread`：回复只能挂在同一作品的主评论下，
有回复的主评论也不能再挂到别处。它守的是绕过应用的写入（批量导入、手工修数据），这类写入别想着先关掉它。

## 标题相近（pg_trgm）

推荐的「标题相近」一路与详情页相关推荐按字符三元组相似度比标题，比之前先用 `content.bare_title(title)` 去掉
方括号标注（老站标题前的日期、平台、分组），否则毫不相干的两部只因标注相同就显得相近。近邻查询
（`ORDER BY content.bare_title(a.title) <-> content.bare_title(seed.title) LIMIT n`）走 GiST 索引
`idx_article_title_similarity`，它只收公开作品，谓词与 `ContentVisibilitySql.PUBLIC` 的前三项一致；
开发库 30 部种子约 10ms。

- `bare_title` 是 IMMUTABLE 的索引表达式：改它的规则要新建函数、重建索引，不能原地 `CREATE OR REPLACE`
  （已有索引项不会跟着重算）。
- 三元组按库的 LC_CTYPE 切词：`C` 区域设置下 pg_trgm 只把 ASCII 字母数字当词字符，中文标题切不出三元组。
  部署用的 postgres 镜像是 `en_US.utf8`，新环境建库时要保持非 C 的 LC_CTYPE。
- 门槛 `ContentCandidateQuery.MIN_TITLE_SIMILARITY = 0.4` 来自开发库实测（同一系列多在 0.43 以上，
  只是共用个别字眼的在 0.25~0.40），数据变化大时重测。

## 推荐的线上指标

`recommendation.home_feed_daily_stat` 按天（业务时区）、按推荐理由存首页个性化推荐的曝光与点击，只有聚合计数，
不存谁看了什么；每天至多 6 行，写入是按主键累加的 upsert（多行时按理由的固定顺序写，避免互锁）。
曝光、点击的按人去重在 Redis（见运维手册），这张表只管累加。`reason` 列的取值是推荐引擎 `RecallChannel`
的枚举名、由约束 `ck_home_feed_daily_stat_reason` 列出：增删改名召回路要带一条迁移。

## 正文插图与图集图片

作者在正文里插入的本站图片以 `<img src="/api/content/media-assets/{id}/content">` 存在 body_html 里。
媒体鉴权只认 `content.article_media`，所以这些资产要登记：写入路径从净化后的正文解析出本站图片
（`RichTextSanitizerPort.embeddedImages`），校验属于作者后写成 `content.article_asset` 里角色为 `BODY_IMAGE` 的行，
由既有的 `sync_media_article_asset` 触发器同步进注册表。它是正文的派生物：作者保存与审核员修订都按正文整组重建；
审核附件（ATTACHMENT/SOURCE/DOWNLOAD/PROMOTION）的增删不碰它，审核台的媒体替换也不替换它（正文仍指向旧地址）。
外站地址（老站 CDN 等）只计数、不登记。

图集的图片只放 `content.gallery_image`：作品说明不允许插图（前端不提供插图、粘贴的图片转进图集区，后端再拒绝一次）。
老站把图写在正文里的图集由 V77 一次性转换——资产必须归作者（作者之后编辑时写入校验要求本人资产），
作者名下没有同地址图片时在 `LEGACY_REMOTE` 空 bucket 下补一条；空 bucket 下同地址已被别人占用时整份迁移回滚。
V77 只管没有结构化图片的图集；已有结构化图片、正文又把图放了一遍的由 V78 收尾：地址已是本图集图片资产的直接从正文去掉，
其余按同样的资产规则追加到图集末尾。两步之后作品说明里不再有图，老图集的作者也能正常编辑保存。

## 游戏的版本与下载资源

V79 把游戏资源分成两层：`content.game_release`（版本号、发行日期、版本说明）下挂站内资源文件 `content.game_package`
与网盘链接 `content.game_download_link`。子表冗余 `article_id`，用复合外键 `(release_id, article_id) → game_release (id, article_id)`
保证子行和版本属于同一个游戏——媒体注册表触发器与按作品的查询都靠这一列，不能让它与版本脱节。
外键加固要求有以外键列开头的索引，所以位置唯一约束写成 `(release_id, article_id, position)`，唯一性与 `(release_id, position)` 等价。

版本号不区分大小写唯一（`lower(version_name)` 部分唯一索引），未标注版本（NULL）每个游戏至多一个（另一条部分唯一索引）；
原先的 `(article_id, version_name, platform, architecture)` 唯一约束遇到 NULL 版本号不起作用，已删除。
同一资产在一个游戏里只能出现一次（`uk_game_package_asset`），平台、架构都有取值约束。

网盘链接只存 https（CHECK 约束加写入端校验，写入端另外拒绝 `https://白名单域名@别的站` 这种带用户信息的地址）。
域名白名单是系统设置 `download_policy.linkHosts`（留空用内置列表），只在作者保存时校验，改白名单不影响已发布的链接。
地址与提取码不进公开详情（公开详情会进缓存），登录读者经 `GET /api/content/game-download-links/{id}` 逐条换取，
和站内文件下载共用下载限流并记日志，响应带 `no-store` 与 `Referrer-Policy: no-referrer`；审核台能看到完整地址与提取码。

老数据：每个有资源包的游戏生成一个未标注版本，资源包挂过去，id 不变，位置在版本内重新编号。
写入端整组对齐时保留 id，先把保留行的位置挪到临时偏移、版本号临时改成 `tmp:<id>`，
所以一次保存里改版本号、互换版本号、把文件挪到别的版本、删版本都不会撞唯一约束。

## 小说的章节与作品的修订稿

V80 把小说正文拆到章节表 `content.literature_chapter`，每章单独送审；V81 把章节并回作品：章节随作品一起保存、提交、审核，
一次提交就是一次审核。章节表只剩内容——顺序、标题、正文、检索文本、字数、首次对读者可见的时间（`published_at`，作品发布或修订稿生效时写上，
从没发布过为 NULL）；状态、退回原因、幂等键与版本号随按章审核一起去掉，整部作品只用 `article.version` 做乐观锁。
顺序是 `(article_id, position)` 唯一；写入时只动变了的行，调整顺序只把挪动的行先移到临时位置再写回，同一次保存里互换不会撞约束。
改章节标题时在 SQL 里替换 `search_text` 开头的标题部分，不必把正文取回应用层。

**作品的字数与阅读时长由写入方汇总**：保存作品的同一事务里按全部章节求和（章节有变化才重算），不再用逐行触发器。
字数口径是去掉空白后的码点数（`LiteratureWordCount`），阅读时长按每分钟 500 字向上取整。

**缓存与插图**：章节表挂语句级 `content_cache_revision` 触发器，与其它品类的子表一致（作品详情里带着目录）。
章节正文里的本站图片写进 `content.literature_chapter_image` 并一律登记进 `article_media`（记作作品的 BODY_IMAGE），
读者能否取到由注册表上的作品可见性决定，与图集图片、分集海报同一套规则。

**搜索**：作品谓词写成 `a.id IN (作品命中 UNION 章节命中)`，两边各走自己的索引；章节在全部行上建 pg_trgm GIN 索引做子串匹配，
作品是否可见由检索语句按作品判定。三元组索引对少于 3 个字的关键词不起作用，这时退化为顺序扫描。

**修订稿**（`content.article_revision`，五类作品共用）：作品发布后再编辑，改动存进修订稿，线上版本不动；
修订稿审核通过才替换线上内容，站点关闭发布前审核时提交即替换。一部作品至多一份（主键即 `article_id`，随作品级联删除），
有自己的 DRAFT / IN_REVIEW / REJECTED，CHECK 约束保证退回必有原因、送审必有 `submitted_at`、`content` 是 JSON 对象。
`content` 是作者这次写入的完整作品（与创建、编辑作品时的写入命令同一结构，富文本已净化，按 `kind` 区分品类），
生效时以作者身份照常过一遍写入校验再落到作品上——期间资产被隔离、子分类停用，都会在这时拦下来。
小说章节在里面按目录顺序排列，正文为空表示沿用线上这一章：编辑器按需加载正文，没打开过的章节不回传。
修订稿引用的资产不在媒体注册表里，读者取不到；作者与审核员按资产归属与角色另行放行。
修订稿的每次改动都推进作品的 `version`，作者的编辑器与审核员的操作都按这一个版本号判断有没有人抢先改过。
作品被下架退回后，修订稿退回草稿留给作者，作者下一次保存把它并回作品本身。

**审核队列与记录**：待审队列是送审的作品（`article.status = 'IN_REVIEW'`，按 `updated_at`）与送审的修订稿
（`idx_article_revision_review_queue (submitted_at, article_id) WHERE status = 'IN_REVIEW'`）的并集，先提交的在前。
`content.article_review_event.target` 区分作品本身（ARTICLE：首次送审、下架、删除、审核员修订）与修订稿（REVISION），
动作新增 TAKE_DOWN（已发布 → 已驳回，作者改完可重新送审）与 DELETE（软删除，附原因）；审核结论经站内通知发给作者。
V80 的章节审核记录并进作品的记录，章节标题记进内部说明。

**老数据**：165 部老作品在 V80 里各自的正文成为第一章；V81 前开发库章节全部已发布、没有章节修改稿。
V81 开头做数据守卫：若有章节修改稿、或已发布作品下还有没发布的章节就中止——并进作品会让它不经审核就公开，只能先在旧版里处理完。

## 商城的支付（V84、V85）

**只卖实物、单店主**（V84）：站内装扮由管理员在单独的系统商城配置，内容通行证在用户中心购买，都不是商户商品，
所以商品不再有形态与发放类型，下单必有收货信息。商户范围内的授权直接看 `commerce.merchant.owner_user_id`
（`uk_merchant_owner` 一人至多一家店）。迁移开头做数据守卫：已有订单含虚拟商品行、或店主以外还有成员，就中止。

**支付尝试**（`commerce.payment_attempt`）：每次发起现金支付都是一笔新尝试、一个新的 `pay_no`（渠道的 out_trade_no）——
易支付的下单接口同一个单号只收一次。状态：

| 状态 | 含义 |
| --- | --- |
| CREATED | 链接已发出，等买家付款。同一张单可以有几笔（旧链接留着，最多 3 笔，更早的被挤掉关闭） |
| PAID | 收到钱并结清了订单。一张单至多一笔（`uk_payment_attempt_order_paid`） |
| CLOSED | 没收到钱，不再主动核对：订单已付清或已取消，或链接太多被挤掉 |
| UNAPPLIED | 收到了钱，但那时订单已不能再付（已取消、已用别的方式付清）：未入账，必须退回 |
| RETURNED | 没能入账的那笔钱已原路退回（V87） |

收到钱的三种状态（PAID、UNAPPLIED、RETURNED）必须带 `paid_at` 与 `channel_trade_no`（`ck_payment_attempt_paid`、`ck_payment_attempt_trade_no`），退款凭流水号。
迟到的钱只看订单：订单还待付就结清它（哪怕来自被挤掉的旧链接），否则记 UNAPPLIED，绝不让落账失败——
失败会让通道一遍遍重发，这笔真实到账的钱却永远记不下来。

**付款方式**（`shop_order.payment_method`：POINTS / BALANCE / CASH）：与 `paid_at` 同生共死（`ck_shop_order_paid_method`），
退款原路退回。V85 按库里已有的事实回填：有 PAID 尝试的是 CASH，否则取钱包里这张单扣款流水的资产类型；说不清的就中止迁移。

**锁顺序**：凡是改订单状态或支付尝试的事务，第一步都锁订单行（`findByIdForUpdate`），再读支付尝试、再动钱包。
发起支付、通知落账、补单、取消、超时回收、积分/余额付款因此在同一张单上排队，不会死锁，
也不会有谁拿着锁之前读到的旧状态把别人的写入盖掉。向通道查单是网络请求，一律在事务外进行，查完才开事务落账。

**数量与价格**：价格必须大于 0（0 元单无法支付），同一规格一次最多 999 件，购物车用同一个上限（`ck_cart_item_quantity`）。

## 店铺处置与售后退款（V86、V87）

**店铺处置留痕**（V86，`commerce.merchant_event`）：平台的暂停、恢复、关店、调整分级各记一行（处置前后的值、处置人、原因），
只追加。暂停与关店必须写原因（`ck_merchant_event_reason` 显式写 `IS NOT NULL`——CHECK 遇到 NULL 算通过）。
处置人不设外键：账号注销了，处置记录也不能跟着没。

**售后单**（V87，`commerce.after_sale`）：买家对一张已付款订单的整单退款请求。没发货只能「仅退款」；
发了货、或确认收货后 7 天内，「仅退款」「退货退款」都行。一张单同时至多一个进行中的售后（`uk_after_sale_order_open`，
部分唯一索引），办结的可以有多个；应用层另限一张单最多申请 3 次。

| 状态 | 含义 | 期限（`due_at`），过了由定时任务推进 |
| --- | --- | --- |
| REQUESTED | 等店主答复 | 48 小时，视为同意 |
| REJECTED | 店主拒绝（必须写原因） | 7 天内买家可申请平台介入，过了关闭 |
| ESCALATED | 等平台裁定 | 无 |
| AWAITING_RETURN | 同意退货，等买家寄回 | 7 天，过了关闭 |
| RETURN_SHIPPED | 买家已寄回 | 10 天，店主不确认视为收到 |
| REFUNDING | 退款中 | 无（现金退款结果不明的等人工核对） |
| REFUNDED / WITHDRAWN / CLOSED | 已退款 / 买家撤回 / 关闭，终态 | — |

同意退货退款时，把店铺的退货地址（`commerce.merchant_return_address`，一家店一份）快照进售后单的
`return_receiver_*` 三列：店铺事后改地址，不改写已经告诉买家的那一份。等寄回、已寄回时必须有退货地址
（`ck_after_sale_awaiting_receiver`），退货地址只有退货退款才有（`ck_after_sale_return_receiver`）——两条合起来就是
「仅退款没有寄回这一步」。店主亲手同意退货必须先填地址；逾期视为同意或平台裁定支持时店铺没有地址，就直接退款、不必寄回。
有售后挡着（等答复、等裁定、退款中）的单不能发货，店主拒绝之后可以发；发货与申请售后都先锁订单行，二者排队。

**退款执行记录**（V87，`commerce.refund`）：退款一律整单原路——积分退积分、余额退余额（钱包流水以退款单号为幂等键），
现金凭那笔收款的通道流水号调易支付退款接口。易支付的退款接口不收我们的退款单号，同一笔钱请求两次通道未必拦得住，所以：

- 调通道**之前**先落一笔 PROCESSING，事务提交之后才调，拿到答复另开事务落结论；
- 结果不明（超时、5xx、报文认不出）记 UNKNOWN，**绝不自动重试**，平台到通道后台按流水号核对后记结论；
- 处理中超过 10 分钟仍无结论的（调通道的途中进程没了）由定时任务改成 UNKNOWN 交人工；
- 同一笔收款至多一笔没失败的退款（`uk_refund_attempt_live`），积分/余额付的单至多一笔没失败的退款
  （`uk_refund_order_wallet_live`）——并发的第二次退款撞在唯一索引上，而不是把钱退两遍。

没能入账的现金（UNAPPLIED）也经这张表退回（`after_sale_id` 为空）：定时任务自动退回**从没发起过退款**的那些，
发起过的（哪怕失败了）一律交人工——失败多半是通道设置问题，自动重试只会一遍遍撞同一堵墙。退成后收款记为 RETURNED。

订单状态加 REFUNDED（钱已整单退回，`paid_at` 与付款方式仍在）；从没发过货就退款的，库存回补。
V57 发货记录的约束漏洞一并补上：「没有承运商、却有运单号与发货时间」原先算成 NULL 被放行。

## 店铺结算与提现（V88、V89）

**结算**（V88）：已完成的单，确认收货过了售后期限（7 天）再留 1 小时余量（各实例时钟有偏差，结算不能与最后一刻的
售后申请撞在一起）、且没有进行中的售后，由每小时一次的定时任务逐单结算，每单独立事务、先锁订单行（与售后申请同一个锁顺序）。

- `shop_order.settled_at`：只有已完成的单能结算（`ck_shop_order_settled`），反过来结算过的单再也变不成 REFUNDED——
  钱已经给了店铺，退款要走线下协商，系统不倒扣。扫描走部分索引 `idx_shop_order_unsettled`（只收已完成未结算的单）。
- `commerce.merchant_settlement`：一张单一行（`uk_merchant_settlement_order`）。余额与现金付的单记成交额、
  **结算那一刻**店铺分级的抽成比例（之后调分级不改写历史）、抽成（四舍五入到分）与所得，所得 = 成交额 − 抽成
  （`ck_merchant_settlement_value`，逐个写 `IS NOT NULL`）；积分付的单不抽成，积分全额记给店主钱包
  （幂等键 `SETTLE:<订单号>`，不与店主自己买东西的扣款键相撞）。外键 RESTRICT：结算是账，店铺与订单都删不掉它。

**收款账户**（V89，`commerce.merchant_payout_account`）：改成一家店一份（店铺 id 作主键）。V51 设计的「多账户 + 默认、
微信收款码」从没有代码用过，库里也没有数据（有就中止迁移）。平台人工打款只需要支付宝（实名 + 账号）或银行卡
（户名 + 卡号 + 开户行，`ck_merchant_payout_account_bank`）。户名与账号一起用应用层密钥加密
（`SecretCipher`，AES-256-GCM，与后台凭据同一套），**用途绑定到店铺**（附加认证数据 `merchant-payout:<店铺 id>`）：
A 店的密文抄到 B 店那一行解不开。另存打码后的账号（只露后四位）给页面显示，列表不需要解密。

**提现**（V89，`commerce.merchant_withdrawal`）：可提现 = 累计结算所得 − 还没办结的与已打款的提现。

| 状态 | 含义 |
| --- | --- |
| REQUESTED | 店主已申请，排队等平台打款；店主还能撤回 |
| PROCESSING | 平台管理员取了收款账户、正在人工转账：店主不能撤回，只有这位管理员能登记打款或驳回 |
| PAID | 已打款，带打款流水号（`ck_merchant_withdrawal_reference`） |
| REJECTED | 驳回，带原因（`ck_merchant_withdrawal_reject_reason`），钱回到可提现 |
| CANCELLED | 店主撤回，钱回到可提现 |

- **防重复打款**：人工转账要几分钟。没有 PROCESSING 这一步，店主在这期间撤回、钱回到可提现、再申请一次，
  同一笔钱就会被打两次；两位管理员各转一次也一样。所以取收款账户明文就是认领（`POST .../payout`，不是 GET），
  认领后只有经办人能登记或驳回。各状态该有、不该有的字段由 `ck_merchant_withdrawal_handler / processing / closed`
  钉住（撤回的没有经办人、也没认领过）。
- **并发**：申请提现先锁店铺行，同一家店的申请排队、后到的看到扣过前一笔的余额；一家店同时至多一笔待处理
  （`uk_merchant_withdrawal_pending`，部分唯一索引，排队与打款中都算）。认领、登记、驳回、撤回先锁提现行。
- **快照**：申请时把收款账户（密文 + 打码 + 开户行）抄进提现单，平台打款看的是申请那一刻的账户，店主事后改账户不影响在途的这一笔。
- **下限**：单笔提现不少于站点设置 `mall_policy.minWithdrawAmount`（缺省 100 元）。
- **审计**：明文每取一次记一行日志（管理员、提现单号）；申请人与经办人不设外键（账号注销了记录也不能跟着没）。
- **换主密钥**：配了上一把密钥时，`PayoutCipherRotation` 在启动时把收款账户与每笔提现快照的密文用新密钥重新加密，
  整批一个事务，任何一行解不开就回滚并让启动失败——不留一半新一半旧、摘掉旧密钥就解不开的数据。
- **通知**：打款与驳回都给申请人发站内通知（`MERCHANT_WITHDRAWAL_PAID / REJECTED`，targetType `WITHDRAWAL`），主事务提交后投递。

## 按店运费（V90）

运费由各店自己设（`commerce.merchant_shipping_policy`，一家店一份，没有这一行就是包邮——上线前的行为）。
全站「默认运费」的设置项从没生效过，与货币符号、积分兑换比例一起从 `mall_policy` 删掉了。

- **按单收、两种计价**：一张订单一份运费。规格可以只收现金、只收积分或都收，现金与积分不能混付，
  所以运费也是两个价：现金（余额、在线支付）付的单收 `fee_amount` 元，积分付的单收 `fee_points` 积分；
  每行都收现金的单才有现金运费，积分同理。商品金额（不含运费）达到 `free_over_amount / free_over_points` 就免。
- **开单即定**：`shop_order.shipping_amount / shipping_points` 是开单那一刻算定的运费，已含在
  `total_amount / total_points` 里（`ck_shop_order_shipping`：不为负、不超过总额）。店铺事后改运费不影响已下的单；
  整单退款连运费一起原路退。
- **报价与下单同一段定价**：`POST /api/commerce/orders/quote` 返回每张单的商品金额、运费、合计与能用什么付，
  与下单走同一段代码（`CheckoutService.price`）——结算弹窗只展示后端给的数，前端不另写运费规则。
- **结算不抽运费**（V88 `merchant_settlement.shipping_amount`）：运费是店铺付给快递的成本，抽成只按
  「成交额 − 运费」算，`ck_merchant_settlement_value` 按同一算式（`round((gross − shipping) × rate, 2)`）核对每一行。
- 运费是卖价的一部分：暂停、关闭的店能看不能改（与改商品同一规则）。商品页经 `GET /api/commerce/storefront/shops/{id}/offers`
  显示（与满减一起，见下节）。

## 促销：限时折扣与满减（V91）

两种促销都接在运费的同一段定价上（`CheckoutService.price`）：店面、购物车显示的，结算报价与下单收的，是同一个数。

- **限时折扣**（`commerce.product_flash_sale`，商品 id 作主键，一件商品至多一个）：在 `[starts_at, ends_at)` 之内，
  这件商品所有规格的现金价与积分价都乘 `discount_rate`（0.10–0.99，四舍五入，至少 0.01 元 / 1 积分），
  折前价成为划线价。一次最长 31 天（`ck_product_flash_sale_window`）——长期降价请直接改价。
  订单行快照的就是折后单价，折扣结束、被删都不影响已下的单。店主改商品看到的仍是原价：拿折后价当原价存回去，
  折扣一结束商品就永久降价了。查询「此刻生效的」按主键取一批再按时间窗过滤（店面一页至多几十件）。
- **满减**（`commerce.spend_discount` + `spend_discount_tier`）：一家店一份，1–5 档「满 X 元减 Y 元」，
  取够得着的最高一档；起止可空（长期）。档位越高减得越多、每档减的少于门槛（`ck_spend_discount_tier_amount` 兜住后者）。
  **只减现金**：现金与积分不能混付，积分付的单不减。门槛按限时折扣之后的商品金额判断。
  档位与表头整份替换：表头带乐观锁版本，两次同时保存只会成功一次，不会混出两份档位。
- **开单即定**：`shop_order.discount_amount` 是开单那一刻算定的满减（`ck_shop_order_discount`：不为负）。
  应付现金 = 商品 − 满减 + 运费；包邮门槛按减过之后的商品金额判断。满减由店铺承担：
  结算的成交额已是减过之后的，抽成仍按「成交额 − 运费」算。整单退款按实付（订单总额）原路退。
- 接口：店主 `PUT/DELETE /api/commerce/merchant/products/{id}/flash-sale`、`PUT/DELETE /api/commerce/merchant/spend-discount`
  （暂停、关闭的店能看不能改）；店面商品带 `flashSale {rate, endsAt}`，店铺的运费与此刻在进行的满减经
  `GET /api/commerce/storefront/shops/{id}/offers` 一次取回（与其余店面接口一样查商城开关）；
  结算报价多了 `discountAmount` 与每行此刻的成交单价 `lines`（弹窗按它写行价，不信页面早先拿到的价）。
- **下单核对买家确认过的金额**：下单请求带 `confirmedTotals`（报价里每张单的 `totalAmount / totalPoints`），
  后端重新定价后逐张核对，张数、店铺、现金与积分有一处对不上就 409 `commerce.order.price_changed`，
  发生在扣库存之前、什么都不动——看完报价后限时折扣恰好开始或结束、店主改了价或运费，不能按新价直接扣款
  （余额与积分支付是当场扣的）。前端收到后重新报价、请买家再确认。幂等键只按「买什么、送到哪」分配，
  不含金额：上一次其实已经下成功、只是响应丢了，重提拿回的是已建的单，而不是按新价再建一批。

## 系统商城：装扮（V92）

平台自营的头像框与头衔（V92 时还有「主题」，V94 起改由用户自己做，见下文 V94），在用户模块的 `decoration` 子域（schema `decoration`），与商户商城分开：
不进订单、不结算、不抽成。用户用钱包里的积分或余额买；余额不够先充值，充值走的仍是商城那条在线支付，
所以两边是同一个钱包（`user.api.WalletPayment`）、同一条收款通道。

- **目录**（`decoration.catalog_item`）：两种装扮共一张表，各自的外观列由 `ck_catalog_item_look` 约束——
  头像框只有 `image_url`（与评价晒图同一口径的地址 CHECK），头衔只有 `title_text + color`。颜色只存小写 `#rrggbb`。积分价、余额价至少一个，各自为正；`duration_days` 空为永久。
  种类建好就不能改：穿戴表按 `(id, kind)` 复合外键引用它（`uk_catalog_item_kind`）。
- **拥有**（`decoration.owned_item`，主键 `(user_id, item_id)`）：限时的到期后这一行保留，续费从「到期与当前较晚者」顺延，
  最多攒到距今 3650 天；永久拥有的不能再买。有人拥有的装扮删不掉（外键 RESTRICT），只能下架。
- **穿戴**（`decoration.equipped_item`，主键 `(user_id, kind)`：每人每种至多一件）：复合外键保证穿的是自己拥有的
  （`fk_equipped_item_owned_item`）、槽位与种类一致（`fk_equipped_item_catalog_item`）。`kind` 在这里看似冗余，
  其实是槽位本身、由外键保证与目录一致。穿着的到期后读时不显示（查询带到期条件），不需要定时任务；续费后自动恢复。
- **购买记录**（`decoration.purchase`）：对账凭证，只增不改。`purchase_no` 是钱包流水的幂等键；
  `uk_purchase_idempotency (user_id, idempotency_key)` 保证同一个 `Idempotency-Key` 只成交一次。
  记下成交时的付法、金额、天数与买完后的到期时刻。有购买记录的账号与装扮都不能被删（RESTRICT）。
- **购买的顺序**：同一个事务里先拿这个人的衣柜锁（事务级咨询锁 `euframe:decoration:wardrobe:{userId}`），
  再查幂等键——同一个键的并发重试排在后面、看见先到的那一笔、原样拿回结果，不扣第二次钱；
  然后按库里的标价扣钱包、写拥有、写购买记录，任何一步失败整笔回滚。买家提交的确认价只用来发现价格变了
  （409 `decoration.price_changed`，一分不扣），从不作为扣款金额。
- **钱包结账与内容通行证共用**：标价、扣款与 `WalletCheckout` 在 ledger 子域，见下一节 V93。
- **读**：别人看到的装扮按页批量取，一次至多 100 人；封禁账号的不返回
  （拼 `AccountStandingSql.inGoodStanding`）。本人与他人的资料接口（`/api/users/me`、`/api/users/{id}`）直接带
  `decorations`，谁看都一样。
- 接口：`GET /api/decorations/shop`、`GET /api/decorations/appearances`（游客可用）；
  `/api/users/me/decorations`（衣柜、`POST /purchases` 必带 `Idempotency-Key`、`PUT /equipped`、`DELETE /equipped/{kind}`）；
  后台 `/api/admin/decorations`（仅 ADMIN；只能删没上架、没人买过的）。

## 内容通行证的购买（V93）

通行证本身仍是 V35 的 `identity.content_access_pass`（一人至多一条未撤销的记录，到期保留原行）。代码从 identity 迁到
用户模块的 `accesspass` 子域并改走出站端口（迁移债务基线 13 → 12）；内容侧照旧只经 `ContentAccessPassQuery` 读有效分级。

- **套餐**（`identity.content_access_pass_plan`）：分级（TEEN / MATURE / ADULT）、天数（空为永久）、积分价 / 余额价、
  是否在售、排序。运营级小数据，按排序读全表，不建列表索引。卖出过的套餐有购买记录引用着（RESTRICT），只能下架。
- **购买记录**（`identity.content_access_pass_purchase`）：只增不改。成交时的分级、天数、实付、这次做了什么
  （`pass_change`：GRANT 新开 / EXTEND 同级续期 / UPGRADE 升级替换）与买完后的到期时刻都快照下来。
  `purchase_no` 是钱包流水的幂等键（业务类型 `CONTENT_PASS_PURCHASE`）；`(user_id, idempotency_key)` 唯一。
- **买下会怎样**只看分级与到期，不看通行证怎么来的（购买、管理员授予、老站迁移一视同仁）：没有或已到期就新开；
  同级从当前到期往后顺延（永久的不再卖，攒不过十年）；低一档不卖（只会降级）；高一档升级、从现在起算——
  手上是永久的只能用永久套餐升级，升级后反而更早到期的要买家在请求里明确同意（`acceptShorterPass`），否则 409 一分不扣。
  用户中心拿到的每一档都带着后端算好的结果，页面不自己推演。
- **年龄**：成人指导与仅限成人只卖给声明已满 18 周岁的人（请求里的 `ageAttested`；表上
  `ck_content_access_pass_purchase_age` 兜底）；资料里填了生日、按业务时区算未满 18 岁的直接拒绝（403），
  用户中心把这几档标成不能买。生日由通行证子域按主键只读 `identity.user_account.birthday` 这一列。
- **锁**：购买、管理员授予与撤销都先拿同一把按用户的事务级咨询锁（`euframe:content-pass:{userId}`），再读当前通行证、
  再查幂等键——并发的同键重试拿回第一次的结果，不同键的两笔各自续上；管理员的调整不会与一次正在进行的购买互相覆盖。
  管理契约的授予从此只认管理员（原先操作人为空即「系统授予」的口子随之关掉）。
- **与装扮共用的钱包结账**：标价 `WalletPrice`、扣款 `WalletCharge`（积分整数、余额按分）、`WalletCheckout`
  （请求标识校验、单号、按资产扣钱包）都在 ledger 子域，装扮与通行证两边用同一份。
- 接口：`GET /api/users/me/content-pass`（自己的通行证 + 每一档买下会怎样）、`POST /api/users/me/content-pass/purchases`
  （必带 `Idempotency-Key` 与确认价）；后台 `/api/admin/content-pass-plans`（仅 ADMIN；只能删没上架、没卖出过的）。

## 用户自己做的主题（V94）

主题是用户自己做的整站外观与布局，只给自己看（别人看他的主页仍是站点默认），在用户模块的 `theme` 子域（schema `theme`）。
V94 同时收掉两样旧东西：装扮里的「主题」种类（`ck_catalog_item_kind` / `ck_catalog_item_look` 只剩头像框与头衔；
迁移前若已上架过主题装扮就报错停下，由人处理那些购买记录），以及 V4 从老站搬来的 `system.theme`（老「主题市场」，
前端从没接过、开发库里一行也没有；它的 token 是「任意变量名 → 任意值」，原样拼进样式表就是注入口子）。

- **一人一行**（`theme.user_theme`，主键 `user_id`，删账号随之删除）：`enabled` 停用时设置留着；
  `settings` 是整份设置的 jsonb 文档，`schema_version` 记录它按哪一版格式写的（与 V51 `merchant_application` 的
  `form_version + extra_fields` 同一思路）。文档总是整份读写、从不按里面的字段查询，所以不拆成列；
  表上只兜住「是个对象、不超过 16 KB」（`ck_user_theme_settings`）。
- **文档里有什么**：配色（几个种子色与对比度）、圆角、字体（只在本机系统字体里挑）、界面大小、整站背景（纯色、渐变、
  前端画好的图案、上传的图片，以及透出程度与虚化），侧栏（入口先后、显隐、进站收起、至多 8 个快捷入口）、顶栏按钮显隐、
  首页（横幅样式与图片、标题，频道先后与显隐、先看哪个，每行几列）。
- **白名单**：每个值由领域记录在构造时校验——颜色只认 `#rrggbb`，图片只认上传接口给出的两种地址形态（与评价晒图、
  头像框同一口径的 `UploadedImageUrls`），文字只当文字、不许控制字符，布局条目是小写标识（认不得的前端忽略），
  快捷入口只认以单个 `/` 开头的站内路径；数值都有上下界。用户写不进一个字符的 CSS、HTML 或脚本，样式由前端按这些值生成。
  请求体直接读成领域记录，校验不过的业务异常由 `GlobalExceptionHandler` 从 JSON 解析异常里拆出来、按 400 与错误标识返回。
- **保存**：整份替换，后保存的为准（主题只有本人在改）；`INSERT … ON CONFLICT (user_id) DO UPDATE` 一条语句完成，
  同一个人第一次保存时并发两次也只会落下一行。读回来再按领域规则校验一遍，读不懂的旧行（规则收紧、格式升级落下的）
  按「没有主题」处理并记日志，绝不让资料接口因为一份主题报错。
- **读**：`/api/users/me` 只在本人看自己时带 `theme`（正在用的那份；停用为空），服务端渲染首屏就套上；
  `/api/users/me/theme`（`GET` 看自己的、停用的也给，`PUT` 整份保存并决定用不用，`DELETE` 删掉回到默认）。

## 旧站上传的文件改走媒体网关（V95）

旧站上传的文件在 R2 桶 `eypabucket` 的 `uploads/` 下，旧站的 `cdn.eqmemory.cn` 只认旧站自己的会话，EUFrame 读不到。
V95 把它们交给 EUFrame 自己的网关 `file.eqmemory.cn`（协议、拒绝规则与密钥见
`infrastructure/cloudflare/media-gateway/README.md`），并把写死的旧地址全部换成站内地址：

- **存储位置 `r2-legacy`**（适配器 `r2-binding`，交付 `worker-gateway`）：只读，不能设为默认上传位置
  （`StorageLocationService` 拒绝）。迁移只写非机密设置；Worker Token Secret 由管理员在后台填，
  没填之前这些文件打不开（签发链接时报配置错误），不会退回到别的取法。已有同名位置时原样保留。
- **资产改挂**：指向 `https://cdn.eqmemory.cn/uploads/` 的 `LEGACY_REMOTE` 资产改挂 `r2-legacy`，存储键按旧站
  Worker 的规则逐字节百分号解码成 R2 对象键。两批导入里同一文件各有一行（`bucket_name` 为 `wordpress` 与空），
  各自保留、`bucket_name` 不动；补建的行都在 `eypabucket` 下，所以唯一约束不受影响。`wordpress` 那批导入时补的
  占位 `provider_object_id`（`'MEDIA:' || id`）一并清掉：网关只按对象键读桶，交付端拒绝带对象 ID 的资产
  （开发库副本上验收时 6102 行全部因此打不开，迁移末尾也核对这一项）。今日头条、必应等外站外链
  仍是 `LEGACY_REMOTE`，按原地址跳转（站外文件本站保护不了）。
- **公开素材 `media_asset.publicly_readable`**：头像、横幅、论坛（帖子与回复正文、封面、预览图）与商城图片不挂在作品下，
  原来的可读性判定（只看作品状态与分级）会把它们全拒掉。标了的资产任何人都能读；挂在受限作品下的资产不标——
  宁可公开处看不到，也不让受限作品的素材绕过分级（迁移时一个都没有，规则仍要守住）。
  `MediaAssetAccessReader.isReadableAt` 的 SQL 先看这一列，再看作品。
- **作品正文用作者自己的资产**：作者再保存时，正文里的站内图必须是本人的（`ReferencedAssets`），所以文章与章节正文
  按（对象, 作者）取作者名下的资产，没有就给作者补一条。需要给两位作者各补同一对象时整份迁移停下（`RAISE`），
  开发库上没有这种情况。`<img>` 里的图按原生规则登记：文章写 `article_asset` 的 `BODY_IMAGE`（位置接在已有的后面），
  章节写 `literature_chapter_image`。
- **改写地址**：整列就是地址的（头像、横幅、封面、预览图数组、商品与 SKU 图、评价图）按地址替换；正文只替换引号里的
  完整属性值，纯文字里提到的旧地址保持原样。商品评价图与装扮目录的地址 CHECK 同时放宽到站内媒体资产地址
  （与 `UploadedImageUrls` 同口径）。作品、帖子与资料的 `updated_at` 不动——内容没变，变的只是同一文件的取法。
- **核对**：迁移末尾数一遍资产与各地址列里剩下的旧地址，不为零就整份回滚。`LegacyMediaGatewayMigrationTest`
  覆盖解码、按作者补资产、正文登记、公开素材与受限作品、引号外的提及不改等情形。

## 站内小图并入统一上传管线（V96）

头像、横幅、帖子与评论配图、商品评价图、店铺头像、装扮图、主题背景原来走单独的 `/api/file/upload`：存哪家由环境变量
`APP_FILE_STORAGE_PROVIDER` 选（本地磁盘或 123 云盘），把完整地址 `/api/uploads/...` 写进业务字段，任何人拿到地址就能直接打开。
这条通道连同 `euframe-storage` 模块一起删掉了；现在所有上传都走 `content.media_upload_session` 这一条分片上传管线，
存进后台「存储位置」里的默认上传位置，业务字段只存 `/api/content/media-assets/{id}/content`。

- **上传用途 `media_upload_session.purpose`**：`WORK`（作品素材，原来的行为）、`PUBLIC_IMAGE`、`PRIVATE_IMAGE`。
  后两种按「站内小图」那一类的上传规则收（只收图片，格式与大小上限比作品素材严），完成时还要读得出宽高、
  单边不超过 12000 像素、总共不超过 4000 万像素（`UploadedMediaInspector`，与原来的上传口一致）。
  `PUBLIC_IMAGE` 存好即是公开素材（`media_asset.publicly_readable`），`PRIVATE_IMAGE` 只有上传者能看（主题只给自己看）。
- **存量数据**：仍是 `/api/uploads/...` 的引用（开发库一条都没有）登记成媒体资产，文件留在原处，挂到只在确有引用时才建的
  存储位置 `legacy-uploads`（本地磁盘，根目录 `./uploads`）；公开处用到的标为公开素材，只出现在主题里的只给本人看；
  装扮目录表里没记上传人，记在最早的管理员名下。123 云盘模式存下的是 123 云盘的 https 直链，属于外站地址，原样保留。
  跳目录之类本来就打不开的地址也原样保留。迁移末尾核对一遍，不为零就整份回滚。
- **CHECK 收紧**：`ck_product_evaluation_image_url`、`ck_catalog_item_image_url` 只认 https 与站内媒体资产地址，
  与 `UploadedImageUrls` 同口径。
- `UnifiedSiteImageUploadMigrationTest` 覆盖头像、横幅、帖子封面/预览/正文、回复（单引号）、评论、店铺头像、装扮图、
  主题背景与跳目录地址。

## 存储位置与媒体资产的命名整理（V97）

- **`system.storage_location`**：删掉 V7 建、V10 改用 `settings_json` / `encrypted_secrets` 后就没人读写的
  `endpoint_origin`、`region`、`bucket_name`、`credential_reference`；主键、唯一约束与 id 序列去掉 V10 改表名前的
  `media_` 前缀；`delivery_mode` 加 CHECK，只认后端 `DeliveryMode` 的 `application-stream`、`provider-presign`、
  `worker-gateway`（原来只靠代码校验）。
- **`content.media_asset` / `media_upload_session`**：`storage_provider` 存的一直是存储位置代码，不是适配器类型，
  改名 `storage_location_code`，长度放宽到与 `location_code` 相同的 64。外链资产的伪位置 `LEGACY_REMOTE` 改成
  `legacy-remote`；早期写进去的大写代码（`S3`、`LOCAL`）转成小写，运行时找位置本来就不分大小写，含义不变。两表都加
  位置代码格式 CHECK（与 `ck_storage_location_code` 同一规则），转完仍不合规则的列出来报错，不替人猜。
- **`bucket_name` 不动**：旧站导入时同一个文件可能登记了两条资产（一条的 `bucket_name` 记成 `wordpress`），
  唯一键 `(storage_location_code, bucket_name, storage_key)` 正靠它区分（开发库里有 1153 个这样的文件）。
  合并重复登记要改正文、封面等处的引用，另行处理后再删这列。
- **不加从资产表到位置表的外键**，理由见 [取舍文档](POLICY_AND_ARCHITECTURE_DECISIONS.md)。
- Java 里同步改名：`MediaAsset.storageLocationCode()`、`ProviderDescriptor.locationCode()`；伪位置用
  `MediaAsset.EXTERNAL_LINK_LOCATION` / `isExternalLink()`，不再在各处比较字符串。
- `StorageLocationNamingMigrationTest` 覆盖改名、大小写转换、保留的重复登记、删掉的列、约束与序列名、新 CHECK。

## 旧站头像的修复（V98）

用户报「有些头像和 hero 图不显示」后查清：**不是 V95 迁移漏了**。老站自己的核对报告
（`C:/phpstudy_pro/WWW/v4.eqmemory.cn/artifacts/r2-migration-audit/REPORT.md`）写明七牛 → R2 是 1:1 全量搬的，
`uploads/` 19048 个对象全部存在、大小一致，所以「桶里没有」= 老站历史上删过这个文件。
开发库里 670 个头像中有 43 个指向桶里不存在的对象，分两类：

- **5 个**：用户在老站换过头像，库里还是导入时的旧值（如 `LUMO_Xu`）。老站当前用的对象在桶里，
  V98 把它登记成 `r2-legacy` 资产（`publicly_readable`、归属给引用它的用户），并把 `user_account.avatar` 指过去。
- **38 个**：老站自己的页面上也是 404（实机验过 `author/121`、`/148`、`/398`），文件确实早就丢了。
  V98 把头像**置空**，前端与接口对空头像都有默认样式（`ProfileHero` / `UserMenu` 的 `v-if` 分支）；
  留着一个取不到的对象键只会得到空白头像，并且每次访问都白跑一次网关。

资产行本身不删（作品、论坛、商城、评论里可能还引用着），`updated_at` 也只在改动的那几行上动。
认人的依据是老站导出 `db-export/2026-08-29/old_wp_26_10_14.sql` 里 `zib_other_data` 的 `custom_avatar`，
按用户名对上（`external_account` 只保留了 QQ 的绑定，老站用户号没有全量保留）。

**不在本次范围**：10 个被已发布作品引用的素材（视频/字幕/游戏包），要先确认七牛或别处还有没有原件。
`LegacyAvatarRepairMigrationTest` 覆盖两类处理、不误伤别的字段，以及在开发库上预演过的 38 行名单。

### 封面（hero 横幅）的修复（V99）

与 V98 同源的另一半：V98 只做了头像，用户随即报「247 的 hero 还显示不出来」。开发库里 238 个封面有 10 个
指向桶里不存在的对象，做法与头像完全一致——**1 个**老站换过封面（就是 `LUMO_Xu`，新文件
`uploads/2026/08/20260816042042708-1.jpg` 在桶里）登记新对象并改指向；**9 个**老站自己也取不到的置空，
前端 `ProfileHero` 对空封面有默认底色。`LegacyCoverRepairMigrationTest` 覆盖这两条与「不动头像、不动别的用户」。

## 统一 S3 / R2 存储接入（V101）

R2 导入资源与新上传统一使用 `s3` 适配器，`worker-gateway` 只是一种交付方式；不再安装独立的
`r2-binding` 适配器。上文 V95–V99 保留为已执行迁移的历史记录，不代表当前存储模块仍区分导入来源。

- 未配置凭据且没有资产、上传会话引用的历史占位位置会删除，新安装只保留通用的本地位置。
- 其余历史位置改用 `s3`，保留位置代码、对象路径、交付设置及密文；缺少的 Endpoint、S3 访问凭据可在后台补齐。
- 已有目标字段不能直接换成另一个桶或端点，以免原文件失联；尚未配置的字段可以补齐，名称、凭据、交付设置可以更新。
- 本部署的两个位置已在备份、同桶与签名校验、唯一键冲突检查后合并为 `r2-primary`，只更新存储位置引用，
  资产 ID 与内容引用保持不变；没有搬动或删除桶内对象。该实例数据整理脚本位于工作区 artifacts，不是 CMS 的固定配置。
- `UnifiedS3StorageMigrationTest` 覆盖无引用占位清理、已有资产与上传会话的保留，以及密文和对象路径不变。

## 派生表由触发器维护

`content.article_media` 是「这篇文章引用了哪些媒体」的物化索引，由 9 个 `trg_sync_media_*`
触发器在同事务维护，保证任何写入路径（含后台修订、导入、迁移）都不会漏同步。

**新增一种作品类型时**：加扩展表 → 加 `MediaSourceKind` 枚举值 → 加同名约定的触发器
（`trg_sync_media_<小写枚举名>`）。`MediaSourceKindTriggerContractTest` 会在漏加时失败，
两个方向都检查——不要改测试来迁就实现。
