# 运行与恢复

## 发布配置

生产使用 `prod`，预览使用 `preview`，本机开发显式启用 `dev`。生产、预览启用 Secure Cookie 和明确的允许来源。部署平台注入数据库、缓存、消息、JWT 和配置加密凭据。预览与生产提供 `EUFRAME_CONFIGURATION_MASTER_KEY`，其值为 32 字节密钥的 Base64 表示。本地自动生成的主密钥位于 `~/.euframe/configuration-master.key`。恢复存储、邮件及支付配置时须取得与数据库密文匹配的原密钥。

构建 JAR 与 Nuxt 输出时记录源码版本、依赖锁、数据库迁移和产物校验值。切换 API、Cookie 路径、媒体网关许可或 Outbox 载荷时协调前后端、Worker 与在途事件。Nuxt 生产构建显式配置 API 代理、公开 API 地址、WebSocket 地址和站点 URL。反向代理保留页面回跳、QQ/支付回调、WebSocket 升级和 SockJS 回退路由。[接口契约](../api/README.md)

## 中间件要求

PostgreSQL 启用 `pg_stat_statements`，19 版数据挂载在 `/var/lib/postgresql`。Redis 的账号 ACL 按各模块的 `src/main/resources/redis/*-permissions.txt` 授予最小权限。RabbitMQ 需启用 `rabbitmq_management`、`rabbitmq_prometheus` 与 `rabbitmq_stomp` 插件，健康探测同时检查应用运行状态、AMQP 5672 和 STOMP 61613。[镜像基线及升级顺序](middleware.md)

## 健康与排查

| 现象 | 首先检查 |
| --- | --- |
| 服务无法接流量 | `/actuator/health/liveness` 检查进程，`/actuator/health/readiness` 的默认依赖包括数据库、Redis、RabbitMQ。查看有效 profile、凭据、端口及 Flyway 检查结果。 |
| REST 正常，实时消息中断 | `/actuator/health/realtime` 检查 STOMP relay。核对代理升级路由、SockJS 会话、RabbitMQ 插件和 STOMP 监听。RabbitMQ 节点通过 ping 还不足以证明 relay 已就绪。 |
| 事件积压或重复 | 检查 Outbox 的待处理、失败、租约和重试时间，确认发布者确认和消费者幂等。恢复已有任务，保留账户、私信和支付回执水位。 |
| 受限文件无法读取 | 先检查资产状态、内容权限和原存储位置，再核对对象是否存在、许可用途与到期时间，最后检查网关签名和存储商 CORS。 |
| 收款有渠道流水但本地未到账 | 核对商户号、订单、金额、通知回执和本地账本，使用原交易所属渠道查单。保留异常流水并按[支付流程](../api/payments.md)核对。 |
| 管理设置解密失败 | 检查该发布环境的配置主密钥来源。切换主密钥需要与旧密文和备份协调。 |

## 备份、升级与回退

## 上线前门禁

在发布候选版本中按以下顺序执行。`euframe.audit.source-container` 必须指向只读备份源容器，不能填写生产应用容器以外的猜测值。

```sh
# 后端完整质量门禁
mvn -B --no-transfer-progress verify

# 保留数据库升级演练。pg_dump 只从源容器读取，Flyway 和 pg_restore 只作用于临时容器。
mvn -B --no-transfer-progress -pl euframe-server -am test \
  -Dtest=RetainedDatabaseUpgradeIT -Dsurefire.failIfNoSpecifiedTests=false \
  -Deuframe.audit.source-container=<postgres-container> \
  -Deuframe.audit.source-database=<database> \
  -Deuframe.audit.source-user=<readonly-dump-user>

# 前端质量门禁
npm ci
npm run audit:dependencies
npm run typecheck
npm run lint
npm run test:unit
npm run build

# 媒体 Worker 只做配置和打包检查，真实 R2 发布另行记录。
cd ../infrastructure/cloudflare/media-gateway
npm ci
npm test
npm run check
```

V157、V165 等已部署迁移脚本必须保持不可变。发布前核对 `flyway_schema_history` 的 checksum，使用 V167/V168 及后续追加迁移承载新修复。只有在独立副本中确认历史脚本来源和结果后，才允许执行 Flyway `repair`，不能用它掩盖源码与数据库不一致。

- 生产配置必须提供 `EUFRAME_CONFIGURATION_MASTER_KEY`、JWT secret、数据库、Redis ACL、RabbitMQ、Meilisearch、对象存储和媒体网关密钥。
- 生产反向代理必须保留 `/api/v1/**`、`/api/oauth/**`、`/api/ws`、SockJS 回退、支付回调和 OAuth 回调路径。
- 上线后必须检查 liveness、readiness、realtime、真实页面读写、媒体 Range、消息回执、支付对账和商户存量履约。

- PostgreSQL 备份覆盖所有业务库、角色、序列和迁移历史。大版本切换使用独立数据目录，先恢复副本，验证行数、外键、序列下一个值、基线与 Flyway 校验，再切换连接。当前 Flyway 11.7.2 报告的 PostgreSQL 支持上限为 17，项目已在 PostgreSQL 19 上验证迁移，两者分别记录。
- Redis 保留 RDB/AOF、账号 ACL 和 TTL。RabbitMQ 恢复保留节点名、插件、配置与持久化数据。历史 3.13 集群升级到 4.4 时沿受支持的中间版本和 feature flags 逐步演练。
- 业务恢复还包括本地媒体、对象存储位置、配置主密钥、JWT 及渠道凭据。历史站点迁移的私有映射和备份按访问权限保管。2026-11-26 的宝塔迁移恢复记录指向 `/www/backup/euframe-next/deployments/20261126-middleware-apps/rollback/final-dumps`，回退前在目标机核对备份及校验值。
- 发布后复核登录续期、真实页面读写、私信与回执、媒体 Range、订单和支付对账，并分别记录外部厂商联调结果。生产 Java 运行环境直接使用纯净官方 `eclipse-temurin:21-jre` 镜像，无需额外打包外部电子书转换工具。生产 Nuxt 交给持久的进程管理单元，部署任务退出后再核验服务与开机启动状态。
