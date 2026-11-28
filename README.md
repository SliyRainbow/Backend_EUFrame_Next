# EUFrame NEXT · 后端

**EUFrame NEXT** 是新一代小马（MLP / Brony）同人作品收录与交流平台，这是它的后端仓库。

同人圈子里的稿件形态很杂，有分集视频和弹幕、带歌词的同人专辑、高清插画图集、几十章的长篇连载，也有独立打包的同人游戏。过去这些内容大多散落在各处，时间一长很容易失联。我们做这个项目的初衷，是把五类作品的归档阅读、社区讨论、周边市集以及日常审阅都收拢到一套干净的系统里，好好整理、长期维护下去。

配套前端：[Frontend_EUFrame_Next](https://github.com/SliyRainbow/Frontend_EUFrame_Next)

---

## 技术栈

| 层次 | 选型 |
| :--- | :--- |
| 运行时与框架 | Java 21、Spring Boot 3.5.16、Spring MVC、Spring Security |
| 数据库 | PostgreSQL 19，Spring Data JPA 与 `NamedParameterJdbcTemplate` 混用，Flyway 管理迁移 |
| 缓存与消息 | Redis 8（缓存、限流、令牌吊销、推荐去重）、RabbitMQ 4（Outbox 事件、STOMP 转发） |
| 实时通信 | WebSocket（STOMP over SockJS） |
| 对象存储 | 自研存储 SPI（支持本地磁盘、S3 / Cloudflare R2 / MinIO / OSS / COS）+ Cloudflare Worker 媒体网关 |
| 安全 | HttpOnly Cookie 会话、`X-EUFrame-CSRF` 请求头校验、AES-256-GCM 凭据加密、文件头格式检查 |
| 测试与监控 | JUnit 5、Mockito、ArchUnit、Testcontainers、GreenMail、Actuator / Prometheus |

---

## 架构说明

整个后端是一个 **27 子模块的模块化单体**，打包出来只有一个可运行实例，PostgreSQL 按业务切成 **14 个 Schema**。模块边界靠 Maven 依赖和构建期的 ArchUnit 测试（`ArchitectureRulesTest`）卡死，不靠口头约定。

### 整体结构

```mermaid
flowchart TB
    Client["浏览器 / Nuxt SSR"]
    Worker["Cloudflare Worker 媒体网关"]

    subgraph Server["euframe-server（启动入口 · 安全过滤链 · 跨模块桥接装配）"]
        direction TB
        Thin["编排与支撑：admin · search · system · security"]
        HexContent["内容与社区（六边形）：content · forum · interaction · collection · moderation"]
        HexPlatform["交易与用户（六边形）：commerce · user · message · feed · recommendation"]
        Contracts["公开契约：euframe-core · euframe-*-contract · storage-contract"]
    end

    PG[("PostgreSQL 19（14 Schema）")]
    Redis[("Redis 8")]
    MQ[("RabbitMQ 4（STOMP / Outbox）")]
    Storage[("对象存储（本地 / S3·R2）")]

    Client -->|"REST / STOMP"| Server
    Client -->|"签名媒体读取 / 分片直传"| Worker
    Worker --> Storage
    Thin --> Contracts
    HexContent --> Contracts
    HexPlatform --> Contracts
    Server --> PG
    Server --> Redis
    Server --> MQ
    Server --> Storage
```

### 业务模块内部结构

内容、论坛、互动、收藏、商城、用户、消息、推荐和举报模块内部按**端口与适配器（六边形）**拆分；`admin`、`search`、`system` 等模块逻辑相对直接，保持轻薄分层，不硬套目录：

```mermaid
flowchart LR
    Web["adapter/in/web（Controller）"] --> InPort["port/in（用例接口）"]
    InPort --> App["application（用例服务与事务）"]
    App --> Domain["domain（实体与业务规则）"]
    App --> OutPort["port/out（出站端口）"]
    OutPort --> Persistence["adapter/out（JPA / JDBC / 存储 / 消息）"]
```

- **跨模块通信**：模块之间不直接引用对方的实现类，只依赖 `*-contract` 或 `euframe-core` 里的接口与纯值对象（不含 JPA 实体），具体桥接统一放在 `euframe-server/config/*Adapter` 里装配。
- **架构检查**：Controller 直连 Repository、应用层反向依赖适配器、公开契约泄漏持久化类型、存储 SPI 耦合业务模块等情况，在跑测试时都会被 `ArchitectureRulesTest` 直接拦截。

### 模块一览

| 模块 | 职责 |
| :--- | :--- |
| `euframe-core` | `ApiData` / `PageResult`、业务异常、认证主体接口、运行时配置 SPI、敏感词匹配 |
| `euframe-security` | JWT 签发校验、吊销黑名单、Redis 限流、可信代理 IP 解析 |
| `euframe-storage-contract` / `-adapter` | 对象存储 SPI，以及本地磁盘、S3 兼容适配器 |
| `euframe-*-contract` | `user` / `content` / `forum` / `interaction` / `collection` / `recommendation` / `moderation` / `commerce` 公开契约 |
| `euframe-user` | 账号与认证（含 QQ 登录）、隐私设置、高级通行证、签到与成长等级、钱包流水 |
| `euframe-content` | 五类作品读写与审核、分类与标签、用户文档、个人媒体库、电子书导出、分片上传 |
| `euframe-interaction` | 作品点赞、评论与楼中楼回复、评论审核、`@` 提及通知 |
| `euframe-collection` | 收藏夹与收藏公开范围 |
| `euframe-forum` | 版块、帖子与草稿、话题、投票、版主管理、首页焦点 |
| `euframe-moderation` | 举报受理与账号处罚 |
| `euframe-message` | 私信、系统通知、视频弹幕、在看人数、Outbox 派发、WebSocket 安全 |
| `euframe-search` | 作品、帖子、用户搜索与标签筛选 |
| `euframe-feed` / `euframe-recommendation` | 关注动态、浏览历史、推荐召回排序与曝光记录 |
| `euframe-commerce` | 商户入驻、商品与规格库存、折扣、购物车结算、支付回调、售后、提现 |
| `euframe-system` | 站点设置、一言句库、存储位置管理与凭据加密 |
| `euframe-admin` | 运营后台与审阅工作台接口编排 |
| `euframe-server` | 启动类、安全过滤链、跨模块桥接、Flyway 迁移脚本 |
| `euframe-testkit` | Testcontainers 集成测试公共基座 |

---

## API 接入

网站、官方 App 与开发者应用的接入方式、目录可见性、响应契约、密钥轮换及兼容策略见 [API 接入规范](api/README.md)。[全部业务 HTTP 操作](api/operations.tsv)随构建验证。

## 本地启动

### 1. 启动依赖容器

本地需要 PostgreSQL、Redis 和带 STOMP 插件的 RabbitMQ。编排文件在 [`infrastructure/local-development/`](infrastructure/local-development/README.md)，镜像版本固定在 [`middleware-images.properties`](infrastructure/local-development/middleware-images.properties) 里，工作区根目录直接起就行：

```bash
docker compose up -d
```

### 2. 配置环境变量

仓库里不放真实密码，`application.yml` 全用 `${VAR}` 占位。本地开发可以在工作区根目录建一个 `.env`（启动时会自动向上查找，优先级低于系统环境变量和命令行参数）：

```dotenv
EUFRAME_DB_URL=jdbc:postgresql://127.0.0.1:5432/euframe
EUFRAME_DB_USERNAME=...
EUFRAME_DB_PASSWORD=...

EUFRAME_REDIS_HOST=127.0.0.1
EUFRAME_REDIS_PORT=6379
EUFRAME_REDIS_USERNAME=...
EUFRAME_REDIS_PASSWORD=...

EUFRAME_RABBITMQ_HOST=127.0.0.1
EUFRAME_RABBITMQ_PORT=5672
EUFRAME_RABBITMQ_USERNAME=...
EUFRAME_RABBITMQ_PASSWORD=...

EUFRAME_STOMP_HOST=127.0.0.1
EUFRAME_STOMP_PORT=61613
EUFRAME_STOMP_LOGIN=...
EUFRAME_STOMP_PASSCODE=...

EUFRAME_JWT_SECRET=替换成足够长的随机字符串
```

线上和预览环境还需要配 `EUFRAME_CONFIGURATION_MASTER_KEY`（32 字节 Base64），用来加密后台填写的对象存储密钥。本地没配时会在 `~/.euframe/configuration-master.key` 自动生成一份；以后如果换电脑或迁移开发库，记得把这个文件一块拷走，不然库里加密过的存储配置就解不开了。

### 3. 指定运行 Profile

默认不激活任何 profile，也不会自动回退到 `dev`，防止线上漏配参数时误开 Swagger 或放宽 Cookie 限制：

| Profile | 用途 |
| :--- | :--- |
| `dev` | 本地开发：开 Swagger、允许本地磁盘存储、Cookie 不强制 HTTPS |
| `preview` | 预览站：强制 HTTPS Cookie、严格 CORS（配 `EUFRAME_ALLOWED_ORIGINS`）、保留 Swagger |
| `prod` | 正式站：强制 HTTPS Cookie、严格 CORS、关闭 Swagger |

```bash
java -Dspring.profiles.active=dev -jar euframe-server/target/euframe-server-1.1.0.jar
```

补充说明：
- 小说导出 TXT 和 EPUB 由 Java 直接生成；如果要提供 **MOBI** 下载，机器上需安装 [Calibre](https://calibre-ebook.com/download)，让 `ebook-convert` 在 `PATH` 中可见，或用 `EUFRAME_EBOOK_CONVERTER` 指向可执行文件。
- 如果 Redis 开了受限 ACL 又需要跑 QQ 登录，请把 [`qq-oauth-permissions.txt`](euframe-user/src/main/resources/redis/qq-oauth-permissions.txt) 里的键权限加给应用账号。

---

## 上传策略与轻量确认

文件上传与读取通过 `ObjectStorageProvider` SPI 对接不同后端，允许的后缀（白名单/黑名单）和大小上限统一在后台「上传策略」里维护：

| 渠道 | 上传路径 | 确认检查 |
| :--- | :--- | :--- |
| 本地磁盘 | `PROXY_MULTIPART`（分片传给应用服务，支持断点恢复） | 读取本地文件流核验 |
| S3 / Cloudflare R2 | `DIRECT_MULTIPART`（后端签发限长分片地址，浏览器直传对象存储） | `HEAD` 核对大小 + `Range` 读前 4 KiB 校验文件头（站内图片最多读 4 MiB 查尺寸） |

大文件断点续传的会话保留时间可通过 `APP_CONTENT_MEDIA_UPLOAD_SESSION_TTL`（例如 `PT24H`）调整。

[`infrastructure/cloudflare/media-gateway/`](infrastructure/cloudflare/media-gateway/README.md) 是独立部署的 Cloudflare Worker。私有桶里的媒体先由后端查完作品分级、通行证或订单权限并签发短期许可，再由 Worker 验签放行并复用 CDN 缓存。

数据库运行期固定 `ddl-auto: validate`，不允许 Hibernate 自动改表，所有表结构和触发器变更一律走 `euframe-server/src/main/resources/db/migration` 下的 Flyway 脚本。

---

## 测试

```bash
mvn -B test            # 跑单元与集成测试（含 Checkstyle 和 ArchUnit 检查）
mvn -B clean verify    # 清理、跑完所有测试并打包
```

集成测试会用 Testcontainers 临时拉起 PostgreSQL、Redis、RabbitMQ 和 MinIO（见 [MinIO 测试镜像说明](euframe-storage-adapter/src/test/resources/minio/README.md)），邮件走内存里的 GreenMail，不会碰本机开发库，跑之前把 Docker 打开就行。

如果本机同时拉了前端仓库，可以用 `LiveBrowserSmokeIT` 连着前端跑一遍浏览器回归：

```bash
mvn -Dtest=LiveBrowserSmokeIT \
    -Dsurefire.failIfNoSpecifiedTests=false \
    -Deuframe.frontend="/abs/path/to/[Frontend]euframe-community" \
    test
```

推送和 PR 会自动触发 GitHub Actions 的 `quality` 检查，跑完编译、测试以及生产依赖的 SBOM 漏洞核对；跨仓库浏览器联测可在 Actions 的 `browser-integration` 里手动触发。

---

## 目录速览

```text
euframe-*/                         27 个业务、契约与基础模块
infrastructure/
  local-development/               本地中间件容器编排模板
  cloudflare/media-gateway/        R2 私有桶签名网关（Cloudflare Worker）
config/                            Checkstyle 规则与依赖漏洞适用性记录
scripts/                           本地辅助与依赖审计脚本
.github/workflows/                 CI 与跨仓库浏览器测试配置
```
