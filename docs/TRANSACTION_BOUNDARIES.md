# 事务与依赖边界审计

本次审计对象为 B31：读取用例的事务边界、缓存代理顺序、自调用以及远端 I/O。下表描述实际责任归属，不能仅按方法名是否以 get/list 开头决定事务类型。

## 数据库读取

| 模块 | 读取入口 | 事务归属 |
| --- | --- | --- |
| user.identity | 公开资料、本人资料 | UserService 两个聚合入口显式只读 REPEATABLE_READ；本人资料内部调用公开资料时沿用外层事务 |
| user.identity | 账号目录、关注关系、关注/粉丝分页、通行证、后台账号 | IdentityAccountDirectoryService 类级只读；其余相应用例方法只读 |
| user.growth / ledger | 等级规则、成长统计、签到日历、账户快照、钱包与流水 | 各用例方法只读；UserService.getWalletHistory 委托 UserWalletService.getHistory，复用后者的边界 |
| content | 详情、feed、搜索、创作统计、素材目录、分类 | 对应 QueryService/TaxonomyCatalogService 方法只读；作者批量查询经 user-contract |
| content | 小说章节：读者读一章、作者编辑时按章取正文 | LiteratureChapterQueryService 只读；章节正文不进缓存，读者读一章带着前后章 id 一条语句取完 |
| content | 作者的编辑器载入（有修订稿时载入修订稿）、后台待审队列、审核台、审核台按章取正文 | ContentArticleDetailQueryService.getEditableDetail、ContentReviewQueryService 只读；待审队列是送审作品与送审修订稿的并集，一条语句分页 |
| forum | 板块、主题列表、相关主题、作者/收藏列表、回复分页、管理列表、版主管理查询、评分统计、搜索 | 各用例方法只读；ForumModerationService 的三个管理读取入口也覆盖直接调用 |
| interaction / collection | 评论分页、用户评论、点赞/收藏状态 | 各用例方法只读；写入另由 JDBC 适配器的原子语句/写事务负责 |
| interaction | 后台评论管理列表 | CommentModerationService.list 只读；作者与删除人的名字经 CommentAuthorDirectoryPort 批量补上 |
| moderation | 举报列表/汇总、禁言查询/历史 | ReportService 与 UserSanctionService 只读方法；目标解析器加入调用者已有事务 |
| message | 私信列表、通知列表/计数、弹幕历史分页 | MessageService / NotificationService / VideoEpisodeDanmakuService 各读取入口只读 |
| system | 存储位置、配置读取 | 对应服务方法只读；配置缓存缺失才进入 SysConfigService.getConfig 的只读事务 |
| admin | 后台页面读取、仪表盘聚合 | 薄委托沿用下层用例，已存在的外层 REQUIRED 与下层共用事务，不创建嵌套物理事务 |
| search | 跨域搜索总览/建议/分类结果 | 各 contract 提供者各自承担读取事务；总览允许不同类别来自不同语句快照，未宣称跨域原子快照 |

除明确声明 REPEATABLE_READ 的资料聚合外，默认隔离级别仍为 PostgreSQL READ COMMITTED：同一事务的两条 SELECT 可以看到不同的已提交数据。只读事务是执行提示和写入限制，不能替代隔离级别、版本校验或锁。

入口加入已有写事务时，REQUIRED 会沿用外层事务；不能指望内部只读注解把写事务改成只读或提高隔离级别。订单、库存、支付等未来业务必须按不变量另行设计，不能照搬展示统计的口径。

## 缓存和无数据库工作

EuframeApplication 的缓存 advice 顺序早于事务 advice。命中缓存时直接返回；缺失时执行只读数据库事务。RuntimeSettingsProviderImpl、SystemSettingsService、ViewerContentRatingService 负责组合缓存结果和授权投影，不在外层提前占用数据库连接。数据库异常的安全降级仍由原有策略处理。

字符串净化、展示映射、内存存储适配器目录不创建数据库事务。SocketStatsService 只操作 Redis，使用 Redis 自身的原子能力；添加关系数据库事务不会保护 Redis 操作。

## 具有写入或 I/O 副作用的入口

通知应用通过 NotificationPersistencePort 与 NotificationEventPort 协作；record 保持 REQUIRES_NEW，JDBC 通知事实与 outbox 插入在同一事务，失败共同回滚。论坛/评论桥接在主提交后调用。出站适配器的写操作要求现有事务，不能把投递端口改为同步 broker I/O 或异步逃逸事务。

| 入口 | 处理 |
| --- | --- |
| ForumTopicService.getTopic | 读取成功后写浏览去重与计数，使用普通写事务；任一步失败均回滚，不能标为只读 |
| ForumTopicService.acceptReply 三参数重载 | 外部调用此重载时也声明写事务，避免自调用四参数重载绕过代理 |
| MediaUploadService.listParts | 请求远端分片清单并写回本地分片记录；远端调用不包数据库长事务，replaceParts 在适配器中独立完成写入 |
| MediaUploadService.getSession | 单次委托 JdbcMediaUploadSessionAdapter.get 的短只读事务 |
| 创建/更新作品 | 创建入口或更新适配器持有写事务，校验、聚合写入与版本约束按既有实现执行 |
| 编辑作品（含小说章节） | UpdateContentArticleService.update 一个写事务：已发布作品的保存与送审写进修订稿（按作品版本号条件更新，版本号 + 1），其余直接写作品；章节只动变了的行，作品字数与阅读时长在同一事务按全部章节汇总 |
| 放弃修订稿、删除作品 | UpdateContentArticleService.discardRevision、DeleteContentArticleService.delete 各一个写事务，都按作品版本号条件更新；删除是软删除并连带删掉修订稿 |
| 审核、下架退回、删除、审核员修订 | ContentAdministrationService 每个动作一个写事务：先核对审核员看到的版本 → 修订稿通过时由 ArticleRevisionApplier 以作者身份重跑写入校验并写到作品上、删掉修订稿 → 写审核事件；作者通知经 AfterCommitSideEffects 在提交后发出，通知失败不回滚审核 |
| 章节的派生数据 | 媒体注册表与 `content-article` 缓存版本由章节表上的触发器在同一事务维护 |
| 后台删除评论 | CommentModerationService.delete 一个写事务：一条语句先 FOR UPDATE 锁住根评论与它的回复、记下原状态，再一起软删除，作品评论数只减原本可见的那几条；并发删同一条时后到的什么也删不到，报 409。提交后作废该作品的详情缓存（带着评论数），作者通知经 AfterCommitSideEffects 在提交后发出 |
| StorageLocationService.testConnection | NOT_SUPPORTED 暂停调用者事务；配置查询由 Repository 的短只读事务完成，厂商网络测试及关闭客户端在事务外执行 |
| QqOAuthService.callback / bind | 网络交换不能纳入关系数据库长事务；现有 bind 等写路径的独立审查仍属于身份域重构范围 |
| Outbox | enqueue 与业务写入同事务；claim、完成、重试是短数据库事务；RabbitMQ 发送和确认等待在数据库事务外 |
| 维护任务 | 通过 core 的 ScheduledTaskRunner 契约调用 Redis 租约实现；Redis 租约不提供数据库事务，也不保证恰好一次 |

NOT_SUPPORTED 暂停已有事务，不会提前提交或释放调用者已经持有的连接；远端操作的上层调用者也应避免在调用前开启长事务。

## 测试证据与维护

- UserProfileTransactionIntegrationTest：真实 PostgreSQL 两连接并发提交，资料读取仍使用同一可重复读快照，并检查数据库只读状态。
- ReadTransactionIntegrationTest：通过 Spring 缓存及事务代理调用真实服务，确认配置缓存命中不新增数据库事务。
- RealtimeOutboxPersistenceIntegrationTest：认领互斥、过期恢复、旧尝试不能覆盖新尝试、失败重试时间。
- TaskSchedulingConfigurationTest：outbox 阻塞时维护线程仍可运行；独立的 broker scheduler 不参与 outbox 调度。
- JdbcCommentModerationIntegrationTest：真实 PostgreSQL 上验删根评论连同回复、评论数只减原本可见的、重复删除不重复递减，删除信息只能落在已删除的评论上。
- LiteraturePersistenceIntegrationTest：真实 PostgreSQL 上验章节随作品写入只动变了的行（xmin 不变）、改顺序与标题、作品字数汇总；修订稿保存与生效、待审队列的并集与顺序、下架退回把送审的修订稿退回草稿、删除连带修订稿。审核动作与版本冲突的判定由 ContentAdministrationServiceTest、UpdateContentArticleServiceTest、ArticleRevisionApplierTest 覆盖。

新增读取或修改事务注解时，同步更新此表。需要验证的是提交/回滚、隔离、代理及 I/O 边界，纯 Mockito 调用成功不能证明事务语义成立。

## 2026-09-15 复核补充

| 路径 | 当前边界与明确限制 |
| --- | --- |
| RefreshSessionService.rotate | 账号 FOR UPDATE → 会话 FOR UPDATE → 同族新行/撤销；版本和封禁校验在同事务；盗用撤销用 noRollbackFor(BusinessException) 保留提交 |
| 退出登录 | 刷新 Cookie 或已验证 sid 撤销会话族；数据库/Redis 故障回 503，不伪装成功；两存储间没有分布式原子提交 |
| 过期会话清理 | Repository 自带事务，每批最多 1000 行、每轮最多 10 批，从没有前驱的链首删，保留 FK/CHECK；未轮换的过期行也回收 |
| 私信发送/批量已读 | 应用用例事务内取得同一对话 advisory lock；先锁后分配 ID；已读 UPDATE RETURNING 与 outbox 同事务 |
| 主题保存（user.theme） | 每人一行，`INSERT … ON CONFLICT (user_id) DO UPDATE` 整份替换，后保存的为准；不需要咨询锁 |
| 禁言续期/撤销 | 目标用户 advisory lock 覆盖撤旧建新，避免并发多条活跃记录；批量状态查询无写事务 |
| 论坛回复/评论 | 本地写入和计数由用例事务保护；组合根奖励/通知注册提交后回调，不纳入主流程强一致 |
| AfterCommitSideEffects | 主事务提交后，独立事务执行；catch 在 TransactionTemplate 外，覆盖提交失败；无主事务直接执行；进程崩溃可能丢副作用 |
| 媒体完成 | 厂商完成与检查在事务外，数据库登记为短事务；登记后恢复日志确认失败不能删除资产；数据库状态无法确认时不得破坏性补偿 |

原文“ForumGrowthAdapter 的 REQUIRES_NEW 方法内部 catch 可以隔离全部异常”不成立，事务代理的提交异常发生在方法返回后。本轮改为完整事务外捕获。奖励失败影响社区体验但不会使已提交帖子消失；若奖励必须可靠，使用持久 outbox，不能扩展当前尽力回调为资金交易机制。

相关真实 PostgreSQL 证据：RefreshSessionPersistenceIntegrationTest、ThemeQuotaIntegrationTest、ConversationReadIntegrationTest、ModerationPersistenceIntegrationTest、ForumReplyTransactionIntegrationTest、AfterCommitSideEffectsTest。SessionHttpIntegrationTest 额外通过完整 Spring 容器和真实 HTTP/STOMP 验证代理实际接线。
