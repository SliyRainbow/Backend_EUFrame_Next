# EUFrame NEXT · 后端

小马同人内容收录与整理平台的后端服务。提供五类作品（视频 / 音乐 / 图集 / 文学 / 游戏）的
浏览与投稿、论坛、评论收藏、账号成长、私信通知与弹幕、媒体分片上传与对象存储交付，
以及推荐、商城与商户经营、运营后台。

配套前端：[Frontend_EUFrame_Next](https://github.com/SliyRainbow/Frontend_EUFrame_Next)

团队内部规范、业务设计和缺陷台账仅保留在本地 `docs/`，不纳入 Git 跟踪，也不随克隆分发。当前职责及允许依赖由 `euframe-server/src/test/resources/architecture/module-boundaries.json` 与自动化门禁共同约束。

---

## 技术选型

| 层次 | 选型 |
| --- | --- |
| 运行时 | Java 21、Spring Boot 3.5.16、Spring MVC、Spring Security |
| 持久化 | PostgreSQL 17；Spring Data JPA 与 `NamedParameterJdbcTemplate` 并存；Flyway 管理结构 |
| 缓存 / 消息 | Redis 7（缓存、限流、JWT 吊销）、RabbitMQ 4（outbox 事件派发、STOMP relay） |
| 实时 | WebSocket（STOMP over SockJS），外部 broker relay |
| 对象存储 | 自定义 SPI，实现有本地磁盘、S3 兼容（R2/MinIO/OSS/COS）、123 云盘 |
| 安全 | JWT（HttpOnly cookie）、自定义 CSRF 头、ClamAV 上传扫描、AES-256-GCM 加密后台凭据 |
| 可观测 | Actuator、Micrometer、Prometheus 端点 |
| 测试 | JUnit 5、Mockito、ArchUnit、Testcontainers |

---

## 架构说明

这是一个**模块化单体**：27 个 Maven 子模块包含业务实现、公开契约、基础设施、组合入口和测试支持，
数据库按业务域分 14 个 schema。模块边界是编译期约束，不是部署边界。

内容、论坛、互动、收藏、审核这几个核心模块采用**端口-适配器（六边形）**风格：

```
adapter/in/web  →  application/{port/in, port/out, 用例服务}  →  adapter/out/{persistence,...}
                              ↑
                        domain/model（按业务规则复杂度设置）
```

跨模块协作走 `*-contract` 或 core 的稳定契约（接口、不可变值对象及无框架依赖的纯映射，
不含持久化类型），具体桥接在 `euframe-server/config/*Adapter` 中装配。

`ArchitectureRulesTest`（ArchUnit）在构建期强制：构造器注入、Controller 不碰仓储、
公开契约不泄漏 JPA 类型、应用层不依赖适配器、存储 SPI 不依赖业务模块与厂商 SDK。

> **如实说明**：上述六边形结构目前覆盖 content / forum / interaction / collection / moderation
> 五个模块。`euframe-user` 与 `euframe-message` 仍有应用层直接依赖适配器的迁移区，
> ledger 与 notification 已完成出站端口化；admin/search 采用薄组合，system 等按具体职责组织，不要求统一层数。
> 已合规模块保持依赖方向规则；user/message 现有 13 类、77 条适配器依赖按具体边冻结，只能减少，不能悄悄扩大。ledger 已使用出站端口。模块依赖规则由架构测试验证，数据库变更通过 Flyway 迁移并在真实数据库上测试。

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

---

## 本地运行

### 1. 依赖服务

PostgreSQL 17、Redis 7、RabbitMQ 4（含 STOMP 插件），以及启用病毒扫描时使用的 ClamAV。编排文件与凭据在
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
| `dev` | 本地：开 Swagger、关 ClamAV 扫描、本地磁盘存储、cookie 不要求 HTTPS |
| `preview` | 预览站：HTTPS cookie、严格 CORS、开 Swagger |
| `prod` | 正式站：HTTPS cookie、严格 CORS、关 Swagger |

```bash
java -Dspring.profiles.active=dev -jar euframe-server/target/euframe-server-1.0.0.jar
```

> 不加 `-Dspring.profiles.active=dev` 直接启动时，恶意文件扫描模式是 `clamav`；
> 若 ClamAV 未运行，聚合健康检查会是 DOWN，且媒体上传的完成阶段会失败（设计上是 fail-closed）。

### 4. 构建与测试

```bash
mvn -B clean verify    # 清除旧 class + 全部测试 + 打包
mvn -B test            # 只跑测试
```

集成测试通过 Testcontainers 启动临时 PostgreSQL 16 / Redis / RabbitMQ / MinIO，**不会读写开发数据库**，
因此需要本机 Docker 可用。MinIO 根据固定上游源码构建，要求和验收命令见
[测试镜像说明](euframe-storage-adapter/src/test/resources/minio/README.md)。测试数量以本次 Surefire 报告为准，不能把缺少 Docker 而跳过的测试计为通过。

GitHub `quality` 工作流执行构建、测试、生产依赖 SBOM 生成与 OSV 漏洞审计。
扫描规则见 `scripts/audit-maven-sbom.mjs`；Spring 公告的适用性条件、证据与复核期限在 `config/dependency-exposure.json` 中维护，由测试和审计脚本强制验证。

`mvn -B dependency-check:check` 可执行 OWASP 依赖漏洞扫描（CVSS ≥ 7.0 阻断构建）；
首次运行需下载 NVD 数据库，耗时较长，因此未接入默认 CI 流水线。

---

## R2 轻量确认

默认 `full` 模式会回读完整对象，计算摘要并执行配置的扫描器。部署希望保留浏览器直传、避免大文件在应用服务器二次落盘时，可显式配置：

```dotenv
APP_CONTENT_MEDIA_INSPECTION_MODE=metadata
APP_CONTENT_MALWARE_SCAN_MODE=disabled
APP_CONTENT_MEDIA_UPLOAD_SESSION_TTL=PT24H
EUFRAME_READINESS_CONTRIBUTORS=readinessState,db,redis,rabbit
```

S3/R2 二进制作品先核对 HEAD 大小，再携带 `If-Match` 读取最多 4 KiB 的文件头；站内小图最多读取 4 MiB，用于保留尺寸限制。适配器严格检查 206、Content-Range、长度和 ETag，服务器忽略 Range 时会中止响应，避免意外回读完整文件。分片签名的 Content-Length 绑定、真实 ListParts 校验、配额、所有权与媒体读取鉴权仍然执行。

没有读完整对象时，`sha256` 为 `null`；存储 ETag 单独记录，不能当作 SHA-256。缓存验证器会使用资产身份、版本和更新时间。元数据明确记录 `NOT_SCANNED`，文件头检查不提供病毒检测或压缩包内部检查能力。文本文件仍执行全文格式检查；未实现有界读取的存储适配器保留完整检查。需要恢复完整病毒扫描时，应切回 `full` 并恢复相应健康检查依赖。

5 GiB 上传在普通网络下可能超过原来的 30 分钟会话期限；较长的会话期限用于断点恢复，不延长单个分片许可的短期有效期。模式切换应先验证数据库迁移与上传链路，再停止不再需要的扫描服务。

## 数据库

结构由 Flyway 版本化管理，源码当前到 V101。SQL 位于 `euframe-server/src/main/resources/db/migration`，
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
