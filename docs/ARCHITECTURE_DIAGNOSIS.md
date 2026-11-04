# EUFrame 架构缺陷与验收台账

更新：2026-09-16。Java 21 / Spring Boot 3.5.16，Nuxt 4.5.1，21 个 Maven 模块；迁移至 V50（V42、V48 为 Java migration）。本地 V41 历史差异已在备份、结构核验和副本演练之后定向修正，原库已升级 V50、真实启动 UP；其他环境必须独立验收。

## 当前结论

模块化单体与主要业务归属适合继续建设，不需要为了“企业级”改成微服务或强制每个模块相同层数。具体标准见 [模块边界](MODULE_BOUNDARY_BASELINE.md)、[业务设计](BUSINESS_MODULE_FIT.md) 与 [实施路线图](ARCHITECTURE_ROADMAP.md)。

仍有明确欠缺：identity/growth/chat/danmaku 的实现依赖，部分服务/组件职责混合，五品类写能力和完整署名链路不足，生产容量与恢复验收未完成。旧台账的“已修”只指所列问题及验证范围，不等于全系统零缺陷。文档归档后本表保持 B/F/E 编号和剩余限制。

## 最近验证口径

2026-11-04 后端 CI 镜像修复：两个 S3 集成测试类在启动 MinIO 时失败，Docker Hub 对 `minio/minio:RELEASE.2024-12-18T13-15-44Z` 返回 404 / pull access denied；改为 Quay 后，后续 Actions 日志仍返回 401。已读取官方仓库当前 README，社区版现为源码分发。两个测试改为共用 `MinioTestContainer`，按固定上游提交 `16f8cf1c52f0a77eeb8f7565aaf7f7df12454583` 构建真实 MinIO 测试镜像；此提交对应原 release，测试断言保持一致。构建要求及来源见[测试镜像说明](../euframe-storage-adapter/src/test/resources/minio/README.md)。

本次本地验证：全模块 Checkstyle 通过；存储适配器及其依赖实际执行 112 项测试，0 失败/错误。两个 MinIO 测试类因当前会话无法访问 Docker 而未执行，不能计为通过；完整 `clean verify` 同样因 Docker 命名管道拒绝访问，停在 security 模块的 Redis 集成测试。已核验上游 tag 指向的提交、源码的 Go 版本要求和构建命令，但尚未完成 Docker 镜像构建。验证记录保存在工作区 `.tools/ci-storage-20261104/`；该目录的 `verify_minio_source.py` 在普通终端检查 Docker、隔离运行存储测试，并核对两个 MinIO 套件中适用的 9 个测试方法确实通过。关闭条件：实际构建镜像、通过两个 MinIO 套件及完整 `clean verify`，再确认 GitHub `quality` 工作流通过。

此前通知架构改造与文档收拢：149 后端套件/774 记录、0 失败/错误、1 个生成工具跳过；前端 982 单测、lint/vue-tsc、浏览器 24 和 Worker 10 项通过。本地 V50 实际启动健康/就绪 UP，最终生成目录已清理，完整证据见[路线图](ARCHITECTURE_ROADMAP.md)。

上一轮完整基线（21:36–21:45）：后端 148 套件/767 记录、0 失败/错误、1 个生成工具跳过；前端 148 文件/982 单测、lint/vue-tsc 通过；浏览器 24 项全部通过；OSV 189 组件/0 告警、npm audit 0。当前通知改造及文档收拢的结果在 [路线图](ARCHITECTURE_ROADMAP.md) 更新，不混用历史数字。

历史审查和旧文档归档在工作区 .tools/archive/docs-before-consolidation-2026-09-16.zip；其他旧日志按同名条目保存在 before-foundation-2026-09-16.zip。开发者应从 docs/README.md 阅读当前规则，而非同时维护多份结论。

## 业务复核新增事项

| 编号 | 状态 | 处置与剩余边界 |
| --- | --- | --- |
| BR1 | 已修 | V49 草稿不再凭规范化名称合并身份；来源署名与可选 contributor 分离，账号权限仍以 article.author_id 为准 |
| BR2 | 已修 | 规范化后为空的旧署名跳过回填，原值保留；带空白旧数据升级已验证 |
| BR3 | 已修当前路径 | 旧字段同事务投影；字幕/歌词 ID 原位更新，保留关联；新署名完整编辑/展示仍属 BR9 |
| BR4–BR5 | 已修 | 钱包单资产调整、幂等载荷匹配、金额范围和结果一致性；不声称是商城清结算总账 |
| BR6 | 已修 | 快照比较函数体、稳定种子、生成列和精度，含变异检测 |
| BR7 | 已修门禁 | 模块依赖白名单及具体适配器边检查；通知改造后例外减为 13 类/77 边，既有债务仍需治理 |
| BR8 | 已修 | 区分后端业务文案与传输诊断，按 messageKey 本地化 |
| BR9 | 待建设 | 图集/文学/游戏投稿、小说章节/游戏发行版、完整署名编辑展示；非删除目录即可补齐 |
| BR10 | 验收不足 | 撤回无依据的成长查询/无限列表性能结论；容量仍需实际负载测量 |
| BR11 | 已修 | 保存后获取服务器子项 ID 和实际状态，刷新失败阻止继续覆盖，保留本地内容 |
| BR12 | 本地已修 | V41 checksum=0 已受控修复，V42–V50 已执行；备份含原库/.env/旧主密钥 |
| BR13–BR14 | 已修 | Vue 测试 props 类型门禁；编辑页 SSR 使用请求上下文 fetch 转发登录 Cookie |
| AR1 | 已实现并验证 | 通知应用与 SQL/Web/实时实现解耦，同事务 outbox、并发去重、用户隔离和旧消息兼容通过真实持久化测试 |

## 状态定义

| 状态 | 含义 |
| --- | --- |
| 已修 | 有代码改动 + 针对性验证；限制列写明未覆盖的边界 |
| 取舍保留 | 经核实是有意设计，改动会破坏既有语义；约束写入策略文档 |
| 部分完成 | 主要风险已消除，仍有明确剩余范围 |

## 逐项核对

| 编号 | 当前状态 | 事项 | 证据和限制 |
| --- | --- | --- | --- |
| B1 | 已修 | 浏览标识信任边界 | ClientIpResolver 保留原始 socket peer；preview/prod 关闭自动 forwarded 改写。上游仍必须覆盖用户提交的转发头，见 B57。 |
| B2 | 已修 | 弹幕无界查询 | historyPage 按 (video_time_ms,id) 游标、单页最多 500；客户端最多 10,000。播放时间窗口加载见 F7。 |
| B3 | 已修 | outbox 空闲高频轮询 | RealtimeOutboxSchedule 按最近批次结果在 100ms/1500ms 间切换；空批与错误均退避。 |
| B4 | 已修 | outbox 阻塞共享调度 | 批内并行等待确认，独立 outbox 调度器，维护调度器 4 线程，WebSocket 独立。 |
| B5 | 已修 | 多实例维护任务 | ScheduledTaskRunner + Redis 租约；outbox 用 SKIP LOCKED 加 attempts 校验允许多实例并行。租约到期后的长任务重叠仍靠幂等与执行时长治理。 |
| B6 | 已修 | 会话生命周期 | sid 绑定、整族撤销、轮换并发、HTTP/WS 出站校验、单次重试、浏览器 Web Locks；QQ 整页回调改为短期一次性、绑定浏览器的票据交换。真实 HTTP/STOMP 与桌面/移动双标签手动登录退出浏览器用例通过。无 Web Locks 浏览器按策略停止自动刷新并提示重新登录（见策略文档）；真实 QQ 厂商链路未验收。 |
| B7 | 已修 | 方法级授权覆盖 | 10 个管理 Controller 类级 PreAuthorize；修复 EDITOR 可任免版主的实际越权；真实过滤器链验证权限矩阵，ArchUnit 阻止新增无注解 Controller。 |
| B8 | 已修 | 认证基础设施故障诊断 | 令牌只解析一次；无效令牌与基础设施异常分开，后者返回 no-store 的 503 与 Retry-After。 |
| B9 | 已修 | 吊销 cutoff 损坏 | 格式不可解析时返回已吊销并记录错误，Redis 集成测试验证。 |
| B10 | 已修 | 富文本安全策略 | 三域 URL 规则收口到 core 的 SafeHtmlUrls；非法链接摊平、非法图片移除留 alt、出站统一加固。 |
| B11 | 已修 | 中文搜索与全文索引 | V47/V48 建立纯文本列与 pg_trgm 三元索引，中文走子串匹配、英文保留全文检索；HTML 属性不再被当作正文命中。10 万条合成数据本地基线，不含分词与相关度排序——语义分词须另立 ADR（见策略文档）。 |
| B12 | 已修 | 论坛正文搜索 | V42 用 HTML 解析器回填无隐藏块 search_text，查询与总数统一带查看权限；V47 补三元索引。生产容量基线待部署环境验收。 |
| B13 | 已修 | 热门查询计划 | 候选集先分页再装配，作者/封面批量读取；10 万条本地基线 popular 33–37ms，有/无统计行两个分支均验证。非生产容量结论。 |
| B14 | 已修 | 关注列表 N+1 | 批量查作者与成长账户，查询数不随页内人数增长。 |
| B15 | 已修 | 成长统计逐任务 COUNT | 改为两条分组查询，查询数与任务规则数解耦。 |
| B16 | 已修 | OFFSET 与总数成本 | PageWindow.offset() 统一走 OffsetPaginationPolicy（上限 10,000），InteractivePaginationGuard 在 HTTP 层覆盖遗留 Spring Data 端点；批量导出另建游标接口。准确总数与页码为后台刻意保留，成本随筛选范围变化。 |
| B17 | 已修 | 缓存自调用历史判断 | 无调用者的 getConfigItem 已移除。 |
| B18 | 已修 | 搜索总览串行查询 | 内容总览合并为一次分组查询，作者与封面批量读取；10 万条本地基线 138–183ms（改造前约 493–530ms）。 |
| B19 | 已修 | 按天业务时区 | 浏览去重与上传每日配额统一使用 BusinessClock 绑定的业务时区日界线，不再依赖数据库时区；日界线用例通过。媒体存储路径仍按 UTC 分目录，属标识路径，不参与配额判定。 |
| B20 | 已修 | JPA @Data | 18 个实体均不再使用 @Data。 |
| B21 | 已修 | 转换与密码异常 | 兼容密码编码器增加诊断日志；后续确认 JsonListConverter 无生产消费者，已删除闲置实现和专用测试，不再保留空转换层。 |
| B22 | 已修 | 公开资料投影 | toPublicProfile 显式字段投影，测试锁定不下发字段与三档隐私。 |
| B23 | 已修 | JSON 响应信封 | 媒体 access-url/download-url 统一 Result 信封；二进制流、304 与重定向继续用 ResponseEntity，属 HTTP 语义而非信封不一致。 |
| B24 | 已修 | 后端 i18n | 建立 messageKey + 参数的错误契约，ApiMessageAdvice 按业务码补默认 key 并对非中文 locale 返回安全译文，资源在 `i18n/messages{,_en}.properties`，响应带 `Vary: Accept-Language`。历史详细中文消息按兼容保留，新增业务错误必须带 key——这是刻意的渐进迁移，不代表全部文案已翻译。 |
| B25 | 已修 | 双存储实现 | 2026-10-13 V96：头像、横幅、帖子与评论配图、商品图、装扮图、主题背景并入媒体资产的分片上传管线（上传用途 PUBLIC_IMAGE / PRIVATE_IMAGE，经同一套检查、配额与授权）；旧 `/api/file/upload`、`/api/uploads/**` 直链与 euframe-storage 模块删除。已有的 `/api/uploads/` 引用登记为 `legacy-uploads` 位置下的资产，业务字段改存站内地址 `/api/content/media-assets/{id}/content`。123 云盘直链等外站地址原样保留。 |
| B26 | 已修 | 重复投影、路由与分页策略 | 三个作者适配器合成 AuthorDirectoryAdapter；十处重复分页默认值归 PageSizePolicy。 |
| B27 | 已修 | 空目录 | 历史重构遗留空目录已清理。 |
| B28 | 已修 | 无引用端口 | GetContentArticleUseCase、ContentArticleStore、MediaAssetStore 已删除。 |
| B29 | 已修 | 缓存注释漂移 | 登记缓存名称与实现已对齐。 |
| B30 | 已修 | 存储客户端生命周期 | 修复连续热更新待关闭实例泄漏、旧版本覆盖新版本、关闭中创建；测试使用并发屏障。5 分钟宽限对超长传输仍有上限。 |
| B31 | 已修 | 读取事务边界 | 只读边界落实；副作用改为主提交后独立事务并在事务外 catch；媒体与缓存的长 I/O 边界分别由 B59/B60 的持久状态机承担。详见[事务边界](TRANSACTION_BOUNDARIES.md)。 |
| B32 | 已修 | 配置登记扩展性 | 改 Map.ofEntries，新增配置组不再受 Map.of 十组上限约束。 |
| B33 | 已修 | WebSocket 规则归属 | 拒绝未知 SEND/SUBSCRIBE、broker 直写、别名与通配订阅，并增加出站会话检查；见 B43/B44。 |
| B34 | 已修 | 123pan 孤儿上传回收 | 回收前核对数据库登记与待处理补偿任务，避免提交后崩溃误删正常资产；停用位置与单厂商初始化失败互相隔离。真实 123pan 厂商生命周期属外部验收。 |
| B35 | 已修 | WS 票据重复解析 | CONNECT 三次解析合并为一次验签；logout 保留 jti/exp 提取供黑名单 TTL。 |
| B36 | 已修 | 会话策略未显式 | SecurityConfig 显式 STATELESS；主代码无 HttpSession（QQ state 存 Redis）。 |
| B37 | 已修 | 私信已读回执无上限 | 批量已读 UPDATE RETURNING 输出固定大小的读取水位，发送与已读共用会话事务锁，旧数组回执兼容。 |
| B38 | 已修 | ResponseStatusException 被吞成 500 | 专用 handler 在兜底前透传状态码与 reason。 |
| B39 | 已修 | IAE/AccessDenied 消息透传 | 返回固定消息，原始异常消息不写用户响应。 |
| B40 | 已修 | QQ OAuth 客户端无显式超时 | connect/read/write 5 秒、单 call 12 秒。回调含两次调用，12 秒不是回调总超时；真实 QQ 网络未验收。 |
| B41 | 已修 | 私信会话列表无分页 | 后端 page/size 与前端继续加载、去重、迟到结果校验；聚合成本归 B16。 |
| B42 | 已修 | 主题列表无分页且无配额 | 可分页，每作者 50 配额按事务 advisory lock 并发保护。2026-10-05 起老主题市场（system.theme、/api/themes）整体移除，改为用户模块 theme 子域的每人一份主题，不再有列表与配额问题。 |
| B43 | 已修 | STOMP broker 绕过 | 明确允许列表，禁止客户端直写、原始订阅与通配符。 |
| B44 | 已修 | 访问会话与持续订阅撤销 | JWT sid + HTTP/WS 入站出站校验；真实 HTTP/STOMP 验证退出后旧凭据与旧订阅失效。 |
| B45 | 已修 | 刷新并发与清理事务 | 账号→会话固定锁顺序，登出校验 verifier，分批清理未轮换与已轮换过期行。 |
| B46 | 已修 | 媒体登记后误删与回收 | 数据库提交作为删除边界；确认失败保留对象等待重试，已登记资产永不删除；本地分片清理不再吞掉删除失败。跨远端状态机见 B60。 |
| B47 | 已修 | 论坛搜索与列表权限 | 纯文本匹配、隐藏块排除、板块与整帖权限、count/list 统一条件。 |
| B48 | 已修 | 隐藏帖子回复读取 | ForumDiscussionAccess 统一限制隐藏/待审/草稿/板块的回复与楼中楼；回复解锁参与语义保留。 |
| B49 | 已修 | 副作用先提交与提交异常 | AfterCommitSideEffects 在主事务提交后以独立事务执行奖励与通知，并在事务外 catch（含提交阶段异常）。这是刻意保留的尽力执行语义，资金类业务不可复用。 |
| B50 | 已修 | 连续存储热更新泄漏 | 每个退休实例独立跟踪，过时版本不会替换新配置。 |
| B51 | 已修 | QQ OAuth state 未绑定浏览器 | HttpOnly state Cookie 与 Redis 单次 state 双重验证，跨浏览器回调拒绝。 |
| B52 | 已修 | 关键消息/身份/搜索 ID 精度 | 相关 ID 显式字符串序列化，Long.MAX_VALUE 与真实 STOMP 回归。 |
| B53 | 已修 | 私信跨实例路由 | 双 Spring Boot 实例共享 PostgreSQL/Redis/RabbitMQ 的集成测试：跨实例私信送达，退出后旧订阅不再接收。生产多节点部署仍需按运行手册验收。 |
| B54 | 已修 | 举报列表 N+1 与 offset 溢出 | 禁言状态批量读取，分页 offset 使用 long。 |
| B55 | 已修 | 举报幂等失败事务/并发禁言 | ON CONFLICT DO NOTHING 保持事务可继续；禁言续期与撤销按目标加锁串行。 |
| B56 | 已修 | 端口泄露 Spring Data | 出站端口改用 PageWindow/PageResult，ArchUnit 规则不再豁免。 |
| B57 | 已修 | 转发头提前覆盖原始来源 | preview/prod 关闭 framework 改写，可信上游解析单一归属；仍要求边缘代理正确覆盖头。 |
| B58 | 已修 | 刷新状态码/退出虚假成功 | 40102 对应 HTTP 401；撤销基础设施失败回 503，前端本地清理但不提示成功。 |
| B59 | 已修 | 缓存撤销一致性 | V43 在同一数据库事务内推进缓存命名空间版本，RevisionCacheResolver 每次缓存操作读取权威版本并绑定命名空间；迟到的旧读无法写回新命名空间，回滚不会推进版本，事务内不使用共享缓存。浏览计数刻意不触发失效。Redis 故障用例通过。全局命名空间行在写密集负载下的竞争需容量验证。 |
| B60 | 已修 | 媒体完成租约及持久补偿 | V44 建立持久操作状态（COMPLETE/CLEANUP/CONFIRM）、工作与分片租约、事务内 token fencing、失败退避重试；崩溃后由新执行者接管，旧执行者无法写回。真实本地磁盘与 MinIO 验证远端完成后崩溃恢复、初始化响应丢失清理、删除失败重试、提交后确认失败不删除资产。真实 123pan 丢失响应与厂商生命周期属外部验收。 |
| B61 | 已修 | 后台策略与实际消费一致性 | 逐字段列出实际消费者、默认值与未实现项（[策略文档](POLICY_AND_ARCHITECTURE_DECISIONS.md)），未实现项在后台明确标注 planned；配置补丁在行锁事务内合并，公告与维护设置不再互相覆盖；禁言受保护账号矩阵在用例事务内锁定校验。planned 项保持未实现，不是缺陷遗留而是范围声明。 |
| B62 | 已修 | 系统敏感配置明文 | V45 将 OAuth、邮件凭据以 AES-256-GCM（AAD 绑定配置键）持久加密，启动时迁移旧明文，运行缓存只保留非敏感字段，密钥或迁移失败即中止启动。真实 `pg_dump`/`pg_restore` 后原密钥解密成功、错误密钥失败。密钥轮换流程见 E6。 |
| B63 | 已修 | 实时鉴权查询放大 | HTTP 与 STOMP 鉴权改为一条会话/账号投影查询，保留逐请求撤销检查；集成测试断言鉴权只准备一条语句，并覆盖撤销、过期、令牌版本落后、账号停用与跨账号会话。生产 RPS 压测属部署验收。 |
| B64 | 已修 | 定时任务大批处理 | V46 为论坛热度建立持久游标与 SKIP LOCKED 分批（每批 2,000），浏览去重清理每批 5,000；单帖热度不再每次全表扫描。热度是最终一致预计算值，大表全周期耗时需监控。 |
| E1 | 已修 | 后端版本管理 | 后端 main 已建立 Git 历史与远端跟踪。 |
| E2 | 已修 | 前端版本管理 | 历史工作已提交，当前状态由 git status/log 确认。 |
| E3 | 部分完成 | CI | 前后端质量工作流存在；2026-11-04 后端 MinIO 镜像拉取失败改为固定官方源码构建，镜像构建、实际容器测试及远端完整工作流待验收，见最近验证口径。 |
| E4 | 已修 | OWASP suppression 文件 | 缺失文件已补；漏洞门禁由 E7 的 SBOM + OSV 承担。 |
| E5 | 已修 | 环境启动约定 | ApplicationProfileConfigurationTest 锁定「无 profile 时按安全默认启动」：接口文档关闭、Cookie secure、恶意文件扫描为 clamav，缺失 profile 不会降级为 dev；dev 只能显式开启，并提供 `scripts/start-dev.ps1`。部署侧启动配置仍由运维按运行手册落实。 |
| E6 | 部分完成 | 凭据与恢复 | 已实现存储凭据轮换入口，并用真实 `pg_dump`/`pg_restore` 验证恢复后配置密文可用原密钥解密、错误密钥被拒。生产备份排程、Redis ACL 轮换与 RPO/RTO 演练需实际部署环境，本地不伪造结论。 |
| E7 | 已修 | 依赖覆盖 | 按实际解析依赖生成带校验哈希的 SBOM 并查询 OSV；首轮发现 Jsoup、Netty、Tomcat、RabbitMQ 客户端共 13 条公告并全部升级（Tomcat 公告修复版本未发布，改用更高的 10.1.60），复扫 193 组件 0 告警；扫描脚本拒绝不完整 SBOM，已接入 CI。npm 侧 0 告警。0 告警不等于不存在未知漏洞。 |
| E8 | 已修 | 前端已知依赖漏洞 | 兼容升级，可由锁文件干净安装，npm audit 0。 |
| F1 | 已修 | 详情页重复 | 音乐、视频、文学、图集、游戏五类详情统一使用 useContentDetail 的共享生命周期与延迟分区，域特有逻辑（音轨、剧集、展示模型）保留在各自 composable。 |
| F2 | 已修 | 共享状态生命周期 | 消息与内容 feed 运行时状态改为按 Nuxt 实例隔离的 WeakMap，不写入 payload、不挂载到 nuxtApp；上传 runtime 按 scope 与账号退出清理。 |
| F3 | 部分完成 | 组件职责过多 | 已拆出上传恢复（media-upload-recovery）、上传进度与速度计算（media-upload-progress，含 8 条独立用例）、审核媒体编辑区；评论面板改用共享 InfiniteScrollSentinel，删掉自建 observer 并顺带修好「要先往上滚才能再触发」。剩余：论坛编辑器模板 323 行需按区块拆子组件，后端 ForumTopicService 的投票/访问/发布职责需按场景梳理，见[路线图](ARCHITECTURE_ROADMAP.md)。 |
| F4 | 已修 | 前端 i18n | 后台审核工作台、媒体编辑区、通用数据表接入 i18n；122 处 unwrap 中文兜底全部改为 `api.<domain>.<fn>` key，中英两份 locale 按域生成；新增 resolveErrorMessage 统一「后端文案 > messageKey 译文 > 兜底 key」优先级。传输层不得再持有用户可见字面量已写入规范并由 eslint 约束依赖方向。 |
| F5 | 已修 | 疑似无用导出 | 核验 Nuxt 自动导入、插件入口与测试引用后删除 7 个确无调用者的组件/composable；原报告 30 个不能按文字搜索直接删除。 |
| F6 | 已修 | 用户 ID 精度 | 私信、通知、登录、公开资料、搜索、通知游标、钱包、成长规则、后台内容/分类/举报投影的 Long ID 统一字符串序列化，水位用 BigInt；ApiIdentifierContractTest 作为可执行门禁防止回归。 |
| F7 | 已修 | 列表与媒体性能 | 弹幕按播放时间窗口加载；内容 feed 引入自动加载窗口上限（240 条），到顶后停止自动翻页改显式继续，内容仍可达，3 条回归用例锁定。复核发现卡片已用 aspect-ratio 占位、lazy/eager 划分本就合理，原「图片一律 lazy」的描述与实际不符。首屏 LCP 图的 fetchpriority 属优化项，需真实测量后再做。 |
| F8 | 已修 | 类型断言和规则绕过 | `no-explicit-any` 提为 error（当前 0 违例）；新增 ESLint 规则禁止 app/ 下双重断言。双重断言 6 → 2：2 处 Nuxt useRequestFetch 本就不需要双重断言，2 处 STOMP 随重复消除收敛，剩余 XHR 与 Artplayer 两个真实外部边界已就地写明理由。测试中的断言不受该规则约束（构造替身属正当用法）。 |
| F9 | 已修 | 前端组织方式 | 确立并落实规则：一个域的传输层只能有一个归属地。删除重复的 features/identity/api/follow-user（与 services/user/follow 打同一端点且缺 ID 规范化）；content 域传输层统一进 features/content（移入 content-taxonomy，services/content 目录移除）；STOMP 客户端构造收敛为单一 stomp-client。依赖方向仍由 eslint no-restricted-imports 强制。 |
| F10 | 已修 | 测试范围 | 补齐路由授权、布局滚动、路由过渡、会话事件与互斥锁、已读水位、弹幕窗口等行为用例；当前 149 文件 970 用例。覆盖率不等于行为穷尽。 |
| F11 | 已修 | 侧栏父项直达 | 链接与展开按钮分离，桌面/移动路径组件测试通过。 |
| F12 | 已修 | E2E hydration | 关键交互等待 hydration；单 worker 成功不等于并发性能结论。 |
| F13 | 已修 | 音乐样本分级 | 匿名音乐样本使用 GENERAL 分级；用例验证 UI 队列与迷你条，不验证外部音源可播放。 |
| F14 | 已修 | 真实后端 E2E | LiveBrowserSmokeIT 启动真实 Spring Boot 并种子化本地媒体，Playwright 22 场景全部执行通过、0 跳过，覆盖列表往返、详情、音乐跨页状态、消息与 SPA 导航。 |
| F15 | 已修 | EDITOR 导航缺举报入口 | 前端导航白名单补 /admin/reports 并加角色用例；权威授权仍在后端。 |
| F16 | 已修 | unwrap 调用点重放迁移 | 业务调用迁移请求工厂，修复 unwrap+协调器 3 次请求；只有业务码 40101 触发一次恢复。 |
| F17 | 已修 | HTTP 与协调器组合重复请求 | 组合回归由 3 次修正为首发+刷新+一次重试，仅通知最终错误。 |
| F18 | 已修 | 跨标签会话与 Cookie 顺序 | Web Locks 锁内探测，桌面与移动浏览器均验证两标签共享 HttpOnly Cookie 只发生一次刷新，且手动登录/退出会同步另一标签而不触发对方登出。不支持 Web Locks 的浏览器按策略降级。 |
| F19 | 已修 | 消息 runtime/预览重试 | Nuxt 实例 WeakMap，预览响应在请求工厂内部适配。 |

## 关闭要求与后续优先级

当前优化顺序以[架构路线图](ARCHITECTURE_ROADMAP.md)为准：先减少明确的应用/适配器耦合，再按业务场景治理大服务和品类写模型，同时准备容量/恢复验收。已修的 F4/F8/F9 不再重复列为全部未完成；新增发现需给出独立证据与范围。

每项关闭必须有明确范围、代码证据、针对性验证和剩余限制。已修不表示全系统无漏洞；取舍保留的项目不得在后续迭代中被当作缺陷「顺手修掉」，改动前先读[策略与取舍](POLICY_AND_ARCHITECTURE_DECISIONS.md)。不得将默认关闭、环境依赖或历史 E2E 写成本次执行成功。

开发入口：[统一开发规范](DEVELOPMENT_GUIDE.md)、[数据库](DATABASE_CHANGE_GUIDE.md)、[事务边界](TRANSACTION_BOUNDARIES.md)、[运行维护](OPERATIONS_RUNBOOK.md)、[媒体补偿设计](MEDIA_RECOVERY_DESIGN.md)。
