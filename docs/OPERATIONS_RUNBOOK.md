# EUFrame NEXT 运维手册

## 本地启动

工作区根目录维护 Docker Compose 和 `.env`。启动依赖服务：

```text
docker compose up -d
```

本地后端必须显式启用开发 profile：

```text
java -Dspring.profiles.active=dev -jar euframe-server/target/euframe-server-1.0.0.jar
```

`dev` 会启用 Swagger、关闭 ClamAV 扫描并允许本地 HTTP Cookie。默认 profile 刻意不等于 dev；缺失 profile 时 Cookie 保持 Secure，恶意文件扫描保持 ClamAV fail-closed。

需要验证扫描链路时，在命令尾追加 `--app.content.media-upload.malware-scan.mode=clamav`，并确认 ClamAV 健康。本地反复构建时，先停止正在运行的构建产物，或复制 JAR 到独立验证目录后启动；不要在 Windows 上让 `clean/package` 覆盖正在被 JVM 使用的 JAR。验证结束只停止本次创建的进程。

前端：

```text
npm ci
npm run dev
```

必须配置 `NUXT_API_PROXY_TARGET`、`NUXT_PUBLIC_WS_BASE` 和站点地址。WebSocket 不经过 Nitro HTTP proxy，必须直连后端地址。

## 健康检查

- `/actuator/health` 是聚合状态，ClamAV、Redis、RabbitMQ 或数据库不可用时可能为 DOWN。
- `/actuator/health/liveness` 只表示进程存活。
- `/actuator/health/readiness` 表示是否接收流量，不能把 liveness 当 readiness。
- 生产环境只暴露必要 actuator 端点，详细健康信息需要授权。

上传链路完成阶段必须能够连接 ClamAV；不能为了让健康检查变绿而把生产扫描改成 disabled。

## 凭据和密钥

`.env`、Redis ACL 和 `EUFRAME_CONFIGURATION_MASTER_KEY` 都是本地运行状态，不应提交。生产环境通过部署平台注入：数据库、Redis、RabbitMQ、STOMP、JWT secret、对象存储凭据和配置加密主密钥。

### 会话与刷新令牌（B6）

- access JWT 7 天 + 刷新令牌 30 天（`app.auth.refresh-lifetime-days`）；活跃用户每次刷新续 30 天，30 天不活跃须重新登录。
- `identity.auth_session` 每日 04:17 清理任务删除"已轮换且早于保留窗"的历史行（`app.auth.session-cleanup-cron`）；多实例经 Redis 租约幂等。
- 盗用响应：已轮换令牌重用或 verifier 不匹配 → 整个 family 撤销并记录 `Refresh token reuse detected` / `Refresh verifier mismatch` 警告日志。看到该日志应视为凭据泄露信号，结合 traceId 与 IP 排查。
- 排查会话问题看三个入口：`auth_session` 表（family/轮换/撤销状态）、Redis `jwt:user-cutoff:*`（改密/封禁 cutoff）、`jwt:blacklist:*`（单 jti 登出黑名单）。
- refresh 端点限流 30 次/分/IP；超过返回 429。

Redis ACL 必须允许 `euframe:cache:v1:*`。任务租约使用其中的 `euframe:cache:v1:task-lock:*` 子空间；如果 ACL 未同步，应用会安全跳过定时任务并记录 `NOPERM`，应把这视为部署错误处理，而不是关闭分布式锁。

任务锁不是可随时清除的缓存。运行中禁止按整个 `euframe:cache:v1:*` 批量清理；缓存失效应限定到具体缓存名称前缀，避免删除仍有效的任务租约。ACL 还需允许 Redis 租约实现所需的 SET、GET、DEL 和 Lua 执行命令，按部署配置验证。

配置加密主密钥一旦丢失，已经保存的对象存储凭据无法恢复。更换机器或环境前必须先完成密钥托管和恢复演练。

## 调度与 outbox

| 配置/组件 | 默认行为 | 调整与验证 |
| --- | --- | --- |
| `spring.task.scheduling.pool.size` | 4 个维护线程，前缀 `euframe-scheduler-` | 显式 `taskScheduler` 由 TaskSchedulingConfiguration 创建；并行线程数不能替代任务幂等性 |
| `realtimeOutboxScheduler` | 1 个线程，前缀 `euframe-outbox-` | 与维护和 WebSocket 的 scheduler 分开；不要承载其他任务 |
| `app.messaging.outbox.busy-delay-ms` | 100ms | 有工作且本批无失败；允许 25ms–10s |
| `app.messaging.outbox.idle-delay-ms` | 1500ms | 空闲/失败退避；不得小于 busy，最大 60s |
| `app.messaging.outbox.initial-delay-ms` | 3000ms | 首次派发等待；允许 0–5min |
| `app.messaging.outbox.confirm-timeout` | `PT5S` | 整批最多 100 条共用确认等待期限；允许大于 0、最多 30s，不是整批执行总超时 |
| outbox 数据库认领 | PROCESSING 超过 2 分钟可恢复 | PostgreSQL SKIP LOCKED 协调实例，按 attempts 防止旧执行者覆盖新认领状态 |
| 维护任务 Redis 租约 | 按各任务固定 TTL，无续约 | 正常执行应短于 TTL；过期或故障切换仍可能重叠，必须保留幂等及批量限制 |

outbox 不使用 Redis 全局锁。RabbitMQ 连接故障会停止当前批次的后续发送尝试；NACK、路由退回和未按时确认的记录重试，成功 ACK 的记录分别提交状态。失败按 attempts 的平方秒退避（上限 300 秒），第 10 次失败转 DEAD。进程中止或状态写入失败留下的 PROCESSING 记录由后续认领恢复，不需要手工清空。

发布语义为至少一次：RabbitMQ 已收到但数据库尚未记录 PUBLISHED 时，重试可能重复发送。消费者必须以事件 ID 幂等；多实例并行认领不保证全局顺序。商城订单/支付事件需要单独设计业务幂等和状态约束，不能把现有实时通知消费逻辑直接当作交易事件处理器。

上线复核至少查看线程转储、PENDING/PROCESSING/DEAD 数量、最老待发布事件年龄、确认耗时和数据库连接等待。开发验证中已观察到 `euframe-outbox-1`、`euframe-scheduler-1..4` 与 `MessageBroker-1`；不能仅根据配置存在或小样本空表扫描量推断生产容量。

读取事务及隔离级别见 [事务边界审计](TRANSACTION_BOUNDARIES.md)。readOnly 不代表可重复读，也不能降低慢查询持有连接的成本。

## 发布检查

认证路径依赖 Redis 或账号目录失败时返回 HTTP 503，响应包含 `Cache-Control: no-store` 和 `Retry-After: 5`；日志 `JWT authentication unavailable` 记录异常类型，结合 traceId、数据库/Redis 健康和连接池等待定位。不得把这种响应改为匿名成功或批量清除用户 Cookie。无效令牌保持未认证，当前受保护 URL 默认拒绝为 403；只有 /api/users/me 的会话读取在前端把 401/403 解释为没有会话，业务接口的普通 403 表示无权操作。

前端收到会话查询的网络/5xx 故障会保留已有展示身份，后端仍拒绝无法校验的请求。保持 UI 身份不代表用户具有离线操作权限；不要自动重试不可幂等写入。

1. 确认 Flyway checksum 和数据库备份。
2. 运行后端 `mvn -B verify` 与 OWASP dependency check。
3. 运行前端 lint、typecheck、unit、build、E2E。
4. 检查 RabbitMQ outbox backlog、dead event、Redis 错误率、数据库连接池等待和 ClamAV 状态。
5. 先部署到 preview，确认登录、分级内容、上传完成、WebSocket、下载 Range 和后台操作。
6. 生产部署后观察错误率、p95/p99、数据库慢查询和 outbox 延迟。

## 数据库备份和迁移

迁移前执行结构和业务数据备份，迁移后检查 `flyway_schema_history`、关键表行数、外键和索引。大表新增索引使用并发建索引策略，并评估锁影响；任何数据修补都必须写入可审计 migration，不能在部署脚本里临时执行。

## 故障处理

- Redis 故障：缓存可以降级查源，但限流和 JWT 吊销不能默默变成无限制或永久有效；记录明确告警。
- RabbitMQ 故障：outbox 事件保留在数据库，检查 PENDING/PROCESSING/DEAD 数量，不要手工删除未发布事件。
- ClamAV 故障：上传完成应拒绝并返回可理解的错误，不得把未扫描文件标成 READY。
- 对象存储故障：检查存储位置配置、凭据解密、签名 URL 过期时间和 Range 代理，不要直接暴露私有桶。
- 数据库连接池耗尽：先查慢查询、事务持有时间和调度任务，再调整连接池；不要盲目增大 `maximum-pool-size`。
