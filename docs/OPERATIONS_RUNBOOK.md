# EUFrame NEXT 运维手册

## 本地启动

工作区根目录维护 Docker Compose 和 `.env`。启动依赖服务：

```text
docker compose up -d
```

本地后端必须显式启用开发 profile：

```text
mvn package
java -Dspring.profiles.active=dev -jar euframe-server/target/euframe-server-1.0.0.jar
```

target 为可再生构建目录；清理后需重新打包，IDE 启动则使用其正常编译流程。不要把不存在的旧 JAR 作为启动入口。

`dev` 会启用 Swagger、关闭 ClamAV 扫描并允许本地 HTTP Cookie。默认 profile 刻意不等于 dev；缺失 profile 时 Cookie 保持 Secure，恶意文件扫描保持 ClamAV fail-closed。

需要验证扫描链路时，在命令尾追加 `--app.content.media-upload.malware-scan.mode=clamav`，并确认 ClamAV 健康。本地反复构建时，先停止正在运行的构建产物，或复制 JAR 到独立验证目录后启动；不要在 Windows 上让 `clean/package` 覆盖正在被 JVM 使用的 JAR。验证结束只停止本次创建的进程。

前端：

```text
npm ci
npm run dev
```

必须配置 `NUXT_API_PROXY_TARGET`、`NUXT_PUBLIC_WS_BASE` 和站点地址。WebSocket 不经过 Nitro HTTP proxy，必须直连后端地址。

## 本地启动与本轮升级

本地恢复材料保存在工作区 db-export/recovery/foundation-20260916-210917/：原 V41 数据库 dump、原 .env、既有配置密钥、SHA256 清单和定向维护 SQL。目录限制为本机用户/SYSTEM，含敏感信息，不提交或分享。升级后账号 3425、作品 1000、分集 855、字幕 30、曲目 172、图集图片 417、游戏包 112、媒体资产 6939 数量保持。

IDE 若出现 hs_err/replay 文件中的 native memory allocation failed，应检查本机虚拟内存与 IDE 使用的 JDK；项目采用 JDK 21。本轮新日志为 JBR 25 启动期系统内存申请失败，与先前 V41 校验差异不同。测试默认 -Xms64m -Xmx512m，可用 test.jvm.args 显式覆盖；不要把关闭校验或删除业务数据当作内存修复。

本地 euframe_next 已由 V41 顺序升级至 V50。V41 checksum=0 的故障在原库备份、结构核验、临时副本演练之后定向修正；禁止把该修正变成每次启动自动 repair。恢复材料位置见上文，当前实施顺序见 [路线图](ARCHITECTURE_ROADMAP.md)。

开发环境可运行 scripts/start-dev.ps1，传入构建得到的 JAR 和工作区 .env。本地 .env 已明确 dev profile，并绑定原有配置主密钥；不要重置密钥。IDE 可直接运行 EuframeApplication，主类会定位已识别工作区的 .env。生产仍通过部署平台显式注入配置。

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

首页推荐的会话、近期曝光与近期点击使用 `euframe:cache:v1:recommendation:*` 子空间（`session:{userId}` 会话 30 分钟，`exposure:{userId}`、`click:{userId}` 3 天自动过期，丢失只会触发重排、少记几次线上指标）。除 GET/SET 外还需要 ZADD、ZSCORE、ZRANGEBYSCORE、ZREMRANGEBYSCORE、ZREMRANGEBYRANK、EXPIRE 与 DEL（用户清空浏览历史、点「不感兴趣」、改兴趣，以及点赞、评论、收藏、关注有变化后，在事务提交时删掉他的会话，下一页按新输入重排；点击上报先 ZSCORE 确认近期给他看过）；ACL 缺这些命令或 Redis 不可用时，推荐退化为每页现排（不报错、日志有 `Recommendation session store` 告警，翻页可能重复；缺 DEL 时反馈要等会话 30 分钟过期才生效；缺 ZSCORE 时点击一律记不上，后台「推荐效果」的点击率会是 0），应当作部署错误处理；上线前按 `RedisRecommendationSessionStoreIntegrationTest` 里的受限账号验证一次。会话值是 JSON：从改版前（纯文本会话）的版本升级时，旧会话读不出，会被当作没有、重排一份，不需要手工清理。

首页推荐的线上指标（后台「推荐效果」）写在 `recommendation.home_feed_daily_stat`，每页一次按主键累加的 upsert；写失败只记 `Recording home feed … failed` 告警、不影响出推荐。

详情页「相关推荐」走 Spring 缓存 `recommendation-related`（按作品 + 分级整份缓存，TTL 10–20 分钟抖动，只靠过期不走 revision）。它缓存的是与查看者无关的候选 id，出卡前仍按查看者分级与可见性重新过滤、再去掉他不感兴趣的作品与作者，所以清掉它只影响性能不影响正确性；需要立即生效（如下架大批作品后）按缓存名前缀清理即可。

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

### 2026-09-15 协议变更

- 后端需执行 V42–V48。按 [数据库变更指南](DATABASE_CHANGE_GUIDE.md) 预估窗口，禁止旧版写入绕过新投影：
  - V42/V48 回填论坛与内容搜索纯文本，存在单事务表锁；V47 新建 pg_trgm 三元索引，大表建索引窗口按实际数据量评估。
  - V43 建立缓存命名空间版本表与触发器。发布后所有共享缓存读取都会先读一次 `system.cache_revision`，需观察该表的行级竞争与连接池。
  - V44 建立媒体持久操作与租约表，并为既有终态会话补登清理任务。发布后首个回收周期会集中处理历史遗留对象，先确认存储配额与厂商限流。
  - V45 加密 OAuth 与邮件凭据。**`EUFRAME_CONFIGURATION_MASTER_KEY`（`app.security.configuration-master-key`）必须在发布前注入**：缺失或错误时启动即中止，不会退回明文。密钥须先完成托管与恢复演练，丢失后已保存凭据无法恢复。
  - V46 为论坛热度建立持久游标，首个完整周期结束前热度为部分刷新状态，属预期的最终一致行为。
- 前后端须协调发布：sid 访问会话、刷新 40101/40102、已读水位回执、私信/主题分页、Long ID 字符串输出。旧无 sid access 会触发刷新；同时没有 refresh 的用户需要重新登录。旧客户端不理解水位回执，发布后应刷新页面并重连。
- preview/prod 的 `server.forward-headers-strategy` 为 none，防止 Spring 提前改写 socket peer。反向代理必须覆盖外部提交的 Forwarded/X-Forwarded-For/X-Real-IP，`trusted-proxies` 配实际直接上游；后端不得直接向公网暴露。相对重定向/配置中的公开 URL 不依赖任意客户端 Host。若引入绝对 URL 生成，必须重新设计可信 forwarded host/proto 处理。
- Cookie Secure 在 HTTPS 环境开启；QQ state Cookie Path=/api/auth/qq、SameSite=Lax，需要顶层 OAuth 回调。Web Locks 需要浏览器安全上下文；HTTP 非 localhost 环境不能宣称跨标签互斥保证。
- STOMP 新增服务端内部 `/topic/euframe.internal.user-registry` 和 `/topic/euframe.internal.unresolved-users` 广播用于多实例。客户端允许列表禁止访问它们。多节点须共享 broker/vhost、数据库和 JWT 配置，并单独验证用户跨节点路由。
- 认证和 WebSocket 出站校验新增数据库会话读取；观察数据库连接池、每帧查询数、房间人数与 p99。不要以去掉撤销检查换吞吐；需要批量/事件驱动优化时保留故障时拒绝和撤销验收。
- 退出接口撤销失败回 503；前端清理本地状态但不提示成功。排查存储恢复前不要认为服务器会话已经失效。

本轮只修改工作区和测试容器，没有执行生产迁移、部署、推送或用户数据清理。已在一次性容器完成 V1–V48 迁移、pg_dump/pg_restore 密文恢复、双 Spring Boot 实例跨节点私信/撤销、真实 MinIO 上传、真实浏览器业务场景和 OSV Maven SBOM 扫描。真实生产备份、厂商 123pan/S3、QQ 互联、远端 CI、压测和 RPO/RTO 仍需部署环境验收。OSV 检查 193 个 Maven 组件为 0 已知告警；这不等于不存在未知漏洞，也不替代镜像/主机扫描。

基础检查应记录实际命令、环境、完成时间、失败/跳过数以及日志位置。CI 的测试数量随着代码增长，以当次 JUnit/Vitest/Playwright 报告为准；勿复制历史数字到新发布验收。

认证路径依赖 Redis 或账号目录失败时返回 HTTP 503，响应包含 `Cache-Control: no-store` 和 `Retry-After: 5`；日志 `JWT authentication unavailable` 记录异常类型，结合 traceId、数据库/Redis 健康和连接池等待定位。不得把这种响应改为匿名成功或批量清除用户 Cookie。无效令牌保持未认证：受保护 URL 对没登录的请求回 401（令牌过期或带着会话提示时为 401 + 40101），登录了但无权操作才回 403，两者都是标准 `Result` 信封。前端只把 401/40101/40102 解释为没有会话，403 表示无权操作。排查「游客看到权限不足」时先看响应是不是 403 + 未登录——那是回归。

前端收到会话查询的网络/5xx 故障会保留已有展示身份，后端仍拒绝无法校验的请求。保持 UI 身份不代表用户具有离线操作权限；不要自动重试不可幂等写入。

1. 确认 Flyway V1–V48 checksum 和数据库备份。
2. 运行后端 `mvn -B verify`；再生成 SBOM 并扫描：`mvn org.cyclonedx:cyclonedx-maven-plugin:2.9.1:makeAggregateBom -DincludeTestScope=false && node scripts/audit-maven-sbom.mjs`（脚本会拒绝缺少校验哈希的不完整 SBOM）。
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

### 易支付已扣款但未确认

浏览器回跳参数不是入账依据。服务器异步通知使用验签后的金额与单号；订单结果页、钱包回跳使用登录买家的主动查单接口。`site_basic.siteUrl` 为 localhost 时，网关无法从公网发来通知，只能由浏览器回跳触发服务器主动查询。生产环境必须配置网关可达的站点 HTTPS 地址。

查单协议见网关的 `/doc_old.html`。V1 响应的 `param`、`payurl` 可以是 JSON null；解析、领域凭证复制、jsonb 保存和重建都必须保留这些字段，不能用拒绝 null 的 `Map.copyOf`。查单失败返回 HTTP 502，不能伪装为 `status=0`。结算前还要核对商户号、商户订单号、渠道流水号及金额。

用 traceId 和本地支付单号定位 `epay query started/completed/rejected`，再查 `epay order sync completed` 或 `epay recharge sync completed`。这些完成日志在服务事务提交后记录。日志不含商户密钥、签名和原始报文。充值成功响应只包含 payNo/status/amount/paidAt；钱包页面在确认并刷新成功后才清除回跳单号，失败保留重试入口。

恢复已有付款应调用同一主动查单服务，确认网关已支付后按原业务幂等键入账；不能直接 UPDATE 订单状态、伪造成功通知或另造钱包流水。订单已经取消或使用余额等方式支付而又收到现金时，只登记支付凭证及人工核对退款事件，不复活订单或重复发货。

回归证据：`JdkEpayClientTest` 覆盖真实 V1 空字段形态及查询失败；两个支付持久化集成测试覆盖 jsonb 往返；`PaymentHttpIntegrationTest` 使用独立 PostgreSQL、完整 Spring 代理、HTTP 登录和本地网关验证订单、充值、金额不符、跨账号拒绝及重复通知/补单。

2026-09-22 回跳补充：实际旧链接出现 `/account/wallet?recharged=1&amp;payNo=R…`，浏览器收到的参数名为 `amp;payNo`，旧页面会直接跳过同步。因此“没有查单日志、没有回执、充值仍 CREATED”也可能是回跳解析未执行。新链接只带 `?payNo=R…`；前端兼容已生成的 `amp;payNo` 和网关的 `out_trade_no`，不同来源单号冲突时拒绝猜测。金额与成功状态仍只取服务器查单响应，不使用回跳声明。渠道返回 CREATED 时最多自动重查 3 次，仍未确认则保留人工刷新；卸载和身份变化时清理定时器并取消旧请求。同账号恢复会话后重新读取回跳引用，不丢失未确认单号。

`payment-return.spec.ts` 新增真正的整页导航（含 SSR 未登录、浏览器会话恢复），用上述实体分隔符确认会触发 sync、更新流水并显示回执，不能只用正常参数或已登录的 SPA 内导航替代这个场景。
