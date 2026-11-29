# 运行与恢复

## 发布配置

生产使用 `prod`，预览使用 `preview`，本机开发显式启用 `dev`。生产、预览启用 Secure Cookie 和明确的允许来源。部署平台注入数据库、缓存、消息、JWT 和配置加密凭据。预览与生产提供 `EUFRAME_CONFIGURATION_MASTER_KEY`，其值为 32 字节密钥的 Base64 表示。本地自动生成的主密钥位于 `~/.euframe/configuration-master.key`。恢复存储、邮件及支付配置时须取得与数据库密文匹配的原密钥。

构建 JAR 与 Nuxt 输出时记录源码版本、依赖锁、数据库迁移和产物校验值。切换 API、Cookie 路径、媒体网关许可或 Outbox 载荷时协调前后端、Worker 与在途事件。Nuxt 生产构建显式配置 API 代理、公开 API 地址、WebSocket 地址和站点 URL。反向代理保留页面回跳、QQ/支付回调、WebSocket 升级和 SockJS 回退路由。[接口契约](../api/README.md)

## 宝塔 Compose 项目

生产模板位于 [infrastructure/production/baota](../../infrastructure/production/baota)。项目和容器名为 `eypa_postgresql`、`eypa_redis`、`eypa_rabbitmq`，使用已有外部网络 `baota_net`。面板的编排目录为 `/www/server/panel/data/compose/<项目名>/`，持久卷使用模板指定的 `/www/dk_project/<项目名>/`。

在后端根目录运行下列命令生成待发布文件。渲染器仅填入共享基线的镜像引用，输出保留目标主机的凭据和 LAN 地址占位符。将相应文件交给对应的面板项目，保留其现有私有 `.env`、ACL 和数据挂载。直接执行仓库模板时可改用 Compose 的两个 `--env-file` 参数。[镜像基线及升级顺序](middleware.md)

```sh
release_dir=$(mktemp -d)
node tools/render-baota-compose.mjs postgresql > "$release_dir/postgresql.compose.yaml"
node tools/render-baota-compose.mjs redis > "$release_dir/redis.compose.yaml"
node tools/render-baota-compose.mjs rabbitmq > "$release_dir/rabbitmq.compose.yaml"
```

重建 RabbitMQ 前，在仓库根目录用下列命令安装宿主机插件清单。既有数据绑定节点 `rabbit@bt-rabbitmq`。健康探测同时检查应用运行状态、AMQP 5672 和 STOMP 61613。Redis 的账号 ACL 保留已有合法使用方。PostgreSQL 继续挂载数据目录的父级，并预加载 `pg_stat_statements`。

```sh
install -d -m 0755 /www/dk_project/eypa_rabbitmq/config
install -m 0644 infrastructure/production/baota/rabbitmq/enabled_plugins /www/dk_project/eypa_rabbitmq/config/enabled_plugins
docker exec eypa_rabbitmq rabbitmq-diagnostics -q listeners
```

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

- PostgreSQL 备份覆盖所有业务库、角色、序列和迁移历史。大版本切换使用独立数据目录，先恢复副本，验证行数、外键、序列下一个值、基线与 Flyway 校验，再切换连接。当前 Flyway 11.7.2 报告的 PostgreSQL 支持上限为 17，项目已在 PostgreSQL 19 上验证迁移，两者分别记录。
- Redis 保留 RDB/AOF、账号 ACL 和 TTL。RabbitMQ 恢复保留节点名、插件、配置与持久化数据。历史 3.13 集群升级到 4.4 时沿受支持的中间版本和 feature flags 逐步演练。
- 业务恢复还包括本地媒体、对象存储位置、配置主密钥、JWT 及渠道凭据。历史站点迁移的私有映射和备份按访问权限保管。2026-11-26 的宝塔迁移恢复记录指向 `/www/backup/euframe-next/deployments/20261126-middleware-apps/rollback/final-dumps`，回退前在目标机核对备份及校验值。
- 发布后复核登录续期、真实页面读写、私信与回执、媒体 Range、订单和支付对账，并分别记录外部厂商联调结果。小说 MOBI 导出部署 Calibre；可通过 `EUFRAME_EBOOK_CONVERTER` 指定 `ebook-convert`。生产 Nuxt 交给持久的进程管理单元，部署任务退出后再核验服务与开机启动状态。
