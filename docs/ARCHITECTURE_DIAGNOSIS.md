# EUFrame 架构缺陷核对与修复台账

更新日期：2026-09-12。后端 Java 21 / Spring Boot 3.5.16，21 个 Maven 子模块（含 server，连父 POM 的 reactor 为 22 项）；前端 Nuxt 4；数据库迁移 V1–V40。

本报告以代码和实际执行为依据。历史诊断可通过 Git 历史追溯；旧文档的行号、样本行数、扫描计数、测试数量不能当作本次验证结果。表内“已修”表示所列缺陷范围闭环，不表示系统已经通过企业级容量、安全或可用性认证。

## 当前结论

系统是模块化单体。content、forum、interaction、collection、moderation 采用端口与适配器结构；user/message 的其他应用逻辑仍存在直接依赖 Web DTO 和持久化实现的情况。ArchUnit 规则覆盖既有边界，未把未迁移模块伪装成全部合规。

54 个历史条目：**已修 24、部分完成 0、待处理 30**。待处理项中包含需要进一步论证的性能/维护事项，不应全部视为已证实漏洞。本次集中关闭原“部分完成”的 B3、B4、B26、B31。

## 本次四项闭环

- **B3**：空闲或失败时 1500ms，有工作且无失败时 100ms；基于完成时间调度，配置范围校验，按调度器 Clock 测试。
- **B4**：100 条批量发出后共用一次确认期限，默认 5s；没有逐条 5s 等待。outbox、维护任务、WebSocket 各用独立调度器。数据库完成/重试按 attempts 校验，旧认领者无法覆盖新认领状态。断线发送错误会停止本批后续连接尝试，未发送记录保留重试。
- **B26**：作者批量读取/显示名映射收敛为一个适配器和一个公开值对象；举报目标索引及链接、分页默认策略集中管理。保留域内目标筛选 SQL，避免把不同可见性规则强行合并成动态 SQL。
- **B31**：完成 [事务边界审计](TRANSACTION_BOUNDARIES.md)，验证缓存命中不打开数据库事务、资料聚合使用可重复读、具有写入副作用的读取不是只读事务；存储连接测试不在数据库事务中等待网络。

补充纠错：之前只设置 scheduling.pool.size 并不能证明运行时使用了该调度器。WebSocket 声明 scheduler 导致 Boot 自动配置退让，本次新增显式 TaskSchedulingConfiguration，并通过实际线程及 Spring 调度测试验证。之前 Redis 任务锁前缀不在本机 ACL 中，本次修复命名空间并增加受限 ACL 测试。outbox 不再依赖全局 Redis 锁，以数据库认领协议协调多实例。

## 验证记录

- 本次完整 `clean verify`：**108 个测试套件，550 个测试，0 失败、0 错误、0 跳过**，包含 PostgreSQL/Redis/RabbitMQ/Testcontainers、迁移和 10 条 ArchUnit 规则。执行耗时约 2 分 48 秒。
- 补强的调度装配测试：启用真正的 @Scheduled 后，与 broker scheduler 共存时，维护任务运行于指定维护线程；outbox 阻塞不阻断维护任务。
- 实际启动包：复制到独立验证目录运行，dev profile 显式启用 ClamAV，`/actuator/health` 返回 UP；线程可见 `euframe-outbox-1` 和 `euframe-scheduler-1..4`，无 NOPERM。
- 本地 outbox 空闲观察：50.1 秒内 seq_scan 增加 66 次（认领语句可能包含多次扫描），与源码的 1.5 秒空闲间隔一致。此观察不是生产负载测试，不能据此宣称 p95/p99 达标。
- 前端代码未修改；本次对最新后端运行 `list-detail-scroll`、`music-player` 的桌面/移动场景，**4/4 通过**（单 worker，约 1 分钟）。上一批 903 个单元测试、lint/typecheck 通过记录仅作历史参考。
- 没有增加或执行新 migration，没有把 Testcontainers 的写入指向开发数据库。真实详情访问会按业务规则增加去重浏览计数。
- 未执行本轮 OWASP/NVD、npm audit、压力测试、长期故障注入或远端 CI。不能用 verify 成功替代这些发布证据。

复核命令（分别在后端/前端仓库执行，需 Java 21、Docker 及已准备的真实后端测试样本）：

```text
mvn -B clean verify
mvn -B -pl euframe-server -am -Dtest=TaskSchedulingConfigurationTest -Dsurefire.failIfNoSpecifiedTests=false test
```

```powershell
$env:EUFRAME_E2E_LIVE_BACKEND = '1'
$env:NUXT_API_PROXY_TARGET = 'http://127.0.0.1:8080'
npm run test:e2e -- tests/e2e/list-detail-scroll.spec.ts tests/e2e/music-player.spec.ts --workers=1
```

确认超时、批量 ACK/退回、陈旧认领、多实例竞争、真实 RabbitMQ 发布的证据位于 `euframe-message/src/test/java/com/eypasoft/euframe/message/realtime/`。调度装配测试与作者目录测试位于 `euframe-server/src/test/java/com/eypasoft/euframe/config/`；事务测试位置见 [事务边界审计](TRANSACTION_BOUNDARIES.md)。

## 全量条目

| 编号 | 状态 | 事项 | 当前证据与边界 |
| --- | --- | --- | --- |
| B1 | 已修 | 浏览标识信任边界 | ViewerKeyResolver 统一可信代理 IP 解析；仍需上游代理覆盖转发头。 |
| B2 | 已修 | 弹幕无界查询 | historyPage 按 (video_time_ms,id) 游标、单页最多 500；客户端最多 10,000。播放器时间窗口加载仍属 F7。 |
| B3 | 已修 | outbox 空闲高频轮询 | RealtimeOutboxSchedule 根据最近批次结果选择 100ms/1500ms；空批次和错误均退避，参数校验及 Trigger 时钟测试通过。 |
| B4 | 已修 | outbox 阻塞共享调度 | 批内并行等待确认，共用默认 5s 确认期限；单独 outbox 调度器，维护调度器明确 4 线程，WebSocket 独立。总耗时还包括网络发送及数据库操作。 |
| B5 | 已修 | 多实例维护任务 | ScheduledTaskRunner 接口与 Redis 租约实现保护维护任务；锁前缀 ACL 回归测试通过。outbox 采用 PostgreSQL SKIP LOCKED 加 attempts 校验，允许多实例并行认领。租约到期后的长任务重叠仍需由幂等操作与执行时长治理。 |
| B6 | 待处理 | 会话生命周期 | 7 天访问令牌及无刷新机制仍在；需要会话轮换、撤销与客户端重试的整体方案，不能仅修改 TTL。 |
| B7 | 待处理 | 方法级授权覆盖 | 管理端主要仍依赖 SecurityConfig URL 规则；方法级授权及角色矩阵测试尚未补齐。 |
| B8 | 待处理 | 认证基础设施故障诊断 | JwtAuthenticationFilter 仍把基础设施错误与无效 JWT 合并为 DEBUG；安全上拒绝认证，可观测性仍需改进。 |
| B9 | 已修 | 吊销 cutoff 损坏 | 格式无法解析时返回已吊销并记录错误，Redis 集成测试验证；尚未改变全部认证错误策略。 |
| B10 | 待处理 | 富文本安全策略 | 三个净化器的 URL 策略仍不一致；差异本身不等于已证明可利用 XSS，需统一安全 URL 规则并保留域特有标签。 |
| B11 | 待处理 | 中文搜索与全文索引 | simple 分词缺少中文词语切分；title ILIKE 有兜底。不能把历史 idx_scan=0 当作永久无用证据或直接删除 GIN。 |
| B12 | 待处理 | 论坛正文搜索 | content_html ILIKE 仍在；应索引可搜索纯文本并维护隐藏内容可见性。 |
| B13 | 待处理 | 热门查询计划 | 已有 idx_article_stat_popular，问题是 COALESCE、跨表过滤及排序的实际索引利用；后续用生产规模执行计划验证。 |
| B14 | 已修 | 关注列表 N+1 | 批量查作者与成长账户，查询数不随页内人数线性增长；分页 COUNT 仍可能增加一次查询，原报告固定 3 次不严谨。 |
| B15 | 待处理 | 成长统计逐任务 COUNT | 仍按任务规则分别统计；应按任务与周期分组读取。 |
| B16 | 待处理 | OFFSET 与总数成本 | 后台/用户查询仍有 OFFSET+COUNT；需结合 UI 契约、最大页深和性能数据逐项调整。 |
| B17 | 已修 | 缓存自调用历史判断 | 无调用者的 getConfigItem 已移除；不需要注入自身代理。 |
| B18 | 待处理 | 搜索总览串行查询 | 内容、论坛、用户串行聚合仍在，作者目录查询还会增加成本；原报告 10 条仅为估计，不能等同实际 SQL 数量。 |
| B19 | 已修 | 按天业务时区 | 浏览去重、清理 cutoff、上传目录使用 BusinessClock；cron 触发时区仍按配置/JVM，不影响 cutoff 日期口径。 |
| B20 | 已修 | JPA @Data | 原有 13 个 @Data 实体已改 Getter/Setter，18 个实体均不再使用 @Data；相等性需要按实体用途设计，不能一律生成基于可变 ID 的 hashCode。 |
| B21 | 已修 | 转换与密码异常 | JsonListConverter 不再静默写空数组；兼容密码编码器增加诊断日志。后续需持续约束异常日志的敏感信息和体积。 |
| B22 | 待处理 | 公开资料投影 | BeanUtils 复制后逐字段清空仍在。新增实体字段不会自动进入不存在该字段的 DTO，但实体与 DTO 同增字段时会缺省复制，仍应改显式映射。 |
| B23 | 待处理 | JSON 响应信封 | 媒体 access-url/download-url 裸 JSON 与 Result 并存；二进制流、304/重定向使用 ResponseEntity 是正常行为。 |
| B24 | 待处理 | 后端 i18n | 错误提示仍主要为中文，MessageSource 未接入；需要业务错误码与国际化参数契约。 |
| B25 | 待处理 | 双存储实现 | 头像/横幅 StorageService 与媒体 ObjectStorageProvider 两套实现仍在。 |
| B26 | 已修 | 重复投影、路由与分页策略 | 三个作者适配器合成 AuthorDirectoryAdapter，共享不可变 AuthorSummary；举报索引/链接和显示名集中；十处重复分页默认值归 PageSizePolicy，50/100 两档上限保持原行为。各域目标选择 SQL 与可见性规则保留独立。 |
| B27 | 已修 | 空目录 | 已清理历史重构遗留空目录；Git 不追踪空目录，旧报告数量仅代表当时工作区。 |
| B28 | 已修 | 无引用端口 | GetContentArticleUseCase、ContentArticleStore、MediaAssetStore 已删除。 |
| B29 | 已修 | 缓存注释漂移 | 登记缓存名称与实现已对齐。 |
| B30 | 待处理 | 存储客户端生命周期 | ConcurrentHashMap.compute 中关闭客户端仍在；需兼顾持锁 I/O 与在途请求使用旧客户端的生命周期。 |
| B31 | 已修 | 读取事务边界 | 完成用例/代理/缓存/远端 I/O 审计，详见 TRANSACTION_BOUNDARIES.md。补必要只读入口、资料 REPEATABLE_READ；有写副作用的读取使用写事务，远端连接测试在事务外。 |
| B32 | 待处理 | 配置登记扩展性 | Map.of 当前合法，超过十组需改 Map.ofEntries；属于维护事项，不是当前运行故障。 |
| B33 | 待处理 | WebSocket 规则归属 | 订阅/发送鉴权和限流仍集中在 WebSocketConfig，后续拆为有测试的入站安全策略。 |
| F1 | 待处理 | 详情页重复 | 详情页面和 composable 的共同行为仍需提取，保留类型特有展示。 |
| F2 | 待处理 | 共享状态生命周期 | useAdminReportBadge/useMediaAssetAccess 等仍需会话隔离审计；useDeviceId 已有 window 守卫，useSiteSettings WeakMap 按 state 隔离，不应全部等同 SSR 泄漏。 |
| F3 | 待处理 | 组件职责过多 | 上传 runtime、论坛编辑器、评论面板等仍较大；行数不能替代职责分析。 |
| F4 | 待处理 | 前端 i18n | 部分后台文案和错误兜底未国际化。 |
| F5 | 待处理 | 疑似无用导出 | 需同时核验 Nuxt 自动导入、插件入口与测试引用，原报告 30 个不能直接按文字搜索删除。 |
| F6 | 待处理 | 用户 ID 精度 | services/admin/forum.ts 仍对用户 ID Number 转换，需改字符串并补契约测试。 |
| F7 | 待处理 | 列表与媒体性能 | 分页已有上限，但播放器仍聚合最多 10,000 条；长列表虚拟化、图片优先级需按场景处理，首屏图不应一律 lazy。 |
| F8 | 待处理 | 类型断言和规则绕过 | 现有双重断言/ESLint 豁免需按实际类型边界逐个评估。 |
| F9 | 待处理 | 前端组织方式 | services 与 features/content 并存；后续按领域渐进统一。 |
| F10 | 待处理 | 测试范围 | store、中间件、layout 的行为覆盖仍需补齐，不能仅凭没有直接 import 认定没有间接覆盖。 |
| F11 | 已修 | 侧栏父项直达 | 链接和展开按钮已分离，桌面/移动路径组件测试通过。 |
| F12 | 已修 | E2E hydration | 关键交互等待 hydration；测试等待页面全部外部资源仍可能受 CDN 影响，不能将单 worker 成功当作并发性能结论。 |
| F13 | 已修 | 音乐样本分级 | 匿名音乐样本使用 GENERAL 的 593；用例验证 UI 队列/迷你条与沉浸层，不验证外部音源一定可播放。 |
| F14 | 已修 | 真实后端 E2E | 显式 LIVE_BACKEND 开关；本次四个场景连接最新真实后端、单 worker 全部通过，CI 默认仍跳过这些场景。 |
| E1 | 已修 | 后端版本管理 | 已建 Git 历史；本批修复在本地提交，未推送的提交不等同远端同步。 |
| E2 | 已修 | 前端版本管理 | 历史工作已提交；当前分支和远端状态由 git status/log 确认。 |
| E3 | 已修 | CI | 前后端质量工作流存在；存在配置不等于远端已执行通过。 |
| E4 | 已修 | OWASP suppression 文件 | 缺失文件已补；默认 verify 不执行 dependency-check，需要单独漏洞扫描门禁。 |
| E5 | 待处理 | 环境启动约定 | 已用 dev + 显式开启 ClamAV 验证健康，但 IDE/部署启动配置仍需持久落实；缺失 profile 不能自动降级为 dev。 |
| E6 | 待处理 | 凭据与恢复 | 环境凭据、Redis ACL 与配置加密主密钥仍需受控备份/轮换和恢复演练。 |
| E7 | 待处理 | 依赖覆盖 | Boot BOM 和前端 overrides 的覆盖需升级时逐项核查及漏洞扫描。 |

## 后续顺序与关闭标准

先做 B7 方法级授权与 B8 认证故障分类，再做 B10 安全 URL 策略及 F2 会话状态隔离；搜索方案和索引调整需先做性能基线，再处理 B11/B12/B13/B15/B16/B18。商城不应接入未经验证的会话、库存、账务幂等和事件一致性能力。

每条关闭记录必须包括实际代码改动、验证命令及结果、剩余限制。仅编译、Mock 测试、降低轮询频率或修改报告状态均不能替代完整验证。报告中描述的目标标准与当前实现必须明确区分。

开发入口：[开发规范](DEVELOPMENT_GUIDE.md)、[数据库变更规范](DATABASE_CHANGE_GUIDE.md)、[运行维护](OPERATIONS_RUNBOOK.md)、[事务边界](TRANSACTION_BOUNDARIES.md)。
