# EUFrame 架构缺陷核对与修复台账

更新日期：2026-09-14。后端 Java 21 / Spring Boot 3.5.16，21 个 Maven 子模块（含 server，连父 POM 的 reactor 为 22 项）；前端 Nuxt 4；数据库迁移 V1–V41。

本报告以代码和实际执行为依据。历史诊断和修复证据可通过 Git 历史追溯。表内“已修”表示所列缺陷范围闭环，不表示系统已经通过企业级容量、安全或可用性认证。

## 当前结论

系统是模块化单体。content、forum、interaction、collection、moderation 采用端口与适配器结构；user/message 的其他应用逻辑仍存在直接依赖 Web DTO 和持久化实现的情况。ArchUnit 覆盖已规定的边界，未把未迁移模块视为全部合规。管理端 Controller 已有方法级授权，但业务对象归属、字段权限、会话撤销仍需由各用例保证。

64 个条目：**已修 39、部分完成 0、待处理 25**，剩余后端 13（含扫描新增 B37/B39/B40/B41/B42）、前端 9（含新增 F16）、工程运维 3。本批关闭 B6 的端到端缺口与 B38；台账外新增 B37–B42/F16 来自全局缺陷扫描（IDOR、注入、并发、前端契约四个面未发现新问题）。待处理项包含需要性能基线或进一步核实的维护事项，不应全部视为已证实漏洞。

## 本轮修复与发现

- **B6 会话生命周期（本轮主项）**：新增 `identity.auth_session`（V41）与刷新令牌会话机制。登录/QQ 绑定/QQ 回调签发“selector.verifier”刷新令牌（HttpOnly cookie `euframe_refresh`，path=/api/auth），`POST /api/auth/refresh` 一次性轮换并重写双 cookie；旧令牌重用或 verifier 不匹配即撤销整个 family（盗用响应），logout 撤销 family 而非单 jti，改密/封禁经 token_version 前进终止刷新资格。撤销走 `noRollbackFor(BusinessException)` 提交（拒绝是业务结果，撤销必须活过异常回滚）。过期信号闭环（自主复查补充修复）：过滤器区分「签名有效但过期」与无效令牌——前者设请求属性继续按游客放行，`ExpiredTokenAwareEntryPoint` 对受保护 URL 返回 401+40101、其余未认证维持历史 403；`/api/auth/logout` 改匿名可达（否则过期会话无法撤销 family，残活最长 30 天）；非 HttpOnly 提示 cookie `euframe_session_hint` 与刷新令牌同寿命，客户端 boot 时「SSR 匿名 + 有提示」先静默刷新再取会话，刷新被拒的响应同时清除提示 cookie。前端：`refresh-coordinator` 单飞刷新 + 请求重放恰好一次 + BroadcastChannel 跨标签代次广播；`unwrap` 工厂形态接入重放，成功恢复不触发全局 401 登出。已轮换且过保留窗的会话行由每日清理任务物理删除。限制：refresh 端点限流 30 次/分/IP；多数既有服务的 unwrap 仍为 promise 形态（40101 时 toast 提示但不重放，重放迁移归入 F16）；浏览器级 E2E 待补。
- **B10 净化器**：三个富文本净化器的 URL 规则收口到 core 的 `SafeHtmlUrls`：链接允许 http/https/mailto 与站内相对地址（拒绝协议相对 `//host`），图片允许 http/https 与相对地址且一律拒绝 svg/svgz，URL 含控制字符/空白/反斜杠即判非法；非法链接摊平为纯文本、非法图片移除并保留 alt，存活链接/图片统一出站加固（target/rel、loading/decoding/referrerpolicy）。复核时发现差异不止协议：content 的自写 URI 校验、图片内部路径与宽高处理其余两域都没有。统一后 content 的相对图片从"仅 media-assets 前缀"放宽为任意同源相对地址，与论坛/评论既有行为对齐；标签与各域特有属性（隐藏块、提及、宽高）仍由各域白名单自持。
- **B22 显式投影**：公开资料改为 `toPublicProfile` 显式字段投影，实体与 DTO 以后同增字段不再缺省复制。复核时发现修复前的 BeanUtils 缺省复制在关注/粉丝列表实际泄露 `username`、`ipLocation`、gender/race/location（公开资料接口也曾下发 username）；显式投影一并收拢，新增 3 个用例锁定不下发字段与三档隐私。
- **B34 123pan 孤儿上传（上轮新发现）**：`Pan123StorageProvider.recoverOrphanedUploads()` 此前全仓无调用方，崩溃遗留的远端上传永不回收。SPI 增加默认无操作的 `recoverOrphanedUploads`，`ExpiredMediaUploadReconciler` 在同一租约任务内对所有 provider 逐个调用，单 provider 失败不连坐。本地磁盘与 S3 实现无本地恢复状态，走默认无操作。
- **B35 WS 票据解析（上轮新发现）**：B8 把 HTTP 认证路径改为单次解析后，WebSocket CONNECT 仍对同一票据调用三个 extract 方法、解析三遍。现统一走 `verifyToken` 单次验签；logout 路径保留 `extractJti`/`extractExpirationMillis`（黑名单 TTL 需要 exp，非高频路径）。
- **B36 会话策略（上轮新发现）**：SecurityConfig 此前未声明会话策略（默认 IF_REQUIRED）。全主代码无 HttpSession 使用（QQ OAuth state 存 Redis），现显式 `STATELESS`，将来误引入依赖会话的组件会立刻失败而不是静默降级。
- **F15 EDITOR 导航（上轮新发现）**：后端举报中心本就是 EDITOR 级（`/api/admin/reports/**` 与 AdminReportController），前端导航白名单却漏了 `/admin/reports`，审核员只能手敲 URL。已补齐并加角色导航测试；权威授权仍在后端。
- **F1 进展（未关闭）**：`useContentDetail` 此前为零引用状态，上轮扩展延迟分区机制（deferredSections 并行拉取、分区独立 pending、失败只告警；mapLoadedDetail 防止旧分区拼回新详情），gallery/games 两个相似度最高的详情 composable 已迁移且页面对外 API 不变。music/video/literature 含音轨、调色板、剧集等域特有逻辑，仍待迁移。
- **工程顺手修复（不在台账编号内）**：父 POM surefire `argLine` 的 mockito agent 路径未整体引号包裹，本地仓库路径含空格/中文时 fork JVM 直接崩溃（`Agent_OnLoad: instrument` 失败），已修复并实测带空格仓库路径可用。
- **B15 成长统计批量查询（本批）**：`getUserGrowthStats` 的逐任务 COUNT（N 个任务 = N 次数据库往返）改为两条分组查询——日任务统计当天零点起的完成数、一次性任务统计全历史，`countByTaskSince` 单语句按 taskCode 分组；查询数与任务规则数量解耦。`UserGrowthStatsBatchQueryTest` 锁定"查询恒为 2 次"与两窗口语义。
- **B30 存储客户端生命周期（上批）**：`ObjectStorageConfiguration` 的 `ConcurrentHashMap.compute` 内执行工厂创建（含网络初始化）与旧客户端关闭，两个问题：持锁 I/O 阻塞同位置并发请求；配置热更新立即关闭旧客户端导致在途请求失败。现改为：锁外创建 + compute 内 CAS 收敛（并发创建只有一个实例入驻，输家立即关闭自己的实例）；旧客户端进入 5 分钟宽限期由单线程守护调度器延迟关闭，在途请求期间保持可用；进程关闭同步清理全部活跃与待关闭实例。`ObjectStorageConfigurationTest` 覆盖缓存复用、宽限期语义、8 线程竞态收敛。
- **B33 WebSocket 入站规则归属（上批）**：`WebSocketConfig` 里的 CONNECT 鉴权、SUBSCRIBE 白名单、SEND 限流全部拆到 `realtime/security/StompInboundSecurity`（@Component ChannelInterceptor），配置类只留端点注册、broker relay 与拦截器接线；弹幕三级限流阈值与队列 TTL 提为命名常量。行为零变化（纯结构重构）；测试从"配置类 + 反射调私有方法"改为直接方法断言，并补齐此前缺失的 SUBSCRIBE 分支（匿名 /user/、/topic/admin 角色、剧集分级门禁含 stats 变体）、限流器故障 fail-closed、票据 token_version 过期共 5 个新用例。
- **全局缺陷扫描（本批，台账外新增 B37–B42）**：对 IDOR、无界查询、注入面、敏感信息泄漏、资源超时、并发状态、前端契约七个面做了一轮独立扫描。IDOR/注入/并发/前端契约四面未发现问题（全部端点从 SecurityContext 取身份，SQL 全命名参数，无共享可变状态）；新发现 6 项见台账 B37–B42，其中 B38（ResponseStatusException 被兜底 handler 吞成 500）本轮已修。另发现并修复 B6 自身的端到端缺口：40101 信号此前只有常量、从未发出，前端刷新实为死代码（见 B6 条目补充）。

本轮数据库变更：V41 新增 `identity.auth_session`（含唯一 selector、family/过期部分索引、replaced_by FK 索引与轮换/撤销 CHECK 约束），集成测试 schema 快照已再生。Spring 安全注解仍仅放在 Web 适配层。

## 本轮验证

- 后端 `clean verify`：**118 个测试套件、645 个测试，0 失败、0 错误、0 跳过**；包含 PostgreSQL/Redis/RabbitMQ Testcontainers、Flyway 迁移（空库 + pre-Flyway 双路径，含 V41 索引与 CHECK 断言）和 11 条 ArchUnit 规则。
- B6 新增：`RefreshSessionServiceTest`（7 用例：签发形态、轮换、重用撤销、verifier 盗用、版本前进、过期、畸形令牌）、`RefreshSessionPersistenceIntegrationTest`（4 用例：真实 PG 上的轮换链持久化、重用撤销全族落库、过期成员不阻塞家族撤销、CHECK 拦截非法轮换状态）、`AuthControllerSecurityTest` 扩展（刷新 cookie 双写与 path 限定、无 cookie 拒绝、refresh 轮换双 cookie）、`DatabaseMigrationTest`/`DatabaseBaselineConsistencyTest` 补 V41 结构断言。
- B15/B30 新增：`UserGrowthStatsBatchQueryTest`（3 用例：查询恒为 2 次与任务数解耦、日/一次性窗口语义、无完成记录默认 0）、`ObjectStorageConfigurationTest`（3 用例：缓存复用、配置更新宽限期内旧客户端不关闭/进程关闭补关闭、8 线程并发创建竞态收敛且输家实例立即回收）。
- B33 新增：`StompInboundSecurityTest`（14 用例：SEND 三级限流与 fail-closed、SUBSCRIBE 白名单全分支、CONNECT 票据鉴权/版本过期/设备 ID）；`WebSocketConfigTest` 改为装配测试（拦截器接线、握手白名单解析）。
- 前端全量单测 **143 个文件、952 个测试通过**；lint、typecheck 均通过。新增 `refresh-coordinator.test.ts`（8 用例：单飞、重放一次、二次 40101 不递归、拒绝回调、非 40101 不触发、基础设施故障不登出、40102 识别、boot 恢复判定）与 http.test 的工厂重放 4 用例（重放成功不触发全局钩子为关键回归锁）。
- 本批补测：`JwtAuthenticationFilterTest` 过期令牌置属性/篡改令牌不置属性 2 用例、`ExpiredTokenAwareEntryPointTest` 40101 与 403 分叉 2 用例、`AuthControllerSecurityTest` 登录三 cookie（hint 非 HttpOnly）与刷新拒绝清 hint、`GlobalExceptionHandlerTest` ResponseStatusException 透传 1 用例。
- 本轮未执行 Playwright E2E、OWASP/NVD、npm audit、压测或远端 CI；刷新链路的浏览器级验收（真实 cookie 往返）待 E2E 补充。

复核命令（分别在后端/前端仓库执行，Java 21、Docker、Node 及依赖需就绪）：

```text
mvn -B clean verify
npm run test:unit
npm run lint
npm run typecheck
```

启动已打包后端并准备对应测试数据后，在前端仓库执行：

```powershell
$env:EUFRAME_E2E_LIVE_BACKEND = '1'
$env:EUFRAME_E2E_PORT = '3101'
$env:NUXT_API_PROXY_TARGET = 'http://127.0.0.1:18080'
$env:NUXT_PUBLIC_WS_BASE = 'http://127.0.0.1:18080'
npm run test:e2e -- --workers=1
```

后端权限和认证测试位于 `euframe-server/src/test/java/com/eypasoft/euframe/config/`；本轮重点测试为 `euframe-core/src/test/java/com/eypasoft/euframe/common/utils/SafeHtmlUrlsTest.java`、`euframe-user/src/test/java/com/eypasoft/euframe/user/identity/application/UserPublicProfileProjectionTest.java`、`euframe-content/src/test/java/com/eypasoft/euframe/content/application/command/ExpiredMediaUploadReconcilerTest.java`、`euframe-message/src/test/java/com/eypasoft/euframe/message/realtime/config/WebSocketConfigTest.java`；前端为 `tests/unit/admin-navigation.test.ts`、`tests/unit/use-content-detail.test.ts`。

## 全量条目

| 编号 | 状态 | 事项 | 当前证据与边界 |
| --- | --- | --- | --- |
| B1 | 已修 | 浏览标识信任边界 | ViewerKeyResolver 统一可信代理 IP 解析；仍需上游代理覆盖转发头。 |
| B2 | 已修 | 弹幕无界查询 | historyPage 按 (video_time_ms,id) 游标、单页最多 500；客户端最多 10,000。播放器时间窗口加载仍属 F7。 |
| B3 | 已修 | outbox 空闲高频轮询 | RealtimeOutboxSchedule 根据最近批次结果选择 100ms/1500ms；空批次和错误均退避，参数校验及 Trigger 时钟测试通过。 |
| B4 | 已修 | outbox 阻塞共享调度 | 批内并行等待确认，共用默认 5s 确认期限；单独 outbox 调度器，维护调度器明确 4 线程，WebSocket 独立。总耗时还包括网络发送及数据库操作。 |
| B5 | 已修 | 多实例维护任务 | ScheduledTaskRunner 接口与 Redis 租约实现保护维护任务；锁前缀 ACL 回归测试通过。outbox 采用 PostgreSQL SKIP LOCKED 加 attempts 校验，允许多实例并行认领。租约到期后的长任务重叠仍需由幂等操作与执行时长治理。 |
| B6 | 已修 | 会话生命周期 | V41 auth_session + 刷新令牌轮换：登录签发、refresh 一次性轮换、重用检测撤销 family、logout 家族撤销、token_version 前进终止；前端单飞刷新+重放一次+跨标签代次广播。存量登录（无刷新 cookie）access 过期后需重登一次；浏览器级 E2E 待补。 |
| B7 | 已修 | 方法级授权覆盖 | 10 个管理 Controller 均有类级 PreAuthorize；钱包、通行证、成长、存储及版主任免按 ADMIN 收紧。发现并修复 EDITOR 可任免版主的实际越权；真实 Spring 过滤器链和方法代理验证匿名/USER/MERCHANT/EDITOR/ADMIN 权限矩阵，ArchUnit 防止新增无注解 Controller。域内对象和字段权限仍由用例校验。 |
| B8 | 已修 | 认证基础设施故障诊断 | 令牌验签与声明只解析一次；无效令牌与认证基础设施异常分开，后者返回 no-store 的 503 和 Retry-After。仅记录异常类型；下游执行移出认证 catch，修复旧拒绝分支可能重复执行请求链的问题。 |
| B9 | 已修 | 吊销 cutoff 损坏 | 格式无法解析时返回已吊销并记录错误，Redis 集成测试验证；尚未改变全部认证错误策略。 |
| B10 | 已修 | 富文本安全策略 | 三域 URL 规则收口到 core 的 SafeHtmlUrls：链接 http/https/mailto 与站内相对地址（拒绝协议相对），图片 http/https 与相对地址且拒绝 svg/svgz；非法链接摊平、非法图片移除留 alt、存活元素统一出站加固。content 相对图片放宽为任意同源相对地址，与论坛/评论对齐；标签与域特有属性仍各域自持。SafeHtmlUrlsTest 与三域净化器回归通过。 |
| B11 | 待处理 | 中文搜索与全文索引 | simple 分词缺少中文词语切分；title ILIKE 有兜底。不能把历史 idx_scan=0 当作永久无用证据或直接删除 GIN。 |
| B12 | 待处理 | 论坛正文搜索 | content_html ILIKE 仍在；应索引可搜索纯文本并维护隐藏内容可见性。 |
| B13 | 待处理 | 热门查询计划 | 已有 idx_article_stat_popular，问题是 COALESCE、跨表过滤及排序的实际索引利用；后续用生产规模执行计划验证。 |
| B14 | 已修 | 关注列表 N+1 | 批量查作者与成长账户，查询数不随页内人数线性增长；分页 COUNT 仍可能增加一次查询，原报告固定 3 次不严谨。 |
| B15 | 已修 | 成长统计逐任务 COUNT | getUserGrowthStats 改为两条分组查询（当日窗口 + 全历史窗口），查询数与任务规则数解耦；executeTask 的单任务 COUNT 保持不变（写路径天然单任务）。 |
| B16 | 待处理 | OFFSET 与总数成本 | 后台/用户查询仍有 OFFSET+COUNT；需结合 UI 契约、最大页深和性能数据逐项调整。 |
| B17 | 已修 | 缓存自调用历史判断 | 无调用者的 getConfigItem 已移除；不需要注入自身代理。 |
| B18 | 待处理 | 搜索总览串行查询 | 内容、论坛、用户串行聚合仍在，作者目录查询还会增加成本；原报告 10 条仅为估计，不能等同实际 SQL 数量。 |
| B19 | 已修 | 按天业务时区 | 浏览去重、清理 cutoff、上传目录使用 BusinessClock；cron 触发时区仍按配置/JVM，不影响 cutoff 日期口径。 |
| B20 | 已修 | JPA @Data | 原有 13 个 @Data 实体已改 Getter/Setter，18 个实体均不再使用 @Data；相等性需要按实体用途设计，不能一律生成基于可变 ID 的 hashCode。 |
| B21 | 已修 | 转换与密码异常 | JsonListConverter 不再静默写空数组；兼容密码编码器增加诊断日志。后续需持续约束异常日志的敏感信息和体积。 |
| B22 | 已修 | 公开资料投影 | toPublicProfile 显式字段投影，实体与 DTO 同增字段不再缺省复制；一并收拢 BeanUtils 时代关注/粉丝列表对 username、ipLocation、gender/race/location 的实际泄露。UserPublicProfileProjectionTest 锁定不下发字段与三档隐私。 |
| B23 | 待处理 | JSON 响应信封 | 媒体 access-url/download-url 裸 JSON 与 Result 并存；二进制流、304/重定向使用 ResponseEntity 是正常行为。 |
| B24 | 待处理 | 后端 i18n | 错误提示仍主要为中文，MessageSource 未接入；需要业务错误码与国际化参数契约。 |
| B25 | 待处理 | 双存储实现 | 头像/横幅 StorageService 与媒体 ObjectStorageProvider 两套实现仍在。 |
| B26 | 已修 | 重复投影、路由与分页策略 | 三个作者适配器合成 AuthorDirectoryAdapter，共享不可变 AuthorSummary；举报索引/链接和显示名集中；十处重复分页默认值归 PageSizePolicy，50/100 两档上限保持原行为。各域目标选择 SQL 与可见性规则保留独立。 |
| B27 | 已修 | 空目录 | 已清理历史重构遗留空目录；Git 不追踪空目录，旧报告数量仅代表当时工作区。 |
| B28 | 已修 | 无引用端口 | GetContentArticleUseCase、ContentArticleStore、MediaAssetStore 已删除。 |
| B29 | 已修 | 缓存注释漂移 | 登记缓存名称与实现已对齐。 |
| B30 | 已修 | 存储客户端生命周期 | 工厂创建移出 map 桶锁（持锁 I/O 消除），compute 内 CAS 收敛竞态；配置热更新旧客户端走 5 分钟宽限期延迟关闭（在途请求不再撞已关闭客户端），单线程守护调度器执行；进程关闭同步清理。 |
| B31 | 已修 | 读取事务边界 | 完成用例/代理/缓存/远端 I/O 审计，详见 TRANSACTION_BOUNDARIES.md。补必要只读入口、资料 REPEATABLE_READ；有写副作用的读取使用写事务，远端连接测试在事务外。 |
| B32 | 待处理 | 配置登记扩展性 | Map.of 当前合法，超过十组需改 Map.ofEntries；属于维护事项，不是当前运行故障。 |
| B33 | 已修 | WebSocket 规则归属 | 入站规则拆出 WebSocketConfig：新增 `realtime/security/StompInboundSecurity`（CONNECT 票据鉴权、SUBSCRIBE 目的地白名单、SEND 三级限流 fail-closed、临时队列头覆盖），配置类只剩端点/broker/拦截器装配。测试从反射调用改为直接方法断言，新增 SUBSCRIBE 分支（匿名 user 队列、admin 前缀角色、剧集分级门禁）、限流器故障 fail-closed 与 token_version 过期用例。 |
| B34 | 已修 | 123pan 孤儿上传回收 | recoverOrphanedUploads 此前无调用方；SPI 增加默认无操作方法，ExpiredMediaUploadReconciler 在同一租约任务内对所有 provider 调用，单 provider 失败不连坐。本地/S3 实现无本地恢复状态，默认无操作。 |
| B35 | 已修 | WS 票据重复解析 | CONNECT 对同一票据三次解析已统一为 verifyToken 单次验签；logout 保留 extractJti/extractExpirationMillis（黑名单 TTL 需要 exp）。WebSocketConfigTest 覆盖 ws scope 建立 Principal 与 access scope 拒绝。 |
| B36 | 已修 | 会话策略未显式 | SecurityConfig 显式 STATELESS；全主代码无 HttpSession 使用（QQ OAuth state 存 Redis），euframe-server 全部测试通过。 |
| B37 | 待处理 | 私信已读回执无上限 | findUnreadIdsBySenderAndReceiver 无 LIMIT，全部未读 id 进 ConversationRead 载荷走 MQ/WS；轰炸场景单帧可达百 KB。应加 LIMIT 并在溢出时改推未读数。 |
| B38 | 已修 | ResponseStatusException 被吞成 500 | Exception 兜底之前新增专用 handler 透传状态码与 reason（Result 信封）；媒体 disposition 400 / legacy URL 404 语义恢复，GlobalExceptionHandlerTest 锁定。 |
| B39 | 待处理 | IAE/AccessDenied 消息透传 | handleIllegalArgument 把库代码消息原样下发（可能含内部类名/路径）；AccessDeniedException 透传英文默认文案。应改固定文案、原始消息仅留服务端日志。 |
| B40 | 待处理 | QQ OAuth 客户端无显式超时 | new OkHttpClient() 走默认 10s 且无 callTimeout，与同仓 Pan123 客户端配置不一致；登录回调线程会被外部服务挂起。 |
| B41 | 待处理 | 私信会话列表无分页 | findRecentConversations 无 LIMIT，响应随对话方数线性膨胀（营销/机器人账号可积累任意多会话）。 |
| B42 | 待处理 | 主题列表无分页且无配额 | /api/themes/market、/my 全量返回；saveTheme 无每用户数量上限，可无限建主题撑大查询与响应。 |
| F1 | 待处理 | 详情页重复 | useContentDetail 已扩展延迟分区机制（deferredSections/mapLoadedDetail），gallery/games 已迁移且页面 API 不变，use-content-detail.test.ts 8 用例；music/video/literature 含域特有逻辑仍待迁移。 |
| F2 | 已修 | 共享状态生命周期 | 审计会话、举报角标、签名媒体 URL、本人资料、站点设置、滚动历史及浏览器专用缓存。请求注册表按 Nuxt 实例隔离，私有响应按会话代次校验，媒体缓存上限 128；用独立实例和新 toRef 包装测试请求去重、切换账号、登出后迟到响应。设备 ID、调色板、设置广播只在浏览器使用，保留其边界。 |
| F3 | 待处理 | 组件职责过多 | 上传 runtime、论坛编辑器、评论面板等仍较大；行数不能替代职责分析。 |
| F4 | 待处理 | 前端 i18n | 部分后台文案和错误兜底未国际化。 |
| F5 | 待处理 | 疑似无用导出 | 需同时核验 Nuxt 自动导入、插件入口与测试引用，原报告 30 个不能直接按文字搜索删除。 |
| F6 | 已修 | 用户 ID 精度 | 版主任免及板块分类关联提交字符串 ID；normalizeId 拒绝不安全数字。契约测试覆盖 9007199254740993、Long.MAX_VALUE 及无效数字，后端 HTTP 测试确认字符串转 long 后保持精度。其他历史接口的显式映射仍需按变更审查。 |
| F7 | 待处理 | 列表与媒体性能 | 分页已有上限，但播放器仍聚合最多 10,000 条；长列表虚拟化、图片优先级需按场景处理，首屏图不应一律 lazy。 |
| F8 | 待处理 | 类型断言和规则绕过 | 现有双重断言/ESLint 豁免需按实际类型边界逐个评估。 |
| F9 | 待处理 | 前端组织方式 | services 与 features/content 并存；后续按领域渐进统一。 |
| F10 | 待处理 | 测试范围 | store、中间件、layout 的行为覆盖仍需补齐，不能仅凭没有直接 import 认定没有间接覆盖。 |
| F11 | 已修 | 侧栏父项直达 | 链接和展开按钮已分离，桌面/移动路径组件测试通过。 |
| F12 | 已修 | E2E hydration | 关键交互等待 hydration；测试等待页面全部外部资源仍可能受 CDN 影响，不能将单 worker 成功当作并发性能结论。 |
| F13 | 已修 | 音乐样本分级 | 匿名音乐样本使用 GENERAL 的 593；用例验证 UI 队列/迷你条与沉浸层，不验证外部音源一定可播放。 |
| F14 | 已修 | 真实后端 E2E | 显式 LIVE_BACKEND 开关；本批完整 18 个场景通过，其中 4 个场景依赖最新真实后端数据。CI 默认仍跳过这 4 个场景。 |
| F15 | 已修 | EDITOR 导航缺举报入口 | 后端举报中心为 EDITOR 级，前端导航白名单漏 /admin/reports；已补齐并加 navigationGroupsForAdmin 角色用例。权威授权仍在后端。 |
| F16 | 待处理 | unwrap 调用点重放迁移 | 仅 fetchCurrentSession 用工厂形态；其余 100+ 处 promise 形态在 40101 时只 toast 不重放。应逐服务机械迁移为 `unwrap(() => fetcher(...))`；boot 恢复已兜底会话状态。 |
| E1 | 已修 | 后端版本管理 | 后端 main 已建立 Git 历史与远端跟踪；提交、推送状态以 git status/log 与远端分支核对，不能只依据文档判断。 |
| E2 | 已修 | 前端版本管理 | 历史工作已提交；当前分支和远端状态由 git status/log 确认。 |
| E3 | 已修 | CI | 前后端质量工作流存在；存在配置不等于远端已执行通过。 |
| E4 | 已修 | OWASP suppression 文件 | 缺失文件已补；默认 verify 不执行 dependency-check，需要单独漏洞扫描门禁。 |
| E5 | 待处理 | 环境启动约定 | 已用 dev + 显式开启 ClamAV 验证健康，但 IDE/部署启动配置仍需持久落实；缺失 profile 不能自动降级为 dev。 |
| E6 | 待处理 | 凭据与恢复 | 环境凭据、Redis ACL 与配置加密主密钥仍需受控备份/轮换和恢复演练。 |
| E7 | 待处理 | 依赖覆盖 | Boot BOM 和前端 overrides 的覆盖需升级时逐项核查及漏洞扫描。 |

## 后续顺序与关闭标准

先完善 B6 会话生命周期（轮换、撤销与客户端重试的整体方案）；搜索和索引优化须先有性能基线，再处理 B11/B12/B13/B15/B16/B18。商城需要独立验证订单、库存、支付幂等和事件一致性，不能直接沿用展示型缓存与实时通知的保证。

F2 本轮覆盖上述共享状态及其响应回填边界，不表示跨标签页认证刷新、并行登录/退出时浏览器 Set-Cookie 顺序或所有媒体上传 runtime 已完成审计；前两项归入 B6 的完整会话方案，复杂 runtime 的职责与生命周期继续按 F3 处理。清理客户端签名 URL 缓存也不等于撤销已经交付的 URL，其服务端有效期仍由存储策略决定。

每条关闭记录须有实际代码变更、针对性验证和明确限制。报告数字须由实际执行结果汇总；不能把历史 E2E、Mock 测试或配置存在当作本轮运行证据。

开发入口：[开发规范](DEVELOPMENT_GUIDE.md)、[数据库变更规范](DATABASE_CHANGE_GUIDE.md)、[运行维护](OPERATIONS_RUNBOOK.md)、[事务边界](TRANSACTION_BOUNDARIES.md)。
