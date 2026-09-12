# EUFrame NEXT · 后端

小马同人内容收录与整理平台的后端服务。提供五类作品（视频 / 音乐 / 图集 / 文学 / 游戏）的
发布与浏览、论坛、评论收藏、账号成长、私信通知与弹幕、媒体分片上传与对象存储交付，
以及一套运营后台。

配套前端：[Frontend_EUFrame_Next](https://github.com/SliyRainbow/Frontend_EUFrame_Next)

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

这是一个**模块化单体**：21 个 Maven 模块装配进单个 Spring Boot 进程，按限界上下文划分，
数据库按业务域分 10 个 schema。模块边界是编译期约束，不是部署边界。

内容、论坛、互动、收藏、审核这几个核心模块采用**端口-适配器（六边形）**风格：

```
adapter/in/web  →  application/{port/in, port/out, 用例服务}  →  adapter/out/{persistence,...}
                              ↑
                        domain/model（仅 content 模块）
```

跨模块协作走 `*-contract` 或 core 的稳定契约（接口、不可变值对象及无框架依赖的纯映射，
不含持久化类型），具体桥接在 `euframe-server/config/*Adapter` 中装配。

`ArchitectureRulesTest`（ArchUnit）在构建期强制：构造器注入、Controller 不碰仓储、
公开契约不泄漏 JPA 类型、应用层不依赖适配器、存储 SPI 不依赖业务模块与厂商 SDK。

> **如实说明**：上述六边形结构目前覆盖 content / forum / interaction / collection / moderation
> 五个模块。`euframe-user` 与 `euframe-message` 沿用了六边形的目录命名但尚未抽出端口，
> 应用层直接依赖适配器；`admin` / `system` / `search` / `storage` / `security` 是传统三层。
> ArchUnit 的依赖方向规则当前只覆盖已合规的模块。开发边界见 [开发规范](docs/DEVELOPMENT_GUIDE.md) 与 [事务边界审计](docs/TRANSACTION_BOUNDARIES.md)，数据库与运行说明见 [数据库变更规范](docs/DATABASE_CHANGE_GUIDE.md)、[运维手册](docs/OPERATIONS_RUNBOOK.md)；当前缺陷状态见 [修复台账](docs/ARCHITECTURE_DIAGNOSIS.md)。

### 模块一览

| 模块 | 职责 |
| --- | --- |
| `euframe-core` | `Result` / `PageResult` / 业务异常 / 认证主体接口 / 运行策略 SPI |
| `euframe-security` | JWT 签发与校验、吊销黑名单、Redis 限流、可信代理 IP 解析 |
| `euframe-storage-contract` / `-adapter` | 对象存储 SPI 与 Local / S3 / 123pan 实现 |
| `euframe-storage` | 早期的头像/横幅图片上传与静态文件访问（待并入上面的 SPI） |
| `euframe-*-contract` | user / content / forum / moderation 的跨模块公开契约 |
| `euframe-user` | identity 账号与关注与内容通行证、growth 签到任务经验、ledger 钱包流水 |
| `euframe-content` | 五类作品、feed 与搜索、创作与审核、分类体系、媒体资产与分片上传交付 |
| `euframe-interaction` | 作品点赞、评论与回复、评论点赞、提及通知 |
| `euframe-collection` | 收藏夹与收藏关系 |
| `euframe-forum` | 板块、帖子与回复、投票、评分、版主与审核 |
| `euframe-moderation` | 跨域举报与用户处罚 |
| `euframe-message` | 私信、通知、弹幕、在看人数、outbox 派发、WebSocket |
| `euframe-search` | 汇总内容 / 论坛 / 用户搜索 |
| `euframe-admin` | 运营后台入口与编排 |
| `euframe-system` | 站点配置、主题、存储位置与凭据加密 |
| `euframe-server` | 启动类、安全与缓存配置、跨模块组合适配器、Flyway 迁移、健康检查 |
| `euframe-testkit` | Testcontainers 共享测试基座 |

---

## 本地运行

### 1. 依赖服务

PostgreSQL 17、Redis 7、RabbitMQ 4（含 STOMP 插件）、ClamAV。编排文件与凭据在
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

集成测试通过 Testcontainers 启动临时 PostgreSQL 16 / Redis / RabbitMQ，**不会读写开发数据库**，
因此需要本机 Docker 可用。2026-09-13 本批完整验证：109 个测试套件、564 个测试，0 失败、0 错误、0 跳过。
本批前端 929 个单测、lint/typecheck 通过，Nuxt 构建及 18 个桌面/移动 E2E 全部通过，其中 4 个场景依赖真实后端数据；范围和复核命令见修复台账，不能据此推断容量或安全审计已经完成。

`mvn -B dependency-check:check` 可执行 OWASP 依赖漏洞扫描（CVSS ≥ 7.0 阻断构建）；
首次运行需下载 NVD 数据库，耗时较长，因此未接入默认 CI 流水线。

---

## 数据库

结构由 Flyway 版本化管理（`euframe-server/src/main/resources/db/migration`），当前到 V40。
运行期 `ddl-auto: validate`，**绝不允许 Hibernate 自动改表**。

10 个业务 schema：`identity` `growth` `ledger` `content` `interaction` `collection`
`forum` `moderation` `message` `system`。

注意：`content` schema 有 18 个触发器与 13 个 PL/pgSQL 函数承载完整性规则
（媒体引用登记 `article_media` 的同步、分类维度单选与父子成环校验、扩展表类型一致性）。
修改相关逻辑时只改 Java 聚合是不够的，必须同步迁移脚本。

---

## 目录

```
euframe-*/            21 个业务与基础模块
infrastructure/
  cloudflare/media-gateway/   R2 私有桶签名读取网关（Cloudflare Worker，尚未部署）
.github/workflows/    CI
```
