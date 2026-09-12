# 事务与依赖边界审计

本次审计对象为 B31：读取用例的事务边界、缓存代理顺序、自调用以及远端 I/O。下表描述实际责任归属，不能仅按方法名是否以 get/list 开头决定事务类型。

## 数据库读取

| 模块 | 读取入口 | 事务归属 |
| --- | --- | --- |
| user.identity | 公开资料、本人资料 | UserService 两个聚合入口显式只读 REPEATABLE_READ；本人资料内部调用公开资料时沿用外层事务 |
| user.identity | 账号目录、关注关系、关注/粉丝分页、通行证、后台账号 | IdentityAccountDirectoryService 类级只读；其余相应用例方法只读 |
| user.growth / ledger | 等级规则、成长统计、签到日历、账户快照、钱包与流水 | 各用例方法只读；UserService.getWalletHistory 委托 UserWalletService.getHistory，复用后者的边界 |
| content | 详情、feed、搜索、创作统计、素材目录、分类 | 对应 QueryService/TaxonomyCatalogService 方法只读；作者批量查询经 user-contract |
| forum | 板块、主题列表、相关主题、作者/收藏列表、回复分页、管理列表、版主管理查询、评分统计、搜索 | 各用例方法只读；ForumModerationService 的三个管理读取入口也覆盖直接调用 |
| interaction / collection | 评论分页、用户评论、点赞/收藏状态 | 各用例方法只读；写入另由 JDBC 适配器的原子语句/写事务负责 |
| moderation | 举报列表/汇总、禁言查询/历史 | ReportService 与 UserSanctionService 只读方法；目标解析器加入调用者已有事务 |
| message | 私信列表、通知列表/计数、弹幕历史分页 | MessageService / NotificationService / VideoEpisodeDanmakuService 各读取入口只读 |
| system | 主题、存储位置、配置读取 | 对应服务方法只读；配置缓存缺失才进入 SysConfigService.getConfig 的只读事务 |
| admin | 后台页面读取、仪表盘聚合 | 薄委托沿用下层用例，已存在的外层 REQUIRED 与下层共用事务，不创建嵌套物理事务 |
| search | 跨域搜索总览/建议/分类结果 | 各 contract 提供者各自承担读取事务；总览允许不同类别来自不同语句快照，未宣称跨域原子快照 |

除明确声明 REPEATABLE_READ 的资料聚合外，默认隔离级别仍为 PostgreSQL READ COMMITTED：同一事务的两条 SELECT 可以看到不同的已提交数据。只读事务是执行提示和写入限制，不能替代隔离级别、版本校验或锁。

入口加入已有写事务时，REQUIRED 会沿用外层事务；不能指望内部只读注解把写事务改成只读或提高隔离级别。订单、库存、支付等未来业务必须按不变量另行设计，不能照搬展示统计的口径。

## 缓存和无数据库工作

EuframeApplication 的缓存 advice 顺序早于事务 advice。命中缓存时直接返回；缺失时执行只读数据库事务。RuntimeSettingsProviderImpl、SystemSettingsService、ViewerContentRatingService 负责组合缓存结果和授权投影，不在外层提前占用数据库连接。数据库异常的安全降级仍由原有策略处理。

字符串净化、展示映射、内存存储适配器目录不创建数据库事务。SocketStatsService 只操作 Redis，使用 Redis 自身的原子能力；添加关系数据库事务不会保护 Redis 操作。

## 具有写入或 I/O 副作用的入口

| 入口 | 处理 |
| --- | --- |
| ForumTopicService.getTopic | 读取成功后写浏览去重与计数，使用普通写事务；任一步失败均回滚，不能标为只读 |
| ForumTopicService.acceptReply 三参数重载 | 外部调用此重载时也声明写事务，避免自调用四参数重载绕过代理 |
| MediaUploadService.listParts | 请求远端分片清单并写回本地分片记录；远端调用不包数据库长事务，replaceParts 在适配器中独立完成写入 |
| MediaUploadService.getSession | 单次委托 JdbcMediaUploadSessionAdapter.get 的短只读事务 |
| 创建/更新作品 | 创建入口或更新适配器持有写事务，校验、聚合写入与版本约束按既有实现执行 |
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

新增读取或修改事务注解时，同步更新此表。需要验证的是提交/回滚、隔离、代理及 I/O 边界，纯 Mockito 调用成功不能证明事务语义成立。
