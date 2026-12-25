# 架构设计与业务不变式规范

EUFrame NEXT 后端采用 **Spring Boot 3.5 模块化单体（Modular Monolith）** 架构，基于 Java 21 编译 **27 个 Maven 模块（1 个聚合根 + 26 个子模块）**，最终由 `euframe-server` 装配为单一可执行 JAR；前端采用 **Nuxt 4 SSR + Vue 3.5 + TypeScript + Material Design 3** 构建。全量模块边界、零跨模块包分裂（Zero Split Packages）与依赖有向无环图由 [pom.xml](../pom.xml)、[module-boundaries.json](../euframe-server/src/test/resources/architecture/module-boundaries.json) 与 [架构门禁测试](../euframe-server/src/test/java/com/eypasoft/euframe/architecture) 共同强制守护。

## 一、核心架构理念：因材施教、粗粒度限界上下文与插件化可扩展性

1. **因材施教（Fit-for-Purpose Architecture）**
   - **六边形架构（Ports & Adapters）**：应用于拥有复杂状态机、资金账本、并发锁与多渠道交互的核心业务域（`euframe-user`、`euframe-content`、`euframe-engagement`、`euframe-forum`、`euframe-commerce`、`euframe-moderation`、`euframe-recommendation`、`euframe-message`），严格隔离入站控制器、纯领域模型/应用用例与出站持久化/传输适配器；数据库出站端口统一以 `*PersistencePort` / `*RepositoryPort` 命名，严禁使用 `*StoragePort`。
   - **轻量分层与跨域编排（Layered / Composition）**：应用于配置加密读写（`euframe-system`）、全站发现与关注动态流聚合读层（`euframe-discovery`）与管理后台门面（`euframe-admin`），避免无复杂领域不变量的查询与配置编排承担过度抽象开销。
2. **插件化驱动 SPI（Plugin & Driver Extensibility）**
   - **对象存储 SPI（`euframe-storage-contract` + `euframe-storage-adapter`）**：`euframe-storage-contract` 保持零第三方 SDK、零框架依赖的纯净中立契约；新增对象存储厂商（本地磁盘、Cloudflare R2、S3/MinIO、OSS/COS 等）只需实现驱动适配器而无需改动任何业务模块。
   - **检索引擎驱动（`euframe-search-meili`）**：封装外部全文检索引擎协议细节，支持在线平滑降级至 PostgreSQL Trigram 索引，保障无外部搜索中间件时系统依然高可用。
3. **粗粒度限界上下文契约隔离与零跨包分裂（`*-contract`）**
   - 8 个业务领域契约模块（`user-contract`、`content-contract`、`forum-contract`、`engagement-contract`、`recommendation-contract`、`moderation-contract`、`commerce-contract`、`system-contract`）通过独立公开包（如 `.api` / `.spi`）暴露接口、命令与不可变视图，使 `euframe-admin`、`euframe-discovery` 与同级业务模块在编译期物理隔离且保持全工程零跨模块同包分裂。

## 二、模块分类与职责清单（26 个子模块）

| 分层类别 (`kind`) | 模块名称 | 核心职责与所有权边界 |
| --- | --- | --- |
| `shared` | `euframe-core` | 统一错误模型、分页与游标契约、雪花 ID、敏感词匹配器与 `RuntimeSettingsProvider` 运行时策略只读契约。 |
| `infrastructure` | `euframe-security`、`euframe-storage-adapter`、`euframe-search-meili` | JWT 与会话吊销/限流/可信代理/动态 WebSocket 源校验；本地与 S3 兼容对象存储驱动实现；Meilisearch 索引与检索客户端。 |
| `contract` | `euframe-storage-contract` 及 8 个业务 `*-contract` 模块 | 纯净存储 SPI 与粗粒度跨模块业务用例/只读查询契约，严禁依赖任何实现模块或持久化框架。 |
| `business` | `euframe-user`、`euframe-content`、`euframe-engagement`、`euframe-forum`、`euframe-moderation`、`euframe-commerce`、`euframe-recommendation`、`euframe-message`、`euframe-system` | 各垂直业务域的核心状态机、事务边界与专属 Schema 持久化实现（视频弹幕与分集在看人数归属 `euframe-content`，点赞/评论/收藏归属 `euframe-engagement`，私信/通知与 STOMP 实时传输归属 `euframe-message`）。 |
| `composition` | `euframe-admin`、`euframe-discovery`、`euframe-server` | 后台跨域治理控制器；全站多维检索与关注动态流聚合编排；Spring Security 过滤链、双轨动态 CORS、零代码初始化向导（`SiteBootstrapService`）、跨域桥接适配器与 Flyway 迁移。 |
| `test-support` | `euframe-testkit` | Testcontainers 容器编排、隔离测试数据源与集成测试基座（生产模块严禁打包引用）。 |

## 三、关键业务不变式与治理规则

- **零代码建站与单轨配置。** 全新环境可通过 `/setup` 向导或 `EUFRAME_BOOTSTRAP_ADMIN_*` 环境变量在事务咨询锁保护下一次性创建首个超级管理员、初始化站点设置并播种基础协议文档。后台 `site_basic.siteUrl` 动态联动第一方 CORS、媒体防盗链、WebSocket 握手、QQ OAuth 默认回调、`robots.txt` 与模块感知的 `sitemap.xml`；`feature_modules.market` 与 `mall_policy.mallEnabled` 保持双向原子同步。
- **作品、修订与媒体资产安全。** 共享文章元数据与视频（含分集弹幕与在看人数接口）、音乐（保留多碟 `discNumber` 与曲序）、图集、文学、游戏五类专有结构分离存储；已发布作品作者重编进入 `article_revision`，版主直改线上作品时同步清理陈旧草稿/驳回修订记录以消除后续提交冲突。数据库触发器 `content.guard_media_asset_deletion` 统一守护作品、修订稿、帮助文档、站点设置与商品引用的媒体资产免遭误删。
- **弹性内容通行证与未成年保护。** 通行证套餐支持全年龄会员档（`TEEN`，提供下载/预览加速与会员专属内容且无需成年声明）与成人档（`ADULT`，须声明年满 18 周岁），支持永久或 1–3650 天自定义时长；读取与授予时对登记未满 18 周岁生日的账号实时拦截或降级成人分级。
- **私信准入、实时通知与评论闭环。** 私信发送同时经受发言处罚、敏感词、双向黑名单（`identity.user_block`）与接收方隐私策略（`ALL` / `FOLLOWING_ONLY` / `MUTUAL_FOLLOW` / `NONE`）校验，业务拒绝通过 `/user/exchange/amq.direct/errors` 即时回推发送端；顶栏铃铛统一汇总未读私信与系统/互动通知。
- **商城履约、关停兜底与资金安全。** 报价与结算共用服务端定价与买家级事务锁，按 SKU 顺序扣减库存；商品存在未完结订单或售后单时禁止后台硬删除；针对已关停（`CLOSED`）店铺的订单，买家新发起售后自动升级为平台介入（`ESCALATED`）且免退货寄回地址，确保平台客服可直判退款解锁在途资金。
