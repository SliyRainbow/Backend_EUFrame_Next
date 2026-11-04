# 模块边界基线与变更规则

生效：2026-09-16。此文件规定当前开发基线；改变业务所有权、依赖方向或一致性边界需要修改决策、契约和测试。日常实现选择在既定边界内自行完成，不为每个类设审批流程。

## 1. 部署与编译结构

继续采用一个 Spring Boot 进程的模块化单体和一个 Nuxt SSR 应用。Maven 模块以 module-boundaries.json 登记的为准，不再按品类、页面或“领域对象数量”继续拆分；不合并有独立数据所有权的身份、钱包、内容、论坛等责任。

构建边界由 euframe-server/src/test/resources/architecture/module-boundaries.json 登记；MavenModuleBoundariesTest 检查模块集合、模块目录、生产依赖白名单、契约只依赖契约/共享层、测试设施只能进入 test scope。删除不再需要的依赖允许直接实施，新增依赖须同时说明调用场景与所属边界，禁止仅更新白名单让检查变绿。

| 分组 | 模块 | 职责与结构 |
| --- | --- | --- |
| 发布与资源 | content | article 为所有权/发布状态/乐观版本根；品类组成、分类、署名、媒体应用用例在模块内协作。复杂写用例采用端口适配器；批量 JDBC 查询投影独立优化 |
| 社区 | forum | 板块、主题、回复、投票与版主规则；短事务、原子 SQL、按规则复用策略对象。奖励/通知按已确认的提交后尽力语义执行 |
| 互动与收藏 | interaction、collection | 前者拥有点赞/评论事实，后者拥有收藏组织。薄用例和 SQL 原子约束合适，不造空聚合 |
| 推荐 | recommendation | 拥有浏览历史、推荐隐私开关、不感兴趣（作品/作者/标签）、兴趣引导选项与用户选的兴趣（recommendation schema）；画像、召回、排序、重排按请求现算，会话（带每条的推荐理由）、曝光与点击去重放 Redis，详情页相关推荐按作品缓存；首页推荐的线上指标只存按天按理由的聚合计数（recommendation.home_feed_daily_stat）。点赞、评论、收藏、关注、作品特征与标题、标签与同义词一律经各模块契约读取，不复制成行为日志；这几样一变，interaction（`EngagementChangePort`）、collection（`CollectionChangePort`）、user（`FollowChangePort`）各自的出站端口经组合根的 `RecommendationSignalAdapter` 作废他暂存的推荐——那几个模块都不依赖推荐模块。模块内 engine 依赖 history/privacy/feedback/interest，反向不允许（ArchitectureRulesTest 守切片无环）；recommendation-contract 只放后台要用的用例（兴趣选项、推荐效果 `HomeFeedMetricsQuery`） |
| 用户 | user | identity 负责账号/会话/关注；growth 负责成长规则/经验；ledger 负责余额/流水。不相互复制账号资料，不等同于完整商城资金总账 |
| 治理 | moderation | 举报、处罚、目标解析与审计；不会因对象被举报而转移其业务所有权 |
| 通信 | message | chat、notification、danmaku、realtime 各有自己的用例和生命周期；投递实现不定义作品访问权限或财务事实 |
| 平台设置 | system | 配置、存储位置与密钥；用例保护并发、不可变字段和密钥生命周期，不作为杂项业务容器 |
| 组合入口 | admin、search、feed、server | 管理端组合已授权用例；search 汇总可见查询结果；feed 合并关注动态；server 接线、运行配置与迁移。不得放入新的内容/资金规则 |
| 基础设施 | core、security、storage-contract、storage-adapter | core 只放已有跨域稳定协议；security 处理凭据/信任；storage-contract 提供统一存储协议；storage-adapter 实现厂商协议与恢复 |
| 契约与测试 | 各模块的 contract、testkit | 契约不暴露 JPA/Servlet/SDK；testkit 只为测试共享容器/快照，不进入运行包 |

角色和主键必须表达业务事实，不能用表名或模块名替代权限判断。原创与整理搬运统一为创作者；contributor/credit 是内容元数据，不是登录或编辑授权主体。

## 2. 内容业务的固定归属

- 五类作品共用发布、审核、所有权、媒体引用与分类约束。视频分集/字幕、音乐曲目/歌词、图集图片、文学章节关系、游戏版本（资源文件与网盘链接）是品类组成，不各自创建 Maven 模块。
- article.author_id 是编辑所有权，媒体 asset 是文件身份，子项 ID 是内容单元身份，署名是来源/角色信息，四者不得混用。
- 专辑、小说、季/系列、游戏发行版分别按业务生命周期设计。不用一个多态 parent_type/parent_id 表包揽所有关系、牺牲数据库外键和约束。
- 序列、列表、草稿都是模型载体；仅当规则保护自身状态且被多个用例需要时引入有行为值对象/聚合。简单投影和事务脚本保留简洁形式。
- 媒体上传/检查/登记/补偿继续通过已有端口组织。只有生命周期、测试及依赖已经可以独立演进时再评估物理拆分。上传的格式与大小规则由 system 的 upload_policy 提供，content 与 storage 只经 core 的 RuntimeSettingsProvider 读取，不依赖 system；格式目录 UploadCategory 放在 core，加格式要先补内容核验（MediaUploadCategoriesTest 按每种格式的真实文件头校验目录与核验一致）。
- 库中已有读取结构不表示创作功能完成。当前投稿命令开放五类作品（按品类的内容校验器 `*ContentPreparer` 与写入器 `Jdbc*ContentWriter`，密封类型分派）；游戏的网盘地址与提取码只经单独的发放接口给登录读者（`RevealGameDownloadLinkUseCase`）。小说的章节是作品命令的一部分，随作品一起保存、提交、审核；读者按章阅读走 content 内部的 `ReadLiteratureChapterUseCase`（作者编辑时按章取正文也在这里）。已发布作品的修改存进作品修订稿（`ArticleRevisionPort`），线上版本不动，审核通过才替换。后台审核台的读取 `ContentReviewQuery` 与处置 `ManageContentUseCase`（审核、下架退回、删除、审核员修订）都在 content-contract，由 admin 组合（EDITOR 即可）；审核台用的作品详情视图 `ContentArticleDetailView` 也因此放在 contract。审的是作品本身还是修订稿、小说要有章节才能通过，这些判定留在 content 的用例里，不在 admin；结论经 `ContentReviewNotificationPort` 发站内通知，由 server 桥接到 message 模块，content 不依赖 message。完整署名编辑展示仍在业务待办中。
- 后台评论管理 `ModerateCommentsUseCase`（列表、删除）在 interaction-contract，由 admin 组合（EDITOR 即可）；删根评论连带回复、评论数递减、给作者发附原因的通知（经 `CommentNotificationPort`，actor 为空即系统通知），这些规则留在 interaction，不在 admin。举报中心顺手处置被举报的评论、帖子、回复时，前端调用的仍是各自模块的管理端点，moderation 不反向依赖 interaction / forum。

## 3. 数据与一致性

同一数据库事务内，事实、关联和要求强一致的缓存版本共同提交。缓存不是权限或会话权威；队列不是数据库提交的替代品。外部 I/O 用持久工作、幂等、租约和恢复策略处理，不在长事务里等待上传。

新表先确定关系基数、真实外键、唯一性与删除策略；字段/索引按查询条件和排序设计。不要按显示名合并身份，不以 JSON 替代需要查询和约束的关系，不复制可推导金额或权限事实。

content.article_stat 的跨域列维护、媒体登记触发器，以及对 identity.user_account.status 的只读依赖为已登记共享契约。后者的判定只写在 user-contract 的 AccountStandingSql：content（作品可见）、forum（帖子与楼层）、interaction（作品评论）、message（弹幕）按它屏蔽封禁账号的内容，interaction 为此依赖 user-contract、只用这一个 SQL 片段，不读账号资料；变更必须覆盖实际原子性和回滚。迁移必须验证旧数据升级、缺省值、读写兼容、稳定子项 ID，以及失败回滚；不删已执行迁移。

## 4. Nuxt 目录与状态边界

现有目录固定为当前基线，不创建第二份内容 API 或第三套状态入口：

| 位置 | 可承担的工作 | 不得承担的工作 |
| --- | --- | --- |
| app/pages | 路由参数、SEO、SSR/客户端加载策略、组合页面 | 数据库式业务规则、重复字段转换、长期连接 |
| app/components | 展示、交互事件、组件局部状态 | 第二份认证协议、缓存权威、测试演示数据 |
| app/composables | 请求协调、页面状态、生命周期、领域交互 | 与页面无关的通用数据模型、跨请求的私人单例 |
| features/content/api/model/presentation/realtime | 内容传输、纯类型/规则、展示映射、实时协议 | 模型运行网络请求或 Vue/Pinia 状态，传输依赖 UI 组件 |
| app/services/领域 | 非 content 的既有传输模块 | 同一端点在 feature 与 service 双份实现 |
| app/runtime、stores | 生命周期明确的浏览器资源与可序列化共享状态 | SSR 全局用户对象、长期 JWT、不能清理的 socket/observer |
| tests/fixtures、tests/mocks | 合成数据、替身、测试重置 | 被 app/server 导入或随 public 公开发布 |

ESLint 约束传输/模型不能引用 UI 状态，生产不能引用 tests/target/.tools，模型不能运行 Vue/Pinia/传输。针对规则本身的反例测试验证禁止边确实被拒绝。SSR 私有读取使用当前请求 fetcher；异步保存要处理迟到响应、账号切换、服务器生成的子项 ID。

组件按业务和职责命名；只有确实复用的稳定行为才抽公共层。避免为“统一风格”将每个几行用例包装成多个接口，也不以过度通用 Base/Manager/Helper 隐藏状态与权限。

## 5. 已知迁移例外

- admin 直接依赖 system 是登记的例外；新增资金/发布/商户规则不能借这个入口落在管理 Controller。
- user/message 目前 13 个顶层应用类直接引用适配器，共 77 条已登记边。类名单和具体边均受 ArchUnit 门禁保护；允许减少，禁止在原例外类内悄悄新增。notification 已完成持久化/事件端口化，应用投影不再依赖 Web DTO；不得重新引入 JDBC、Web 或 realtime 实现依赖。
- identity → growth/ledger 的既有方向保留，子域无环检查持续生效。端口迁移以降低真实变化耦合为目的，不以领域对象数量为验收。
- V96 起站内小图和作品素材共用媒体上传与存储协议，旧 StorageService/FileController 已退役；历史资源仍通过正式媒体交付链路访问。
- 测试快照生成、容量测试、临时库恢复、浏览器夹具是验证工具；不属于应删除的测试残留。生成的历史报告和一次性验证包可以清理。

## 6. 允许恢复业务开发的标准

边界、权限、数据不变量、失败语义和测试均明确的新功能可以在此基线上开发；并非要求先把全项目改成一种模型或零依赖。恢复开发不表示生产容量/故障恢复已通过。

触及商户/订单/支付时另立 commerce 设计，先明确商户成员逐对象权限、订单快照、支付幂等、退款/结算与对账，不复用作品表或现有钱包假装交易系统已齐备。影响可见性、资金、密钥、媒体所有权的变更必须带真实持久化/并发或故障验证。
