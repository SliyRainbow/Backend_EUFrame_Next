# EUFrame NEXT 开发规范

本文档是接手项目时的第一阅读入口。它描述当前代码真正遵守的边界、不可破坏的契约和新增功能的工作流程。架构诊断中的历史证据不替代本文档；当两者冲突时，以代码、迁移脚本和自动化测试为准。

## 1. 系统边界

EUFrame NEXT 是一个模块化单体：一个 Spring Boot 进程装配 21 个 Maven 子模块，前端是一个 Nuxt SSR 应用，数据库由 Flyway V1–V40 管理。Maven 模块是编译期边界，不能把它们当成已经独立部署的微服务。

后端的组合根是 `euframe-server`。跨模块调用必须通过 contract 模块或 core 中的框架无关接口完成，具体适配器放在业务模块或 server 组合根中。业务模块不应导入另一个模块的 JPA Entity、Repository、Controller 或 DTO。

核心请求链路如下：

```text
Browser → Nuxt SSR/Nitro → /api 白名单代理 → Spring Security
        → Controller → UseCase/Application Service
        → JDBC/JPA Adapter → PostgreSQL
        → Redis / Outbox-RabbitMQ / Object Storage
```

REST 使用 HttpOnly Cookie，会话状态由后端决定。WebSocket 使用短期 STOMP ticket，不能把长期 JWT 暴露给浏览器脚本。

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

六边形架构的最低约束是：`application`/`domain` 不依赖 `adapter`；Controller 依赖入站端口；应用服务通过出站端口访问外部系统。端口不得暴露 Spring Data 的 `Pageable`、JPA Entity 或 Web 类型；跨模块分页使用 `euframe-core` 的 `PageResult` 或模块自己的纯 Java 游标契约。

构造器注入是默认规则。禁止字段注入。每个新模块边界都必须补 ArchUnit 规则或模块级测试，不要通过扩大规则排除范围来“修复”架构测试。

## 3. Spring Boot 编码规范

- 写操作明确声明 `@Transactional`；只读聚合查询使用 `@Transactional(readOnly = true)`。
- 事务内不要做网络 I/O、对象存储上传、RabbitMQ 阻塞确认或长时间文件处理。
- `@Scheduled` 任务必须有：最大执行量、失败重试边界、并发策略和水平扩容策略。长任务不能依赖默认单线程调度器。
- SQL 全部使用命名参数。动态排序只能来自枚举白名单，不能拼接用户输入。
- 列表接口必须有固定上限；深分页优先使用稳定游标，游标需要包含唯一的 tie-breaker（通常是 `id`）。
- 读取大字段时只取需要的列；详情、列表、后台审核使用不同 projection，不能直接返回 JPA Entity。
- 任何缓存键都必须写明身份、分级、租户或权限维度；私有数据不能进入公共缓存键。
- Redis、RabbitMQ、ClamAV、对象存储失败时，必须明确是 fail-open 还是 fail-closed，并写测试锁定策略。
- 日志不能打印密码、JWT、Cookie、完整用户对象、存储凭据或原始富文本。异常要保留可定位的事件 ID。

## 4. Nuxt/Vue 编码规范

- REST 统一通过 `app/services/http.ts`，不要直接调用裸 `fetch` 或绕过 `unwrap`。
- bigint ID 在 TypeScript 中始终按字符串处理，禁止对 ID 使用 `Number`、`parseInt` 或数学运算。
- SSR 请求状态使用 `useState`；模块级 `ref`、`Map`、`reactive` 只能存在于明确的 `.client.ts` runtime，或证明不会跨请求共享。
- `services/*` 是渐进重构遗留组织方式，新内容域功能优先放入 `features/content/{api,model,presentation}`；不要在新代码中再创建第三种目录规则。
- 页面负责路由和组合，业务请求放 composable/service，展示组件不直接访问后端。
- 组件命名使用职责 + 领域名，例如 `ContentRatingGate`、`VideoEpisodeList`；不要使用 `CommonX`、`TempPanel`、`NewCard` 等无语义名称。
- 所有图片声明尺寸；长列表采用分页、虚拟滚动或增量渲染；不要把整个评论、通知或弹幕历史一次性塞进 DOM。
- 用户可见文本进入 i18n；错误兜底也不能硬编码中文。
- `v-html` 只能接收已净化的内容，并在组件旁写明净化来源。

## 5. 数据库和迁移规范

数据库修改只能新增 Flyway migration，不得修改已执行的 V1–V40。运行期 Hibernate 使用 `ddl-auto=validate`，禁止自动建表或改表。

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
mvn -B verify
mvn -B dependency-check:check
```

需要 Docker 的 Testcontainers 测试必须在 CI 和本地都能明确识别 Docker 不可用的原因。纯单元测试不能替代迁移、索引、事务和并发集成测试。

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

商城功能不能直接塞进 `system`、`collection` 或 `user.ledger`。建议新增明确的 `commerce` 限界上下文，至少区分商品目录、库存、购物车、订单、支付意图、履约和售后。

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
