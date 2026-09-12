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

配置加密主密钥一旦丢失，已经保存的对象存储凭据无法恢复。更换机器或环境前必须先完成密钥托管和恢复演练。

## 发布检查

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
