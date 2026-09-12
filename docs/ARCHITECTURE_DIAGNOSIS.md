# EUFrame 架构缺陷核对与修复台账

更新日期：2026-09-13。后端 Java 21 / Spring Boot 3.5.16，21 个 Maven 子模块（含 server，连父 POM 的 reactor 为 22 项）；前端 Nuxt 4；数据库迁移 V1–V40。

本报告以代码和实际执行为依据。历史诊断和修复证据可通过 Git 历史追溯。表内“已修”表示所列缺陷范围闭环，不表示系统已经通过企业级容量、安全或可用性认证。

## 当前结论

系统是模块化单体。content、forum、interaction、collection、moderation 采用端口与适配器结构；user/message 的其他应用逻辑仍存在直接依赖 Web DTO 和持久化实现的情况。ArchUnit 覆盖已规定的边界，未把未迁移模块视为全部合规。管理端 Controller 已有方法级授权，但业务对象归属、字段权限、会话撤销仍需由各用例保证。

54 个历史条目：**已修 28、部分完成 0、待处理 26**，剩余后端 15、前端 8、工程运维 3。本轮关闭 **B7、B8、F2、F6**；B3、B4、B26、B31 是上一轮关闭项。待处理项包含需要性能基线或进一步核实的维护事项，不应全部视为已证实漏洞。

## 本轮修复与发现

- **B7 授权**：补齐 10 个管理 Controller 的类级权限和高敏感方法的 ADMIN 权限。实际发现 EDITOR 通过宽泛的论坛 URL 规则可以任免版主，服务内也无角色校验；现由具体 URL 和方法权限共同限制，前端隐藏不允许操作的入口。管理员继承审核员权限，商户不能进入后台。
- **B8 认证故障**：JWT 验签和声明读取合为一次，复用初始化后的不可变解析器。签名/声明错误保持未认证；Redis、账号目录等认证路径异常返回不可缓存的 503。下游请求只执行一次，其异常向外传播，避免原代码在提前拒绝分支捕获下游异常后重入请求链。
- **F2 会话状态**：举报角标、签名媒体 URL、站点设置请求及滚动历史以 Nuxt 实例划定共享范围。会话用代次与用户/角色共同标识，资料、角标、媒体和 WS ticket 拒绝旧会话的迟到响应；缓存资料按当前用户 ID 校验。Nuxt 的 useState 可返回不同的 toRef 包装，原测试桩总返回同一个 ref，掩盖了请求去重缺陷，本次按实际语义补回归。
- **F6 ID**：版主任免保留字符串 ID，并一并修复板块分类表单的 Number 转换。公共 ID 转换拒绝已失真的数字，不尝试把丢失精度的数据补回。

本轮没有数据库 DDL、索引或迁移变更。Spring 安全注解仅放在 Web 适配层，未把 Spring Security 依赖引入已分离的领域契约。

## 本轮验证

- 后端 `clean verify`：**109 个测试套件、564 个测试，0 失败、0 错误、0 跳过**，约 2 分 41 秒；包含 PostgreSQL/Redis/RabbitMQ Testcontainers、Flyway 迁移和 11 条 ArchUnit 规则。
- `AdminAuthorizationIntegrationTest` 使用实际 SecurityConfig、JWT filter、Spring MVC 和方法代理，业务服务为 mock；验证五类身份的访问矩阵、高敏感方法直接调用拒绝、字符串大整数绑定。JWT 异常测试注入 Redis/目录失败并断言请求未执行，另验证下游异常只传播一次。它们不是生产故障注入或渗透测试。
- 前端全量单测 **140 个文件、929 个测试通过**；lint、typecheck 均通过。新增 12 个会话隔离测试、8 个 ID 契约用例，另补会话故障分类和登出竞态测试。隔离测试模拟两个独立 Nuxt 实例，并为每次 useState 调用创建新 toRef；这类测试验证状态归属，不替代多租户生产验收。
- 最新后端 JAR 复制到验证目录，以 dev profile、显式 ClamAV、127.0.0.1:18080 启动，健康状态 UP。完整 Nuxt 构建及 Playwright **18/18 通过**（桌面/移动、单 worker，约 1 分钟），其中 4 个场景使用真实后端列表/详情/音乐数据，其他场景含浏览器 mock；不能据此宣称实际管理写接口全部完成端到端测试。
- 本轮未执行 OWASP/NVD、npm audit、压测、长期故障注入或远端 CI。Nuxt 构建仍有依赖导出规则弃用和 chunk 体积告警。上一轮 outbox 线程转储和空表扫描观察保留在历史记录，本轮不重复作为容量结论。
- Testcontainers 使用临时数据库；真实详情访问会按业务规则增加去重浏览计数。验证进程在完成后停止，Docker 依赖保留运行。

复核命令（分别在后端/前端仓库执行，Java 21、Docker、Node 及依赖需就绪）：

```text
mvn -B clean verify
npm run test:unit
npm run lint
npm run typecheck
```

启动已打包后端并准备对应测试数据后，在前端仓库执行：

```powershell
$env:EUFRAME_E2E_LIVE_BACKEND = '1'
$env:EUFRAME_E2E_PORT = '3101'
$env:NUXT_API_PROXY_TARGET = 'http://127.0.0.1:18080'
$env:NUXT_PUBLIC_WS_BASE = 'http://127.0.0.1:18080'
npm run test:e2e -- --workers=1
```

后端权限和认证测试位于 `euframe-server/src/test/java/com/eypasoft/euframe/config/`；前端重点测试为 `tests/unit/session-isolation.test.ts`、`admin-forum-id-contract.test.ts`、`auth-service-browser-contract.test.ts`、`use-auth-session.test.ts`。

## 全量条目

| 编号 | 状态 | 事项 | 当前证据与边界 |
| --- | --- | --- | --- |
| B1 | 已修 | 浏览标识信任边界 | ViewerKeyResolver 统一可信代理 IP 解析；仍需上游代理覆盖转发头。 |
| B2 | 已修 | 弹幕无界查询 | historyPage 按 (video_time_ms,id) 游标、单页最多 500；客户端最多 10,000。播放器时间窗口加载仍属 F7。 |
| B3 | 已修 | outbox 空闲高频轮询 | RealtimeOutboxSchedule 根据最近批次结果选择 100ms/1500ms；空批次和错误均退避，参数校验及 Trigger 时钟测试通过。 |
| B4 | 已修 | outbox 阻塞共享调度 | 批内并行等待确认，共用默认 5s 确认期限；单独 outbox 调度器，维护调度器明确 4 线程，WebSocket 独立。总耗时还包括网络发送及数据库操作。 |
| B5 | 已修 | 多实例维护任务 | ScheduledTaskRunner 接口与 Redis 租约实现保护维护任务；锁前缀 ACL 回归测试通过。outbox 采用 PostgreSQL SKIP LOCKED 加 attempts 校验，允许多实例并行认领。租约到期后的长任务重叠仍需由幂等操作与执行时长治理。 |
| B6 | 待处理 | 会话生命周期 | 7 天访问令牌及无刷新机制仍在；需要会话轮换、撤销与客户端重试的整体方案，不能仅修改 TTL。 |
| B7 | 已修 | 方法级授权覆盖 | 10 个管理 Controller 均有类级 PreAuthorize；钱包、通行证、成长、存储及版主任免按 ADMIN 收紧。发现并修复 EDITOR 可任免版主的实际越权；真实 Spring 过滤器链和方法代理验证匿名/USER/MERCHANT/EDITOR/ADMIN 权限矩阵，ArchUnit 防止新增无注解 Controller。域内对象和字段权限仍由用例校验。 |
| B8 | 已修 | 认证基础设施故障诊断 | 令牌验签与声明只解析一次；无效令牌与认证基础设施异常分开，后者返回 no-store 的 503 和 Retry-After。仅记录异常类型；下游执行移出认证 catch，修复旧拒绝分支可能重复执行请求链的问题。 |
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
| F2 | 已修 | 共享状态生命周期 | 审计会话、举报角标、签名媒体 URL、本人资料、站点设置、滚动历史及浏览器专用缓存。请求注册表按 Nuxt 实例隔离，私有响应按会话代次校验，媒体缓存上限 128；用独立实例和新 toRef 包装测试请求去重、切换账号、登出后迟到响应。设备 ID、调色板、设置广播只在浏览器使用，保留其边界。 |
| F3 | 待处理 | 组件职责过多 | 上传 runtime、论坛编辑器、评论面板等仍较大；行数不能替代职责分析。 |
| F4 | 待处理 | 前端 i18n | 部分后台文案和错误兜底未国际化。 |
| F5 | 待处理 | 疑似无用导出 | 需同时核验 Nuxt 自动导入、插件入口与测试引用，原报告 30 个不能直接按文字搜索删除。 |
| F6 | 已修 | 用户 ID 精度 | 版主任免及板块分类关联提交字符串 ID；normalizeId 拒绝不安全数字。契约测试覆盖 9007199254740993、Long.MAX_VALUE 及无效数字，后端 HTTP 测试确认字符串转 long 后保持精度。其他历史接口的显式映射仍需按变更审查。 |
| F7 | 待处理 | 列表与媒体性能 | 分页已有上限，但播放器仍聚合最多 10,000 条；长列表虚拟化、图片优先级需按场景处理，首屏图不应一律 lazy。 |
| F8 | 待处理 | 类型断言和规则绕过 | 现有双重断言/ESLint 豁免需按实际类型边界逐个评估。 |
| F9 | 待处理 | 前端组织方式 | services 与 features/content 并存；后续按领域渐进统一。 |
| F10 | 待处理 | 测试范围 | store、中间件、layout 的行为覆盖仍需补齐，不能仅凭没有直接 import 认定没有间接覆盖。 |
| F11 | 已修 | 侧栏父项直达 | 链接和展开按钮已分离，桌面/移动路径组件测试通过。 |
| F12 | 已修 | E2E hydration | 关键交互等待 hydration；测试等待页面全部外部资源仍可能受 CDN 影响，不能将单 worker 成功当作并发性能结论。 |
| F13 | 已修 | 音乐样本分级 | 匿名音乐样本使用 GENERAL 的 593；用例验证 UI 队列/迷你条与沉浸层，不验证外部音源一定可播放。 |
| F14 | 已修 | 真实后端 E2E | 显式 LIVE_BACKEND 开关；本批完整 18 个场景通过，其中 4 个场景依赖最新真实后端数据。CI 默认仍跳过这 4 个场景。 |
| E1 | 已修 | 后端版本管理 | 后端 main 已建立 Git 历史与远端跟踪；提交、推送状态以 git status/log 与远端分支核对，不能只依据文档判断。 |
| E2 | 已修 | 前端版本管理 | 历史工作已提交；当前分支和远端状态由 git status/log 确认。 |
| E3 | 已修 | CI | 前后端质量工作流存在；存在配置不等于远端已执行通过。 |
| E4 | 已修 | OWASP suppression 文件 | 缺失文件已补；默认 verify 不执行 dependency-check，需要单独漏洞扫描门禁。 |
| E5 | 待处理 | 环境启动约定 | 已用 dev + 显式开启 ClamAV 验证健康，但 IDE/部署启动配置仍需持久落实；缺失 profile 不能自动降级为 dev。 |
| E6 | 待处理 | 凭据与恢复 | 环境凭据、Redis ACL 与配置加密主密钥仍需受控备份/轮换和恢复演练。 |
| E7 | 待处理 | 依赖覆盖 | Boot BOM 和前端 overrides 的覆盖需升级时逐项核查及漏洞扫描。 |

## 后续顺序与关闭标准

先处理 B10 富文本 URL 安全策略、B22 公开资料显式投影，再完善 B6 会话生命周期；搜索和索引优化须先有性能基线，再处理 B11/B12/B13/B15/B16/B18。商城需要独立验证订单、库存、支付幂等和事件一致性，不能直接沿用展示型缓存与实时通知的保证。

F2 本轮覆盖上述共享状态及其响应回填边界，不表示跨标签页认证刷新、并行登录/退出时浏览器 Set-Cookie 顺序或所有媒体上传 runtime 已完成审计；前两项归入 B6 的完整会话方案，复杂 runtime 的职责与生命周期继续按 F3 处理。清理客户端签名 URL 缓存也不等于撤销已经交付的 URL，其服务端有效期仍由存储策略决定。

每条关闭记录须有实际代码变更、针对性验证和明确限制。报告数字须由实际执行结果汇总；不能把历史 E2E、Mock 测试或配置存在当作本轮运行证据。

开发入口：[开发规范](DEVELOPMENT_GUIDE.md)、[数据库变更规范](DATABASE_CHANGE_GUIDE.md)、[运行维护](OPERATIONS_RUNBOOK.md)、[事务边界](TRANSACTION_BOUNDARIES.md)。
