# 架构实施路线图

这份路线图是当前改进顺序；模块职责以 MODULE_BOUNDARY_BASELINE.md 为准，业务事实以 BUSINESS_MODULE_FIT.md 为准，具体缺陷保留原 B/F/E/BR 编号。当前代码已有模块化单体基础，不能宣称所有模块已完成六边形改造或达到未测量的生产指标。

## 评估与目标

| 维度 | 扫描结论 | 验收目标 |
| --- | --- | --- |
| 业务划分 | 内容/论坛/身份/互动/收藏/治理/通信/平台设置基本有独立所有权，契约与部署模块并非业务上下文 | 新业务有所有者、术语、权限根、一致性边界；不得按页面或品类随意加 Maven 模块 |
| 模型 | 内容读写分离、余额/成长值对象、简单事务脚本各有适用场景；对象“充血”不能代替事务与权限 | 不变量有唯一归属，复杂规则可测试，薄 CRUD/投影不增加空层 |
| 依赖 | 仍有 identity/growth/chat/danmaku 应用层直连适配器，admin→system 是既有例外 | 每次改造消除明确耦合并收紧门禁，不靠移动文件或放宽白名单制造完成状态 |
| 数据 | 外键、唯一约束、索引、稳定 ID 已有基础；不能用当前表数量证明所有未来业务满足范式 | 每次迁移有基数、删除策略、权限、查询计划和旧数据兼容证据 |
| 性能 | 已有批量查询、游标/offset 上限、合成 SQL 基线；无生产 p95/p99/吞吐目标验收 | 用实际数据分布和读写/上传/实时负载评估，不能用删除目录或测试数量推断吞吐 |
| 高可用 | 已有 outbox、媒体持久工作、会话撤销和双实例用例；生产数据库/Redis/broker 切换未演练 | 依赖故障、重试/幂等、RPO/RTO、恢复和告警有部署证据 |

## 按风险推进

| 顺序 | 工作包与选择依据 | 完成标准 | 当前状态 |
| --- | --- | --- | --- |
| 0 | 文档与产物归属：重复报告容易成为冲突规范，规则文件不应另占顶层目录 | 当前规范有单一入口；删除失效报告与旧预检；相对链接无断链；生成目录可独立恢复 | 已完成本轮范围 |
| 1 | 通知：应用服务直接执行 SQL、产生 Web DTO、调用 realtime，实现变化会牵连业务和接口 | 持久化/事件出站端口、纯读取投影；不增加查询；通知与 outbox 原子提交、去重/越权/兼容回归 | 已实现并验证 |
| 2 | 私信与弹幕：仍由应用依赖 Web DTO/JPA/JDBC，既有权限/限流分散 | 按命令/投影/存储/投递分离；保留已读水位、客户端重试与房间授权；真实 HTTP/STOMP 和事务测试 | 待实施 |
| 3 | 身份与成长：会话/账号锁顺序和奖励规则复杂，不能批量套接口 | 分别从一个用例迁移，保留账号→会话锁顺序、令牌重用撤销、幂等载荷与成长规则；依赖例外逐项减少 | 待实施 |
| 4 | 论坛与编辑器：较大服务/组件混合发布、投票、权限与交互 | 按业务政策和生命周期抽协作者；不以行数强拆；页面契约和提交后尽力奖励/通知保持 | 待实施 |
| 5 | 内容品类模型：缺图集/文学/游戏完整投稿、小说章节/游戏发行版和署名界面 | 先按用户场景设计再扩展现有 content；不将五品类公共发布复制五遍，不用多态关系替代 FK | 设计边界已定，功能待实施 |
| 6 | 容量和部署恢复 | 业务 SLO/负载、压测报告、缓存版本竞争、真实厂商恢复、备份/密钥/依赖故障演练与告警 | 需目标负载和部署环境，代码侧可继续准备 |

这些工作可按独立风险并行排期，但不允许让未完成能力在状态表中被“已修”掩盖。商业交易/商户后台另立设计，当前钱包不自动承担支付和结算总账。

## 本轮设计与实现

通知是短事务用例，无需新增 Maven 模块、通用仓库框架或事件溯源：

- NotificationService 只编排通知事实、批量作者查询、分页结果和持久投递意图。
- NotificationPersistencePort 约束插入去重、带上限的 keyset 读取、接收者范围内已读操作。
- JdbcNotificationPersistenceAdapter 持有 SQL/JSON 转换；NotificationOutboxAdapter 将事件写入已有 outbox，禁止在此执行 broker I/O。
- NotificationView/NotificationPageView 是共享应用投影，不依赖 HTTP/Jackson。浏览器 ID 仍为十进制字符串，现有字段名与 JSON 结构保持。
- 保留 REQUIRES_NEW；论坛/评论桥接仍在主事务提交后尽力执行。通知记录与 outbox 同事务失败回滚，重复 dedupe key 不产生第二个事件。
- 首次页面最多取 size+1 行，只有实际页中的 actor ID 批量查询一次；不把去重、权限或容量寄托在前端。
- 持久旧 outbox 中数字/字符串 ID 均可消费；不删除或重写数据库事件。
- ArchUnit 将 notification 应用层纳入禁止 JDBC/JPA/Web adapter/realtime 实现依赖的严格规则，旧例外减少为 13 类、77 条边。

前端共享“在看人数”投影从 WebSocket 实现移到 model，由 HTTP 和 realtime 两种协议共同引用；避免 API 层反向依赖某个传输实现。协议、轮询/订阅生命周期不变。

## 目录与文档处理

- 原 23 份 docs 文件（含历史稿、JSON 快照）已保存到工作区 .tools/archive/docs-before-consolidation-2026-09-16.zip，逐条 SHA256 核验后从项目删除 14 份重复/历史文件。归档不是当前开发规范。
- docs/README.md 为阅读入口；模块选择理由并入边界基线，历史整改结论并入缺陷台账与本路线图。
- 顶层 architecture/module-boundaries.json 移到 euframe-server/src/test/resources/architecture/，仍由 MavenModuleBoundariesTest 检查，移除空顶层目录。
- scripts 保留启动与漏洞扫描工具，删除已被 V49 修复和 V50 升级取代的一次性 v49-preflight.sql。
- infrastructure 保留私有 R2 Worker 源码/测试/锁文件，修正其旧配置说明；它是可选部署组件，不是临时文件。
- 后端全部 target 由 Maven clean 清理；前端 .nuxt/.output/.euframe-cache、target、playwright-report/test-results 已移出项目到工作区 .tools/archive/generated-before-directory-cleanup，保留可恢复副本。随后从干净状态运行 lint/针对性测试自动重建 .nuxt，证明生成目录可恢复；当前 .nuxt 是新生成的开发配置。node_modules 为已安装依赖，npm ci 可重建，未作为源码垃圾删除。
- uploads、.env、密钥、db-export 恢复材料不可按目录体积清理。

## 运行资源与证据

本轮发现本机虚拟内存不足的 JVM 原生内存申请失败日志，其中 IDE 进程使用 JBR 25。项目仍以 Java 21 为构建/运行基线；内存耗尽不是 Flyway 的历史错误。测试 JVM 增加可覆盖的 test.jvm.args 默认 -Xms64m -Xmx512m；在资源紧张机器上串行验证，容量测试另给明确资源预算，不以缩小测试内存证明生产性能。

最终验证：

- 后端 22:45:14 clean verify：149 套件/774 记录，0 失败/错误；1 个刻意跳过的快照生成工具，实际执行 773 项。新增 5 项真实 PostgreSQL 通知事务/并发/分页/权限验证与旧 outbox 消息兼容、架构门禁。
- 前端 148 文件/982 单测、lint、应用及测试 vue-tsc 通过。清理生成目录后，再执行 npm run lint 自动 nuxt prepare 并通过；模块边界、在看人数及实时竞态的针对性测试再次通过。
- 真实 Spring Boot + 重新构建前端的桌面/移动浏览器回归 24 通过、0 跳过/不稳定；媒体网关 10 项测试通过。
- 改造后的 JAR 在本地 V50 数据库实际启动成功，health/readiness 均为 UP，VIDEO feed 返回 200；验证后关闭本次进程释放 8080。本轮清理了打包产物，后续 JAR 启动先执行 mvn package，IDE 可重新编译主类。
- 文档相对链接检查无断链，两个仓库 git diff --check 通过。本轮未改变依赖版本，沿用上轮 OSV 189 组件/0 告警和 npm audit 0 的时间点证据，没有伪称重新扫描。

验收摘要保存在 .tools/architecture-clean-verify.json 与 architecture-live-health.json，浏览器/JUnit 原始结果归档在 .tools/archive/architecture-verification-2026-09-16；日志为 .tools/architecture-*。本轮不修改数据库结构、不删除业务数据、不部署 Worker、不推送仓库。
