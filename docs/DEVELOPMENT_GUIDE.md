# EUFrame NEXT 开发规范

业务语义以用户确认与 [业务适配复核](BUSINESS_MODULE_FIT.md) 为准；近期设计文件的修正见 [业务审查](ARCHITECTURE_DIAGNOSIS.md)。原创与整理搬运统一为站内创作者，同权同模型；署名主体是元数据，不能自动获得文章编辑权。规范化名字只能辅助检索，不能用于自动合并人物身份。

领域单测、用例测试、真实持久化/并发测试分别验证不同边界。引入有行为对象不能省略幂等载荷匹配和事务回滚测试；新增字段/关联后必须验证旧编辑入口不会通过全删重建丢失新数据。

字幕/歌词编辑必须保留 subtitleId/lyricsId，分集/曲目同理；新增项无 ID、保留项携带原 ID、省略已有项表示删除。后台仍要校验实际归属，不能信任前端。保存后必须取得服务器生成的子项 ID 与真实审核状态；提交成功但刷新失败时不能继续拿无 ID 草稿覆盖，恢复前保留本地内容。来源署名与站内账号分离，旧来源字段到署名表的单向投影不得双向互相写。详见 [本轮实施](ARCHITECTURE_DIAGNOSIS.md)。

私有页面在 SSR 阶段请求 API 必须使用当前请求的 fetcher 转发凭据，禁止用进程全局 fetch 或缓存的用户凭据代替；保持只向配置的内部 API 转发。组件测试同样运行 vue-tsc，普通 tsc 的通用 Vue 声明不能证明 props 合同正确。

本文档是接手项目时的第一阅读入口。它描述当前代码真正遵守的边界、不可破坏的契约和新增功能的工作流程。架构诊断中的历史证据不替代本文档；当两者冲突时，以代码、迁移脚本和自动化测试为准。

## 1. 系统边界

EUFrame NEXT 是一个模块化单体：后端 reactor 有父 POM 和 27 个子模块，其中 testkit 仅供测试；前端是一个 Nuxt SSR 应用，源码迁移已至 Flyway V101，实际数据库版本必须独立核验。Maven 模块是编译期边界，不能当作已经独立部署的微服务。实际边界、设计取舍和待验证项见 [模块基线](MODULE_BOUNDARY_BASELINE.md)、[缺陷台账](ARCHITECTURE_DIAGNOSIS.md) 与 [配置/取舍决策](POLICY_AND_ARCHITECTURE_DECISIONS.md)。

后端的组合根是 `euframe-server`。跨模块调用必须通过 contract 模块或 core 中的框架无关接口完成，具体适配器放在业务模块或 server 组合根中。业务模块不应导入另一个模块的 JPA Entity、Repository、Controller 或 DTO。

核心请求链路如下：

```text
Browser → Nuxt SSR/Nitro → /api 白名单代理 → Spring Security
        → Controller → UseCase/Application Service
        → JDBC/JPA Adapter → PostgreSQL
        → Redis / Outbox-RabbitMQ / Object Storage
```

REST 使用 HttpOnly Cookie，会话状态由后端决定。WebSocket 使用短期 STOMP ticket，不能把长期 JWT 暴露给浏览器脚本。

会话使用两个 HttpOnly 凭据 Cookie：`euframe_token`（access JWT，当前 7 天，path=/）和 `euframe_refresh`（30 天，path=/api/auth），另有非秘密提示 `euframe_session_hint`。JWT 的 sid 引用 auth_session 行；数据库会话、账号状态和 token_version 都要有效。Servlet 的 STATELESS 只表示不使用 HttpSession，并不表示认证没有服务端状态。

refresh 一次性轮换，服务端只存 SHA-256(verifier)。账号锁先于会话锁；不同历史令牌触发的轮换、重用撤销和退出也必须遵守同一顺序。旧令牌重用撤销整个 family。退出不能只删 Cookie，也不能吞掉服务端撤销故障并提示成功。业务码 40101/40102 均用 HTTP 401；前者可刷新，后者须重登；基础设施失败用 503。提示 Cookie 只决定是否尝试恢复，不赋予身份。QQ OAuth 的 state 同时验证 Redis 单次记录与浏览器 HttpOnly state Cookie。

当前强制边界见 [模块边界基线](MODULE_BOUNDARY_BASELINE.md)，允许生产依赖见 euframe-server/src/test/resources/architecture/module-boundaries.json。普通开发不得通过放宽门禁随意扩大边界；清理与启动维护见 [基础定型记录](OPERATIONS_RUNBOOK.md)。

## 2. 后端模块规则

| 模块 | 责任 | 新代码放置位置 |
| --- | --- | --- |
| `euframe-core` | Result、分页契约、异常、认证主体、通用 SPI | 不放业务模块实现，不依赖 feature 模块 |
| `euframe-security` | JWT、可信代理 IP、限流、吊销黑名单 | 不读取业务表，不放 Controller 业务规则 |
| `euframe-content` | 五类内容、分类、feed、媒体上传和交付 | 端口-适配器；SQL 在 persistence adapter |
| `euframe-forum` | 板块、帖子、回复、投票、热度 | 端口-适配器；内容净化通过端口调用 |
| `euframe-interaction` | 评论、点赞、提及 | 端口-适配器 |
| `euframe-collection` | 收藏夹与收藏关系 | 端口-适配器 |
| `euframe-moderation` | 举报和用户处罚 | 端口-适配器 |
| `euframe-user` | identity、growth、ledger | 现有应用层仍是渐进迁移区，禁止扩大直接依赖 |
| `euframe-message` | 私信、通知、弹幕、outbox、实时消息 | 新功能应抽出 port，旧服务暂不继续扩大 JDBC 直连范围 |
| `euframe-server` | Spring Boot 启动、组合适配器、配置、迁移 | 只做装配和基础设施，不承载新的业务规则 |

六边形架构的最低约束是：`application`/`domain` 不依赖 `adapter`；Controller 依赖入站端口；应用服务通过出站端口访问外部系统。端口不得暴露 Spring Data 的 `Pageable`、JPA Entity 或 Web 类型；页号请求用 core 的 `PageWindow`，结果用 `PageResult`，或使用领域自己的纯 Java 游标契约。排序用领域枚举，不传框架 Sort 或任意字段名。page offset 必须使用 long 运算；page/size 的公开语义必须保持稳定。

富文本净化的 URL 安全策略全站统一在 core 的 `SafeHtmlUrls`（协议白名单、站内相对地址、svg 拒绝、非法元素处置与出站加固）；各域净化器只保留自己的标签/属性白名单。新增内容域时复用该策略，不要再写一套 URL 校验。

构造器注入是默认规则。禁止字段注入。每个新模块边界都必须补 ArchUnit 规则或模块级测试，不要通过扩大规则排除范围来“修复”架构测试。

### 已有共享契约的使用方式

作者读取仍由各域定义所需端口：`ArticleAuthorPort`、`ForumAuthorDirectoryPort`、`CommentAuthorDirectoryPort`。server 的 `AuthorDirectoryAdapter` 实现这三个端口，通过 `IdentityAccountDirectory.findByIds` 一次批量取账号；返回 core 的不可变 `AuthorSummary`，只包含 ID、显示名、头像 URL。新增列表应先收集并去重作者 ID，再批量查询，不能在逐条映射或端口默认方法里调用单条查找。显示名由 `IdentityAccountView.displayName()` 定义为昵称、用户名、`用户{id}` 的依次回退，不能在每个适配器复制一遍。

公开列表和后台列表分别复用 `PageSizePolicy.PUBLIC`（默认 20，上限 50）与 `BACKOFFICE`（默认 20，上限 100）。弹幕、上传分片等具有独立容量契约的接口继续使用专用上限；不要为了消除常量重复而改变 API 行为。

举报目标解析器仍由所属域维护查询 SQL、删除状态和可见性规则，公共部分仅为 moderation-contract 的 `ReportTargetResolver.index` 和 `ReportTargetLinks`。contract 可以包含无框架依赖的值对象与纯映射函数，不能包含 Spring Bean、数据库访问或通用动态 SQL。core 只收纳多个域确实共享的稳定概念，不用作杂项工具目录。

## 3. Spring Boot 编码规范

- 事务由用例拥有；仅委托一个已提供事务边界的服务时，通常不再添加外层事务。读取入口逐项对照 [事务边界审计](TRANSACTION_BOUNDARIES.md)，不能只按 get/list 方法名添加只读注解。
- 普通展示查询使用 `@Transactional(readOnly = true)`，默认 READ COMMITTED 不保证多条 SELECT 共享快照。需要一致快照时说明不变量并选择隔离级别；当前公开/本人资料聚合显式使用 REPEATABLE_READ。
- Spring 事务基于代理；同类自调用不会触发内层注解。每个可外部调用的重载都必须有正确的边界，REQUIRED 加入已有事务时沿用外层隔离级别及只读属性。
- 缓存 advice 必须先于事务 advice；缓存命中不打开新的数据库事务，缓存未命中才进入数据库读取。组合缓存结果的 provider 不要再提前开启事务。
- 事务内不要做网络 I/O、对象存储上传、RabbitMQ 阻塞确认或长时间文件处理。
- 先确定每个副作用是强一致还是尽力执行。论坛奖励/通知保留尽力语义，组合根通过 `AfterCommitSideEffects` 在主事务提交后运行并隔离完整事务（包括 commit）异常。主事务回滚不应产生通知/奖励；提交后崩溃仍可能丢失，若要求可靠则另设事务 outbox。
- `@Scheduled` 任务必须有：最大执行量、失败重试边界、并发策略和水平扩容策略。长任务不能依赖默认单线程调度器。
- SQL 全部使用命名参数。动态排序只能来自枚举白名单，不能拼接用户输入。
- 列表接口必须有固定上限；深分页优先使用稳定游标，游标需要包含唯一的 tie-breaker（通常是 `id`）。
- 读取大字段时只取需要的列；详情、列表、后台审核使用不同 projection，不能直接返回 JPA Entity。
- 任何缓存键都必须写明身份、分级、租户或权限维度；私有数据不能进入公共缓存键。
- Redis、RabbitMQ、ClamAV、对象存储失败时，必须明确是 fail-open 还是 fail-closed，并写测试锁定策略。
- 日志不能打印密码、JWT、Cookie、完整用户对象、存储凭据或原始富文本。异常要保留可定位的事件 ID。
- JWT 过滤器必须区分无效凭据与认证基础设施故障：前者保持未认证并交由 Spring Security 按端点规则处理，后者返回不可缓存的 503 并记录异常类型，不能把数据库/Redis 故障静默降级成游客。
- 没登录和没权限是两种状态，状态码不能混用：没登录（没带令牌、令牌无效或已撤销）一律 401，令牌过期或浏览器还留着会话提示时是 401 + 40101；登录了但无权操作才是 403。由 Spring Security 的 ExceptionTranslationFilter 按请求有没有登录分流，`ApiAuthenticationEntryPoint` 与 `ApiAccessDeniedHandler` 写响应；方法上的 `@PreAuthorize` 拒绝由 `GlobalExceptionHandler` 原样交回给它，结果与 URL 规则一致。不要在业务代码里对没登录的人抛 403。过滤器直接写出的错误（401/403、CSRF 拒绝、认证 503）一律经 `ApiErrorResponses` 写成标准 `Result` 信封，与控制器错误同一套 messageKey 规则，不再手拼 JSON 或走容器错误页。
- SQL 中“查不到”和“查到但不可见”必须区分；search/count、作者页、相关推荐、回复/楼中楼都需要独立授权。不能只保证详情接口安全。公开搜索正文使用剥除隐藏块的纯文本，不能先匹配隐藏正文再仅清洗摘要。
- 预期唯一冲突使用 `ON CONFLICT` 或明确保存点。PostgreSQL 语句报错后捕获 Java 异常不会恢复当前事务，禁止继续查询/写入并声称幂等成功。

### 管理端授权边界

管理端授权规则见下表。每个管理 Controller 必须有类级 `@PreAuthorize` 默认权限，敏感方法以更严格的注解覆盖。现有 ADMIN → EDITOR → USER、MERCHANT → USER 层级由 SecurityConfig 定义，禁止把 MERCHANT 纳入后台权限。ArchUnit 检查注解覆盖；实际 Spring 过滤器链与方法代理测试验证层级生效，不能用直接 new Controller 的测试证明安全注解执行。

| 功能 | 最低角色 | 附加限制 |
| --- | --- | --- |
| 仪表盘、内容与论坛审核、举报、用户日常管理 | EDITOR | 所属对象、受保护账号和字段权限仍由域用例检查 |
| 系统运营配置 | EDITOR | 仅公告允许字段；其他配置由管理员操作 |
| 版主任免与申请、成长配置/调整、钱包、分级通行证写入、存储凭据 | ADMIN | 精确 URL 规则须在宽泛 EDITOR 规则之前 |

前端导航与按钮按相同角色隐藏，权威授权在后端。不要只因接口路径是 /admin 就认为具备管理员保护，也不要直接暴露可绕开原适配层授权的域用例。新增调用入口必须重新明确操作者来源与用例权限。

### 定时任务与可靠消息

`TaskSchedulingConfiguration` 显式创建默认 `taskScheduler`，维护任务默认使用 4 个线程。WebSocket 声明的 scheduler 会使 Boot 自动配置退让，不能仅修改 `spring.task.scheduling.pool.size` 就认定调度隔离生效。outbox 使用 `RealtimeOutboxSchedulingConfiguration` 中的单线程专用 scheduler，互不占用维护任务和 broker relay 的调度线程。

outbox 的业务写入与 `enqueue` 应在同一数据库事务提交。派发流程为：短事务 `FOR UPDATE SKIP LOCKED` 认领 → 事务外向 RabbitMQ 发出最多 100 条 → 共用一次确认等待期限 → 短事务记录每条结果。默认确认等待为 5 秒，整个派发耗时还包括网络发送和数据库写入。每次认领增加 attempts，完成和重试必须同时匹配 PROCESSING 状态及该 attempts，防止租约恢复后旧执行者覆盖新状态。ACK 成功仍可能因落库失败重发，消费者必须按事件 ID 幂等；该协议不提供恰好一次处理或跨事件全局顺序。

`RealtimeOutboxSchedule` 根据上次完成结果选择下一次延迟：成功处理非空批次 100ms，空闲或故障 1500ms。新增阻塞任务需要明确线程归属，不能放进 outbox scheduler。维护任务通过 core 的 `ScheduledTaskRunner` 调用 Redis 租约实现，并自行提供幂等性、批量上限和可恢复性；固定 TTL 不提供自动续约。配置、运行检查和故障恢复见 [运维手册](OPERATIONS_RUNBOOK.md)。

## 4. Nuxt/Vue 编码规范

- REST 统一通过 `app/services/http.ts`，不要直接调用裸 `fetch` 或绕过 `unwrap`。
- 普通接口使用 `unwrap(() => fetcher(...), fallback)`，请求工厂要创建新的请求；不能包住已经执行的 Promise。协调器拥有首发、刷新及一次重试，禁止服务层再套第二层重试。refresh 自身、登录/退出是协议入口，按认证服务规定处理。
- bigint ID 在 TypeScript 中始终按字符串处理，禁止对 ID 使用 `Number`、`parseInt` 或数学运算。
- SSR 请求状态使用 `useState`；模块级 `ref`、`Map`、`reactive` 只能存在于明确的 `.client.ts` runtime，或证明不会跨请求共享。
- `.client.ts` 文件被显式 import 时仍需检查 SSR 可达性；文件名不是资源隔离机制。含请求、socket 或账号状态的 runtime 优先按 `useNuxtApp()` 的 WeakMap 归属；只把可序列化数据放 Pinia/useState。
- 需要在多个组件间共享请求或缓存时，以 `useNuxtApp()` 返回的应用实例作为 WeakMap 归属，并把用户/角色会话键纳入缓存有效性；不要用 `useState` 返回的 ref 对象作为身份键。退出登录、切换账号时必须使未完成请求失效，不能让旧响应回填新会话。
- `services/*` 是渐进重构遗留组织方式，新内容域功能优先放入 `features/content/{api,model,presentation}`；不要在新代码中再创建第三种目录规则。
- 页面负责路由和组合，业务请求放 composable/service，展示组件不直接访问后端。
- 组件命名使用职责 + 领域名，例如 `ContentRatingGate`、`VideoEpisodeList`；不要使用 `CommonX`、`TempPanel`、`NewCard` 等无语义名称。
- 所有图片声明尺寸；长列表采用分页、虚拟滚动或增量渲染；不要把整个评论、通知或弹幕历史一次性塞进 DOM。
- 用户可见文本进入 i18n；错误兜底也不能硬编码中文。
- `v-html` 只能接收已净化的内容，并在组件旁写明净化来源。

会话相关缓存使用 `useAuthSession().sessionKey` 校验请求发起和完成时的身份；它包含会话代次、用户和角色，同一用户退出再登录也会变化。非序列化请求注册表和签名 URL 缓存归属于 `useNuxtApp()` 实例；本人资料等 SSR 展示数据使用 useState。当前媒体 URL 缓存上限 128、滚动历史上限 100，新增缓存同样要说明上限与过期方式。

测试共享状态时须覆盖两个独立 Nuxt 实例、同一实例多个消费者、旧请求晚于新请求完成、退出后再登录同一账号。Nuxt useState 只保证共享值，不能假定包装 ref 的对象身份相同。`session-isolation.test.ts` 使用新 toRef 包装复现真实调用语义。客户端清理只能防止继续复用缓存；签名 URL 的撤销、Cookie 的跨标签同步仍由完整会话/存储协议解决。

## 5. 数据库和迁移规范

数据库修改以新增 Flyway migration 为原则，不得修改已发布或已执行的迁移。只有核实从未用于需保留环境的未发布草稿才可修订，并保留核验依据。运行期 Hibernate 使用 `ddl-auto=validate`，禁止自动建表或改表。SQL 迁移位于 server resources，V42、V48、V65、V68 为 `src/main/java/db/migration` 下带固定 checksum 的 Java migration；新增版本必须同时检查这两个目录。

设计表结构时遵循以下顺序：

1. 先确定实体、生命周期、删除策略和跨 schema 引用策略。
2. 用第三范式存储事实；统计、热度、计数等派生值必须说明刷新方式和一致性边界。
3. 所有外键列评估索引；所有唯一业务约束在数据库中落地，不只依赖 Java 校验。
4. 列表查询按实际 `WHERE + ORDER BY + LIMIT` 设计复合索引，游标排序必须包含唯一键。
5. 富文本只保存净化后的内容；搜索向量不要默认包含不适合索引的整篇 HTML。
6. migration 必须有对应集成测试、回滚影响说明和数据量增长后的执行计划评估。

新增索引前后使用 `EXPLAIN (ANALYZE, BUFFERS)`；不要因为小样本 `idx_scan=0` 就直接删除索引，也不要没有执行计划就声称“已优化”。

## 6. 测试门禁

后端最低检查：

```text
mvn -B clean verify
mvn -B dependency-check:check
```

需要 Docker 的 Testcontainers 测试必须在 CI 和本地都能明确识别 Docker 不可用的原因。纯单元测试不能替代迁移、索引、事务和并发集成测试。

删除或重命名类后使用 `clean verify`，防止残留 class 被 Spring 扫描。事务行为使用真实 PostgreSQL 并通过 Spring 代理调用服务，缓存测试同时检查事务是否实际开启；并发派发至少验证行锁竞争、陈旧认领、确认超时及重试。测试不能为了导入其他域的 Repository 而破坏模块边界，依赖身份持久化的测试应放在 user 模块。

前端最低检查：

```text
npm ci
npm run lint
npm run typecheck
npm run test:unit
npm run build
npm run test:e2e
```

E2E 使用 mock 的测试必须模拟真实 `Result` 信封和分页结构；依赖真实后端种子数据的测试必须显式设置 `EUFRAME_E2E_LIVE_BACKEND=1`，不能悄悄把真实联调变成“通过但没有覆盖”。

## 7. 面向商城的扩展边界

商城功能归现有 `euframe-commerce` 及其契约模块，不能直接塞进 `system`、`collection` 或 `user.ledger`。商品目录、库存、购物车、订单、支付、履约和售后保持各自责任。

- 钱包余额不是订单支付事实；支付必须有不可变的支付尝试和账务流水。
- 订单状态只能通过明确的状态机迁移，不能由 Controller 直接修改状态字段。
- 库存扣减必须有并发控制、幂等键和补偿策略。
- 金额使用最小货币单位整数或 `BigDecimal`，禁止浮点数。
- 支付回调必须验签、幂等、记录原始事件摘要，并与订单状态迁移分离。
- 商品价格、税费、优惠和运费必须保存订单快照，不能在订单历史上实时回查当前商品配置。

商城上线前必须先补订单、支付和库存的领域模型与数据库约束，不应沿用现有内容模块的通用 `article` 模式。

## 8. 变更流程

每个缺陷按“复现测试 → 最小设计 → 实现 → 迁移/接口契约 → 单元/集成测试 → 文档 → 缺陷台账”顺序处理。跨前后端的 API 修改必须同时更新 Java DTO、TypeScript model、mock、E2E 和报告。

提交前检查 `git diff --check`、两个仓库的 `git status` 和迁移版本。不要把生成目录、数据库运行数据、凭据或临时测试结果提交进仓库。

## 9. 实时、媒体和分页协议的强制约束

STOMP 客户端只允许应用已声明的目的地。SEND 不得直达 `/topic`、`/queue`、`/exchange`；SUBSCRIBE 不得使用通配符或绕过 `/user` 的原始队列名。新增目的地必须同步修改允许列表、权限矩阵和测试。CONNECT 校验不够，已建立订阅也必须在撤销后停止交付私有数据。内部用户注册表广播只能由服务端使用。

私信已读以同一数据库语句的 `UPDATE ... RETURNING` 产生 `{readerId, readThroughId}`，发送方只更新该接收者且 ID 不大于边界的已确认消息。发送在分配消息 ID 前、已读在更新前取得同一规范化对话锁。禁止把 ID 当浮点数比较；旧数组回执仅为存量事件兼容。列表单页最多 100，UI 必须有继续加载和去重，不得静默截断全部历史。

媒体处理严格区分“远端完成”“内容检查”“数据库资产登记”“恢复日志确认”。数据库已提交资产后，日志确认失败不能删除对象。任何回收都要先核对权威数据库，核对失败不得执行删除；补偿必须可重试且有界。锁内不执行厂商网络调用。未知提交结果时保留对象和恢复线索，不用破坏性清理掩盖不确定性。

浏览器认证写使用同一 Web Lock；同标签还需单飞。重试前必须检查会话代次，不能让 A 账号发起的写请求在切到 B 后重放。浏览器 Cookie 的路径/过期/HttpOnly 行为必须通过真实浏览器测试；单元测试构造 `document.cookie` 不能证明这些属性生效。

共享缓存必须走 `revisionCacheResolver`：命名空间版本由数据库触发器在**写入的同一事务内**推进，读取时先取权威版本再拼 key。新增受影响的表或字段时必须同步 `system.cache_revision` 触发器，否则撤销的正文或分级会一直命中旧缓存。事务内不使用共享缓存（未提交版本可能回滚并被复用）；`@CacheEvict`/`clear` 不承担正确性，旧命名空间靠 TTL 自然过期。高频计数类写入刻意不推进版本，新增此类字段前先确认它不影响授权或可见性。

交互式分页的 offset 一律经 `OffsetPaginationPolicy`（上限 10,000），域内走 `PageWindow`，遗留 Spring Data 端点由 `InteractivePaginationGuard` 在 HTTP 层兜底。需要超出上限的批量导出必须另建游标接口，不得提高上限或静默截断。

新增业务错误必须带 `messageKey` 与参数，并同时补 `i18n/messages.properties` 与 `messages_en.properties`；`ApiMessageAdvice` 只为没有 key 的响应按业务码补安全兜底译文。不得让客户端用文案判断权限或是否重试——判定依据只有 HTTP 状态码与业务码。

需要客户端分支处理的业务码一律登记在 `ApiBusinessCode`（`euframe-core`），并按 `<HTTP 状态码><两位序号>` 分配。**不要在各模块里再声明重复的码常量**——历史上 40101/40102 曾在四个地方各写一遍，改一处漏三处。新增码必须同时：在登记类里写明客户端行为、在 `ApiMessageAdvice` 补默认 messageKey、更新前端 `api-business-code.ts` 与对应分支，并加一条锁定该契约的测试。

## 10. 功能开发的可审查交付

提交说明至少写清：触发问题或需求、业务不变量、所属领域、授权主体和对象范围、请求/响应兼容性、事务和故障边界、容量上限、验证结果。数据库变更还需锁/回填/备份/恢复方案；新跨模块调用需标出端口及适配器归属。

评审必须检查以下实际行为：

- 匿名、本人、他人、EDITOR/ADMIN、失效会话分别能读写哪些对象；标题、数量、摘要、链接也算信息披露。
- 重复请求、同一对象并发写、事务失败、依赖不可用、客户端取消、页面卸载及迟到响应如何处理。
- 单页 SQL 数是否随结果条数增长，是否取无关大字段，是否有不受限 Map/缓存/队列/DOM，是否在请求线程中持连接等待远端。
- JPA 相等性、懒加载、实体序列化、BeanUtils 默认复制是否扩大数据暴露。对外投影应显式枚举字段，不能把“字段名恰好相同”当授权。
- 测试是否验证了真实代理、事务提交/回滚、SQL 和浏览器边界；不要用与实现同构的 Mockito 调用计数代替关键行为。

命名遵循现有领域语言：后端类型用 `CreateTopicCommand`、`MediaUploadSessionPort` 等可辨责任的名称；方法表达动作或查询意图；前端组件 PascalCase、组合函数 `useX`、类型/映射放 model/presentation。避免新增 `Manager`/`Utils` 大杂烩、空壳 service、万能 DTO 和混合领域目录。拆组件按独立变化原因和状态生命周期，不按固定行数阈值。

本规范不是宣称历史代码已全部合规。触及迁移区时至少不扩大旧依赖，并优先修正与本次功能相关的边界；未处理事项必须进入缺陷台账并写验收条件。
