# EUFrame NEXT · 后端

小马同人内容收录与整理平台的后端服务。提供五类作品（视频 / 音乐 / 图集 / 文学 / 游戏）的
浏览与投稿、论坛、评论收藏、账号成长、私信通知与弹幕、媒体分片上传与对象存储交付，
以及推荐、商城与商户经营、运营后台。

配套前端：[Frontend_EUFrame_Next](https://github.com/SliyRainbow/Frontend_EUFrame_Next)

团队内部规范、业务设计和运行手册仅保留在本地 `docs/`，不纳入 Git 跟踪，也不随克隆分发。当前职责及允许依赖由 `euframe-server/src/test/resources/architecture/module-boundaries.json` 与自动化门禁共同约束。

---

## 技术选型

| 层次 | 选型 |
| --- | --- |
| 运行时 | Java 21、Spring Boot 3.5.16、Spring MVC、Spring Security |
| 持久化 | PostgreSQL 17；Spring Data JPA 与 `NamedParameterJdbcTemplate` 并存；Flyway 管理结构 |
| 缓存 / 消息 | Redis 7（缓存、限流、JWT 吊销）、RabbitMQ 4（outbox 事件派发、STOMP relay） |
| 实时 | WebSocket（STOMP over SockJS），外部 broker relay |
| 对象存储 | 自定义 SPI，实现有本地磁盘、S3 兼容（R2/MinIO/OSS/COS）、123 云盘 |
| 安全 | JWT（HttpOnly cookie）、自定义 CSRF 头、全局上传格式白名单/黑名单与内容格式校验、AES-256-GCM 加密后台凭据 |
| 可观测 | Actuator、Micrometer、Prometheus 端点 |
| 测试 | JUnit 5、Mockito、ArchUnit、Testcontainers |

---

## 架构说明

这是一个**模块化单体**：27 个 Maven 子模块包含业务实现、公开契约、基础设施、组合入口和测试支持，
数据库按业务域分 14 个 schema。模块边界是编译期约束，不是部署边界。

内容、论坛、互动、收藏、审核、商城、动态与推荐的应用核心采用**端口-适配器（六边形）**风格：

```
adapter/in/web  →  application/{port/in, port/out, 用例服务}  →  adapter/out/{persistence,...}
                              ↑
                        domain/model（按业务规则复杂度设置）
```

跨模块协作走 `*-contract` 或 core 的稳定契约（接口、不可变值对象及无框架依赖的纯映射，
不含持久化类型），具体桥接在 `euframe-server/config/*Adapter` 中装配。

`ArchitectureRulesTest`（ArchUnit）在构建期强制：构造器注入、Controller 不碰仓储、
公开契约不泄漏 JPA 类型、应用层不依赖适配器、存储 SPI 不依赖业务模块与厂商 SDK。

> **边界说明**：应用核心的适配器依赖规则覆盖 content / forum / interaction / collection / moderation /
> commerce / feed / recommendation。`euframe-user` 与 `euframe-message` 仍有应用层直接依赖适配器的迁移区，
> ledger 与 notification 已完成出站端口化；admin/search 采用薄组合，system 等按具体职责组织，不要求统一层数。
> 会话读取由 `JdbcAccessSessionVerifier` 直接实现稳定契约，一条 SQL 校验会话、账号状态与令牌版本，避免仅为目录形式增加转发服务。
> 已合规模块保持依赖方向规则；user/message 迁移区按已审查的类清单与具体依赖边冻结，只能减少，不能悄悄扩大。当前基线见 `ArchitectureRulesTest` 和 `legacy-adapter-dependencies.txt`，不另维护容易漂移的文档计数。模块依赖规则由架构测试验证，数据库变更通过 Flyway 迁移并在真实数据库上测试。

### 模块一览

| 模块 | 职责 |
| --- | --- |
| `euframe-core` | `Result` / `PageResult` / 业务异常 / 认证主体接口 / 运行策略 SPI |
| `euframe-security` | JWT 签发与校验、吊销黑名单、Redis 限流、可信代理 IP 解析 |
| `euframe-storage-contract` / `-adapter` | 对象存储 SPI、Local / S3 / 123pan 实现；R2 使用统一 S3 适配器，媒体网关属于交付方式。所有上传使用后台配置的存储位置，新增适配器须通过 `ObjectStorageProviderContract` |
| `euframe-*-contract` | user / content / forum / interaction / collection / recommendation / moderation / commerce 的跨模块公开契约 |
| `euframe-user` | identity 账号与关注与内容通行证、growth 签到任务经验、ledger 钱包流水 |
| `euframe-content` | 五类作品、feed 与搜索、创作与审核、分类体系、媒体资产与分片上传交付 |
| `euframe-interaction` | 作品点赞、评论与回复、评论点赞、提及通知 |
| `euframe-collection` | 收藏夹与收藏关系 |
| `euframe-forum` | 板块、帖子与回复、投票、评分、版主与审核 |
| `euframe-moderation` | 跨域举报与用户处罚 |
| `euframe-message` | 私信、通知、弹幕、在看人数、outbox 派发、WebSocket |
| `euframe-search` | 汇总内容 / 论坛 / 用户搜索 |
| `euframe-feed` / `euframe-recommendation` | 关注动态、兴趣与反馈、浏览历史、推荐召回排序与解释 |
| `euframe-commerce` | 商户、商品与库存、结算下单、支付、售后、结算提现 |
| `euframe-admin` | 运营后台入口与编排 |
| `euframe-system` | 站点配置、存储位置与凭据加密；用户主题和装扮归 user |
| `euframe-server` | 启动类、安全与缓存配置、跨模块组合适配器、Flyway 迁移、健康检查 |
| `euframe-testkit` | Testcontainers 共享测试基座 |

搜索的综合作品接口使用统一排序和分页返回五类作品，并提供对应卡片需要的类型字段；前端复用分区卡片。
搜索先按可见性、类型和排序选出当前页，再加载媒体预览与标签，避免深分页为全部命中作品加载卡片明细。
字幕、歌词等文本媒体沿用媒体会话授权与存储交付；上传管线保存的 UTF-8 `text/plain` 纳入允许预览的类型，避免 ASS/SSA 字幕因 MIME 判定被拒绝。
WebVTT 校验接受标准允许的单个 UTF-8 BOM。媒体范围读取通过存储 SPI 定位到请求偏移，
S3/123 云盘验证上游返回的范围与长度，S3 流提前关闭时中止传输，避免拖动进度或取消请求仍读取整份对象。
论坛草稿移动、编辑和发布在事务内锁定帖子，并重新检查当前板块的发帖门槛与作者禁言状态。
点赞与收藏的计数使用原子 upsert，首次互动也能创建缺失的统计行，重复请求不重复计数。
商城结算、取消与退款按 SKU ID 升序操作库存，避免反向订单形成行锁死锁；
库存 SQL 同时递增 SKU 乐观锁版本，过期商品编辑会返回冲突，不能覆盖已提交的扣减或回补。
买家订单状态筛选在数据库分页前执行；私信历史支持排他的 `beforeId` 游标，实时新消息不会推移已加载历史的边界。
私信与弹幕保留既有文本传输编码，客户端仅在传输层解码一次并使用纯文本节点呈现。
商城事件通知类型通过 V105 扩展为 `varchar(64)`，容纳退货寄回等长事件名称；升级时由 Flyway 执行。

---

## 本地运行

### 1. 依赖服务

PostgreSQL 17、Redis 7、RabbitMQ 4（含 STOMP 插件）。编排文件与凭据在
**工作区根目录**（本仓库的上一级）维护，不随后端仓库分发：

```bash
docker compose up -d
```

### 2. 配置

所有敏感配置通过环境变量注入，`application.yml` 中一律是 `${VAR}` 占位，仓库内不含任何真实凭据。
本地开发可在工作区根目录放一个 `.env`，`LocalEnvironmentDefaults` 会自动向上查找并加载
（作为最低优先级的默认值，系统环境变量与命令行参数仍可覆盖）。

必需变量：

```
EUFRAME_DB_URL / EUFRAME_DB_USERNAME / EUFRAME_DB_PASSWORD
EUFRAME_REDIS_HOST / EUFRAME_REDIS_PORT / EUFRAME_REDIS_USERNAME / EUFRAME_REDIS_PASSWORD
EUFRAME_RABBITMQ_HOST / EUFRAME_RABBITMQ_PORT / EUFRAME_RABBITMQ_USERNAME / EUFRAME_RABBITMQ_PASSWORD
EUFRAME_STOMP_HOST / EUFRAME_STOMP_PORT / EUFRAME_STOMP_LOGIN / EUFRAME_STOMP_PASSCODE
EUFRAME_JWT_SECRET
```

生产/预览环境另需 `EUFRAME_CONFIGURATION_MASTER_KEY`（32 字节 Base64，用于加密后台保存的
第三方存储凭据）。开发环境缺省时会在 `~/.euframe/configuration-master.key` 自动生成 ——
**换机器时这个文件必须一起迁移**，否则已加密的凭据永久无法解开。

### 3. Profile

默认 profile 为空，且**刻意不等价于 dev**：缺失 profile 绝不能把生产部署降级成开启 Swagger、
允许 HTTP cookie 的开发实例。

| profile | 用途 |
| --- | --- |
| `dev` | 本地：开 Swagger、本地磁盘存储、cookie 不要求 HTTPS |
| `preview` | 预览站：HTTPS cookie、严格 CORS、开 Swagger |
| `prod` | 正式站：HTTPS cookie、严格 CORS、关 Swagger |

```bash
java -Dspring.profiles.active=dev -jar euframe-server/target/euframe-server-1.0.0.jar
```

> 上传规则由后台“上传策略”统一管理，不因切换 profile 而绕过。
> 预览与生产环境的就绪检查默认依赖应用状态、数据库、Redis 与 RabbitMQ。

如果部署环境自定义了 `EUFRAME_READINESS_CONTRIBUTORS`，升级时应移除已退役组件的健康检查项；
当前默认值是 `readinessState,db,redis,rabbit`，不要让旧环境变量继续引用已删除的组件。

### 4. 构建与测试

```bash
mvn -B clean verify    # 清除旧 class + 全部测试 + 打包
mvn -B test            # 只跑测试
```

集成测试通过 Testcontainers 启动临时 PostgreSQL 17 / Redis / RabbitMQ / MinIO，**不会读写开发数据库**，
因此需要本机 Docker 可用。MinIO 根据固定上游源码构建，要求和验收命令见
[测试镜像说明](euframe-storage-adapter/src/test/resources/minio/README.md)。测试数量以本次 Surefire 报告为准，不能把缺少 Docker 而跳过的测试计为通过。

GitHub `quality` 工作流执行构建、测试、生产依赖 SBOM 生成与 OSV 漏洞审计。
扫描规则见 `scripts/audit-maven-sbom.mjs`；Spring 公告的适用性条件、证据与复核期限在 `config/dependency-exposure.json` 中维护，由测试和审计脚本强制验证。

`mvn -B dependency-check:check` 可执行 OWASP 依赖漏洞扫描（CVSS ≥ 7.0 阻断构建）；
首次运行需下载 NVD 数据库，耗时较长，因此未接入默认 CI 流水线。

浏览器写接口（包括登录、绑定和刷新）须发送 `X-EUFrame-CSRF: 1`。仅易支付的确切通知接口
`POST /api/commerce/payments/epay/notify` 豁免该浏览器请求头，支付服务仍校验商户、签名和金额并执行幂等落账。
GET 与表单 POST 回调均有完整 HTTP 集成测试；例外不覆盖充值、补单或其他支付路径。

QQ OAuth 的回调、登录交接与绑定均要求发起浏览器的 HttpOnly state Cookie，票据原子消费一次。
启用受限 Redis ACL 时，将 [QQ OAuth 键权限](euframe-user/src/main/resources/redis/qq-oauth-permissions.txt)
追加到现有应用账号；保留原有密码及命令限制。需要 GET、SET（TTL）、GETDEL 及 Lua 比较删除权限，
缺少 `oauth:qq:handoff:*` 会导致已绑定账号登录失败。升级前生成的无浏览器绑定票据须重新发起 QQ 登录。
QQ 令牌交换由 `QqIdentityProvider` 的 HTTP 适配器负责，固定访问 QQ 来源、禁止跟随重定向，并限制响应大小与超时。
state Cookie 仅属于发起登录的主机，登录发起与回调须使用同一主机。部署到 next / nextdev 时，
需在 QQ 平台分别确认 `https://next.eqmemory.cn/api/auth/qq/callback` 和
`https://nextdev.eqmemory.cn/api/auth/qq/callback` 可用，不能由父域名审核结果推断子域名已获准。

---

## 上传策略与轻量确认

后台 `upload_policy` 使用一套全局 `extensionMode`（`ALLOWLIST` / `BLOCKLIST`）和 `extensions`。
白名单只允许选中的后缀；黑名单禁止选中的后缀，允许其余受支持格式。名单为空时，白名单关闭全站新上传，黑名单不额外禁用格式。
媒体类别仍须与文件格式匹配，黑名单不会使未知格式成为可上传文件。公开设置下发最终允许的格式，不要求上传客户端重复解释两种模式。

大小独立使用 `imageMaxSizeMb`、`videoMaxSizeMb`、`audioMaxSizeMb`、`archiveMaxSizeMb` 等字段，按 MiB 计算。
头像、Banner、店铺图片和作品图片共用 `imageMaxSizeMb`；原 `siteImage` 公开键继续返回相同的图片规则，后台不再提供独立的小图大小设置。
可配置视频 5120、图片 1024、音频 2048、游戏资源 10240 MiB；站内图片仍检查像素尺寸，存储适配器与每日配额也仍可施加更低的上限。

旧分类名单读取时保守合并为全局白名单，共用后缀在任一旧用途禁用时都不自动放行；旧图片大小先取更严格值。
管理端下次保存时，在已有行锁内转成统一配置并清除退役字段，不新增表或数据库迁移。
管理界面与后端应同步发布；旧编辑器提交退役的分类后缀字段时会被拒绝，不会静默覆盖全局名单。
新建或复用上传会话、分片授权、代理上传，以及前台确认和后台恢复任务，都使用同一应用层校验器。
确认任务在存储操作前、资产登记前各复查一次当前规则，不能用旧会话绕过管理员后来设置的限制。

未配置的字段使用初始规则；全局名单非法时关闭全站新上传，大小字段非法时关闭受影响类别；配置读取失败返回 503，暂停上传并保留可重试任务，
不恢复成更宽松的默认白名单。查询已完成资产、取消上传和失败对象回收不依赖当前是否允许上传。

二进制对象默认采用轻量确认，不再提供检查模式切换或扫描服务配置。保留大文件断点恢复时，可调整会话期限：

```dotenv
APP_CONTENT_MEDIA_UPLOAD_SESSION_TTL=PT24H
```

S3/R2 二进制作品先核对 HEAD 大小，再携带 `If-Match` 读取最多 4 KiB 的文件头；站内小图最多读取 4 MiB，用于保留尺寸限制。适配器严格检查 206、Content-Range、长度和 ETag，服务器忽略 Range 时会中止响应，避免意外回读完整文件。分片签名的 Content-Length 绑定、真实 ListParts 校验、配额、所有权与媒体读取鉴权仍然执行。

没有读完整对象时，`sha256` 为 `null`；存储 ETag 单独记录，不能当作 SHA-256。缓存验证器会使用资产身份、版本和更新时间。
文本文件仍以固定大小缓冲区执行全文 UTF-8/格式检查和 SHA-256 计算；未实现有界读取的存储适配器保留流式完整检查。
检查器不生成临时文件、不将全文一次性载入内存，也不写入病毒扫描结果。

普通 APK 改成 `.png` 等图片后缀会因文件头不匹配被拒绝，浏览器和对象元数据中的 MIME 声明都不能替代内容检查。
APK 与 ZIP 共用容器签名，当前不识别 APK 改成 ZIP、压缩包内的文件或精心构造的混合格式；后缀名单和文件头检查不能作为这些情形或病毒检测的保证。
管理员收紧规则后，已签发的短期直传地址在过期前仍可能接收分片，
但后端会拒绝新的分片授权和资产登记，并通过已有的失败/过期清理任务回收对象，不能把策略变更描述成即时撤销存储服务签名。

5 GiB 上传在普通网络下可能超过原来的 30 分钟会话期限；较长的会话期限用于断点恢复，不延长单个分片许可的短期有效期。

存储通过 `ObjectStorageProvider` 与 `ObjectStorageProviderFactory` 扩展，Spring Boot 自动配置发现插件，后台依据适配器描述生成连接表单。
新建或更新已有适配器的存储位置可热生效；新插件代码需安装到应用类路径并由启动过程加载。切换默认位置只影响新上传，已有资产继续引用原位置。

| 渠道 | 当前实现与上传路径 | 确认检查 |
| --- | --- | --- |
| 本地磁盘 | `PROXY_MULTIPART`，浏览器分片到应用服务器，本地分片支持恢复 | 读取本地对象流 |
| S3 / Cloudflare R2 | `DIRECT_MULTIPART`，浏览器直接向对象存储发送分片，以存储服务的 ListParts 恢复 | 二进制对象使用有界文件头读取 |
| 123 云盘 | `MANAGED_MULTIPART`，服务器暂存分片、合并并按 OpenAPI 转传；续传依据本地暂存与恢复日志 | 当前仍下载对象流检查；大文件确认可能耗时较长 |
| 七牛 | 尚无独立原生适配器；若使用 S3 兼容接口需对签名、分片、Range 与 CORS 做实际验收 | 不列为已验证渠道 |

## 媒体库与小说下载

创作中心媒体库复用 `/api/content/media-assets` 的所有者过滤与游标分页。`PATCH /{id}` 重命名只改文件名，
保留资产 ID、存储键和扩展名；`DELETE /{id}` 先校验归属及引用，再在同一事务里标记删除并登记清理任务。
正文、修订稿与站内地址引用有数据库约束防止并发误删；列表标注使用中的文件，未引用的公开图片也可以清理。
站内图片引用投影随头像、帖子、评论、商品、装扮、主题及站点配置事务更新。后台任务按批次删除对象，失败持久化重试。

小说的 `/api/content/articles/{id}/export?format=TXT|EPUB|MOBI` 使用线上已发布章节，沿用作品可见性、内容分级与下载限流。
TXT 使用 UTF-8（带 BOM），EPUB 包含标准目录与元数据；MOBI 由 Calibre 将同一 EPUB 转换为兼容文件。
当前导出是文本阅读版本，正文插图保留为文字说明，不读取外站资源。单本正文上限 32 MiB，每个应用实例最多同时生成两本，
转换超时 60 秒，文件以私有、不可缓存的附件返回，并在发送结束或断开时清理临时文件。

提供 MOBI 的服务器须安装 [Calibre](https://calibre-ebook.com/download)，将 `ebook-convert` 放入 PATH，或设置
`EUFRAME_EBOOK_CONVERTER` 为可执行文件的绝对路径。TXT、EPUB 无需外部转换器。验证真实 MOBI 转换时同样设置该变量，
运行 `EbookFileWriterTest`；未提供转换器时该项测试会明确跳过，不计为验证通过。

## 数据库

结构由 Flyway 版本化管理。SQL 位于 `euframe-server/src/main/resources/db/migration`，
V42、V48、V65、V68 是 `euframe-server/src/main/java/db/migration` 下的 Java migration。实际部署版本须查询该环境的 Flyway 历史。
运行期 `ddl-auto: validate`，**绝不允许 Hibernate 自动改表**。

14 个业务 schema：`identity` `growth` `ledger` `content` `interaction` `collection`
`forum` `moderation` `message` `system` `commerce` `recommendation` `decoration` `theme`。

注意：`content` schema 的触发器与 PL/pgSQL 函数承载完整性规则
（媒体引用登记 `article_media` 的同步、分类维度单选与父子成环校验、扩展表类型一致性）。
修改相关逻辑时只改 Java 聚合是不够的，必须同步迁移脚本。

---

## 目录

```
euframe-*/            27 个业务、契约与基础模块
infrastructure/
  cloudflare/media-gateway/   R2 私有桶签名读取网关（Cloudflare Worker，独立部署）
.github/workflows/    CI
config/              Checkstyle 规则与依赖漏洞适用性条件
scripts/             本地启动与 CI 漏洞审计
docs/                团队本地资料（不跟踪、不上传）
```

媒体网关是独立的边缘运行时，不属于 Spring Boot 进程：上传由后端签发绑定大小的 S3 分片许可，浏览器直接传对象存储；读取由应用先做业务授权，再交给 Worker 验证媒体许可与会话，验证后共享规范对象路径的 CDN 缓存。Java 签名器与 Worker 的协议向量在两端都有测试。因此 JavaScript 放在 `infrastructure/` 是部署边界的体现，删除目录前必须先完成对应交付模式的迁移，而不能只看后端登录鉴权是否使用它。

`LiveBrowserSmokeIT` 可在一次性 PostgreSQL、Redis 和 RabbitMQ 容器中联动前端执行真实浏览器测试。通过 `-Dtest=LiveBrowserSmokeIT -Dsurefire.failIfNoSpecifiedTests=false -Deuframe.frontend=<前端绝对路径>` 显式选择它；默认使用本地临时媒体。需要真实 R2 时，仅向后端测试进程注入 `EUFRAME_R2_SMOKE=true`、`EUFRAME_R2_ENDPOINT`、`EUFRAME_R2_BUCKET`、`EUFRAME_R2_ACCESS_KEY_ID`、`EUFRAME_R2_SECRET_ACCESS_KEY`。此模式只运行隔离的 R2 投稿用例，使用 `http://127.0.0.1:3000`（须已在桶 CORS 中允许），不修改桶配置；凭据不传给前端进程，测试结束只清理该临时数据库生成的确切对象。不得指向生产数据库或真实站点运行。

只验证媒体库与小说下载时，增加 `-Deuframe.browser-spec=creator-media-export.spec.ts` 并配置 `EUFRAME_EBOOK_CONVERTER`。
只验证 QQ 浏览器绑定与深层正文 SSR 时，使用 `-Deuframe.browser-spec=security-boundaries.spec.ts`。
该用例使用合成 QQ 交接票据，真实执行后续 Redis、数据库、HTTP、Cookie 和浏览器流程；不代表已验证 QQ 外部令牌交换。
不指定 `euframe.browser-spec` 时运行完整浏览器套件，商城完成后在同一隔离数据库上追加财务结算/提现阶段。
完整套件包含 GreenMail 注册/改邮箱/密码恢复、账号权益、五类作品发布与修订审核、商城售后、私信、弹幕和后台权限/配置操作。
论坛审核策略需要单独运行 `-Deuframe.browser-spec=forum-governance.spec.ts`，覆盖版主、举报、处罚与解除；
它使用需要审核的论坛配置，避免改变普通发帖用例的业务前提。外部真实支付、QQ 人工授权不由合成夹具代替。

查询容量基线可运行 `mvn -pl euframe-content,euframe-message -am -Dtest=ContentQueryCapacityTest,ChatQueryCapacityIntegrationTest -Dsurefire.failIfNoSpecifiedTests=false -Dcapacity.rows=100000 test`。
结果与 PostgreSQL 执行计划分别输出至模块 `target/capacity-sql.json`、`target/chat-capacity-sql.json`；
测试同时核对分页、排序、权限和历史游标，不设置易抖动的耗时阈值，也不将本机串行查询时间当作生产 p95/p99。
数据库升级及已有媒体引用回填由 `MediaLibraryMigrationTest` 验证；快照与正式迁移由 `IntegrationSchemaMatchesMigrationsTest` 比较。
测试报告、浏览器截图、日志和各模块 `target/` 是生成物，可在验证结束且相关进程停止后清理；保留测试源码、协议夹具、正式迁移与集成测试快照。
