# EUFrame 架构与代码质量诊断报告

日期：2026-09-12（批次更新）。诊断对象：`[Backend]euframe-community`（Java 21 / Spring Boot 3.5.16，21 个 Maven 模块）、`[Frontend]euframe-community`（Nuxt 4.5 / Vue 3.5 / TypeScript 6）、本地 PostgreSQL 17.11 `euframe_next`（Flyway V40）。

**版本说明**：本报告保留初始诊断证据，但 0.1 节按当前代码更新。项目开发规范见 [DEVELOPMENT_GUIDE.md](DEVELOPMENT_GUIDE.md)，运行维护见 [OPERATIONS_RUNBOOK.md](OPERATIONS_RUNBOOK.md)，数据库变更规范见 [DATABASE_CHANGE_GUIDE.md](DATABASE_CHANGE_GUIDE.md)。数据库 JSON 是 2026-09-10 的只读结构快照，不代表当前运行实例。每条结论都附带可复核的证据（文件:行号、SQL 计划、计数）。

---

## 0. 一页结论

**架构定性**：这是一个**模块化单体**（一个 Spring Boot 进程、21 个 Maven 模块、10 个数据库 schema）。「六边形架构」只在 **5 个模块**（content、forum、interaction、collection、moderation）里真正落地；**user、message 两个模块只有六边形的目录名，没有端口**；admin、system、search、storage、security 是传统 controller/service/repository 三层。ArchUnit 架构测试存在且通过，但规则是**按现状裁剪**的：把不合规的模块从规则范围里排除了。

**整体质量**：中上，明显高于一般学生项目。自动化测试是真的（后端 515 个测试、前端 898 个测试本次全部实跑通过，typecheck 与 ESLint 通过），SQL 无注入风险，日志规范，没有 `TODO` 垃圾。但存在若干会在数据量增长后暴露的性能问题、少数安全完整性缺陷，以及大量「两套并存」的历史包袱。

**最严重的三件事都不是代码本身**：

| 严重度 | 问题 | 证据 |
| --- | --- | --- |
| **P0** | **后端目录完全不在版本控制中**；前端仓库只有 1 个提交，工作区 535 个文件未提交（375 修改、151 新增、9 删除） | `[Backend]` 下无 `.git`；`git status --short \| wc -l` = 535 |
| **P0** | 没有任何 CI/CD 配置；OWASP 依赖检查插件引用的 `dependency-check-suppressions.xml` 文件不存在 | 前后端根目录无 `.github/`、`Jenkinsfile`、`Dockerfile`；`pom.xml` 第 ~232 行引用的文件缺失 |
| **P1** | 当前 8080 开发实例**没有以 `dev` profile 运行**，聚合健康检查为 DOWN（503），ClamAV 容器未启动 | `/actuator/health` 返回 503；`/v3/api-docs` 返回 404（dev profile 会开启）；`docker ps` 无 clamav 容器 |

**两条 P0 已修复**（见 §0.1）：两个仓库均已纳入版本控制并与 GitHub 同步，前后端 CI 就位，OWASP 抑制文件补齐。**P1（E5）仍未处理**——它属于本机启动方式，改 IntelliJ 运行配置加 `-Dspring.profiles.active=dev`（或起 ClamAV 容器）即可。

代码层面的完整缺陷台账见 §0.1，逐条分析见第 4 节（后端）、第 5 节（数据库）、第 6 节（前端）。

---

## 0.1 缺陷台账（截至 2026-09-11）

原始诊断共 50 条（B1–B33 后端 / F1–F10 前端 / E1–E7 工程），修复过程中新发现 4 条
（F11–F14），合计 **54 条**。截至本批：**已修 18 条、部分完成 4 条、待处理 32 条**。

验证基线：后端本批 `mvn -DskipTests package` 成功，ArchUnit 10 条通过，弹幕 Controller 单测通过；
完整 Testcontainers 测试仍需 Docker daemon。前端 902 个单测、typecheck、ESLint 通过，E2E 为 14 通过 / 4 跳过。

### 已修复（17）

| 编号 | 说明 |
| --- | --- |
| E1 | 后端 `git init` + 基线提交（602 文件），并以 `--allow-unrelated-histories` 合入仓库既有的 2026-06 历史（未 force push），同时删除 87 个重构中已废弃的旧文件 |
| E2 | 前端 717 项未提交变更入库；与 `origin/main` 上另一贡献者的 13 个提交完成合并（`-X ours`，净引入 1 个文件） |
| E3 | 新增后端 CI（`mvn -B verify`）；前端 CI 经合并带回本地 |
| E4 | 补 `dependency-check-suppressions.xml`——该文件缺失导致 OWASP 门禁从未能运行 |
| B1 | 新增 `ViewerKeyResolver`（euframe-security），浏览去重改走可信代理校验，堵死「伪造 `X-Forwarded-For` 刷量 → 操纵论坛热榜」；新增 10 个测试 |
| B14 | 粉丝/关注列表改用 `getAccountSnapshots` 批量取数，101 次查询 → 3 次；补 `@Transactional(readOnly = true)` |
| B17 | 初判有误（见 §4），实为零调用者的死代码，已删除 |
| B27 | 清理 42 个重构遗留空目录 |
| B28 | 删除 3 个零引用的死端口接口 |
| B29 | 修正 `RedisCacheConfig` 中描述了未注册缓存的注释 |
| F12 | e2e `critical-flows` 缺 hydration 等待（登录退化为原生表单提交、侧栏退化为整页跳转使 mock 失效），补 `data-euframe-hydrated` 等待，3 条用例转绿 |
| F13 | e2e `music-player` 以匿名身份访问 TEEN 分级文章 739，被门禁挡回 403/40331，改用 GENERAL 分级的 593 |
| F14 | `music-player` / `list-detail-scroll` 依赖真实后端 SSR 数据，CI 无法运行，改为 `EUFRAME_E2E_LIVE_BACKEND` 显式 opt-in |
| B2 | 弹幕历史改为 `(video_time_ms, id)` 游标分页，单页上限 500；前端按页读取且总历史上限 10,000，复用 `idx_danmaku_episode_timeline` |
| B19 | 内容浏览、论坛浏览去重和旧文件上传路径统一使用 `BusinessClock` 的业务时区 |
| B20 | 18 个 JPA 实体移除 `@Data`，改用 Getter/Setter，避免可变 id 参与相等性和敏感字段进入 `toString` |
| F11 | 侧栏分类父项拆为直达 `NuxtLink` 与独立展开按钮，补充导航和无障碍测试 |
| B9 | JWT 用户吊销 cutoff 解析失败时改为 fail-closed，并增加损坏值测试 |

### 部分完成（4）

| 编号 | 已做 | 仍欠 |
| --- | --- | --- |
| B26 | 两个 Controller 的 `viewKey`/`sha256Hex` 收敛为共享组件 | 4 个 `*ReportTargetResolver`（3 个 70% 相同）、3 个 `*AuthorAdapter`（2 个 95% 相同）、`DEFAULT_PAGE_SIZE` 在 10 个文件各自定义 |
| B31 | 本次改动的 2 个列表方法补了 `readOnly` | 其余 18 个 `@Service` 读方法仍无事务声明 |
| B3 | outbox 默认轮询间隔由 100ms 调整为 250ms，保留现有可靠投递语义 | 尚未实现基于队列压力的自适应退避，需结合生产指标继续优化 |
| B4 | Spring 调度线程池默认扩大到 4，避免单个派发循环饿死所有定时任务 | 单次派发仍可能等待 RabbitMQ 确认，后续考虑异步 confirm |

### 待处理（39）

**后端 · 高优先（7）**

| 编号 | 摘要 | 为何仍未处理 |
| --- | --- | --- |
| B5 | 6 个 `@Scheduled` 中 5 个无分布式锁；`syncAllHotScores` 是全表 `UPDATE` | 单实例无影响，水平扩容前必须做 |
| B6 | JWT 7 天有效期，无刷新、无滑动续期 | 涉及会话策略变更，需前端配合 |
| B7 | 授权几乎全靠 100 行顺序敏感的 URL matcher，44 个 Controller 仅 6 处 `@PreAuthorize` | 补方法级注解是逐接口的体力活，需配套测试 |
| B10 | 三套 Jsoup 净化器 XSS 放行策略不一致（只有富文本版拦 `.svg` 与控制字符） | 合并前要确认论坛/评论是否真需要更宽的标签集 |

**后端 · 中优先（13）**

| 编号 | 摘要 |
| --- | --- |
| B8 | Redis 不可用时登录用户静默变匿名，仅 DEBUG 日志 |
| B11 | 中文全文检索无效（`simple` 分词），11 MB GIN 索引 `idx_scan=0`，且索引了整篇 `body_html` |
| B12 | 论坛搜索对 `content_html` 做 `ILIKE '%kw%'` 全表扫描 |
| B13 | 「热门」排序无索引，游标翻页不走缓存 |
| B15 | 成长统计对每个任务规则各做一次 `COUNT` |
| B16 | 9 个接口 `OFFSET` 分页 + 同请求 `COUNT(*)`，其中「用户评论列表」为 `permitAll` |
| B18 | 搜索总览串行发 10 条查询 |
| B21 | `JsonListConverter` 已改为记录错误并抛出持久化异常；`WordPressPasswordEncoder` 仍有 3 处吞异常不记日志 |
| B22 | `UserProfileResponse` 全量拷贝实体后手工逐字段置空，新增列默认外泄 |
| B30 | `ObjectStorageConfiguration` 在 `ConcurrentHashMap.compute()` 内关闭 S3 客户端（持锁做 I/O） |

**后端 · 低优先（6）**：B23 响应信封不统一 · B24 后端 i18n 空壳（838 处中文硬编码）·
B25 两套存储栈并存 · B32 `SysConfigService` 白名单已到 `Map.of` 的 10 组上限 ·
B33 `WebSocketConfig` 承载业务规则 · （B26/B31 见「部分完成」）

**前端（11）**

| 编号 | 摘要 | 备注 |
| --- | --- | --- |
| F1 | 五类内容详情大面积重复（games vs literature 页面 86% 相同行） | 约 400–500 行可收敛 |
| F2 | 7 个 universal 文件有模块级可变状态（SSR 跨请求泄漏风险） | `useAdminReportBadge` 的 `ref` 最需优先改 |
| F3 | 13 个文件超过 400 行 | `media-upload.client.ts` 823 行 |
| F4 | i18n 漏网：模板 108 行 + `.ts` 259 行中文硬编码 | `.ts` 里多为 `unwrap` 的兜底提示，会直接进 toast |
| F5 | 30 个导出从未被引用 | |
| F6 | `services/admin/forum.ts:342` 对用户 ID 调 `Number()` | 唯一一处 ID 精度违例 |
| F7 | 21 个 `<img>` 无 `loading="lazy"`；无虚拟滚动 | |
| F8 | `eslint-disable` 35 处、`as unknown as` 20 处 | |
| F9 | `services/*` 与 `features/content/*` 两种组织方式并存 | |
| F10 | `stores/`、`middleware/`、`layouts/` 无测试 | |

**工程（3）**

| 编号 | 摘要 |
| --- | --- |
| E5 | 8080 开发实例未用 `dev` profile，健康检查 DOWN、ClamAV 未运行导致上传完成阶段 fail-closed |
| E6 | 凭据分散在 `.env`、`docker-data/redis/users.acl`、`~/.euframe/configuration-master.key` 三处 |
| E7 | 前端 `overrides` 与后端 POM 版本覆盖需在升级时逐个复核 |

---

## 0.2 新发现（修复过程中）

### F11 · 侧栏导航项被分类子菜单夺走直达能力（已修复）

`useContentTaxonomyNav` 会在后端返回分类数据时，给「视频 / 音乐 / 图集 / 文学 / 游戏」
动态注入子项（第一项是指向分区首页的「全部分类」）。`AppSidebar.vue` 的模板按
`hasChildren(item) && !collapsed` 分支：一旦有子项且侧栏展开，整行就从
`NuxtLink`（`:268`）变成 `<button @click="toggleItem">`（`:207`）——**点击只展开子菜单，
不再跳转**。

两处证据说明这很可能不是有意设计：

1. **折叠态与展开态行为不一致**。侧栏折叠时走 `v-else` 分支，仍是 `NuxtLink`，
   点击直达 `/video`；展开时却不能。同一个入口在两种状态下语义不同。
2. **e2e 断言的是旧行为**。`public-shell.spec.ts:29/52` 与 `critical-flows.spec.ts` 的
   `navigateToVideoChannel` 都断言点击后 URL 变为 `/video`，真实后端下因此失败。

当前采用“保留直达”的方案：标签区域保持 `NuxtLink`，右侧箭头独立负责展开/收起，
并用 `aria-controls` 关联子菜单。相关组件测试和 E2E 直达断言均已通过。

### F12–F14 · E2E 套件此前从未跑绿

详见「已修复」表。要点：新增的 3 个 spec 都未经实跑就入库；其中 2 个依赖真实后端的
SSR 数据，CI 环境（`NUXT_API_PROXY_TARGET` 为不可达占位地址）结构上无法运行，
现以 `EUFRAME_E2E_LIVE_BACKEND=1` 显式 opt-in。

## 0.3 2026-09-12 批次变更

- B2 已使用 `(video_time_ms, id)` 游标分页。服务端单页最多 500 条，前端最多合并 10,000 条；数据库沿用既有时间线索引，无需新增表或索引。
- B3/B4 先完成低风险缓解：outbox 默认轮询间隔由 100ms 调整为 250ms，调度线程池默认 4 个线程。自适应退避和异步 broker confirm 仍需运行指标支持。
- B19/B20/F11 已在后端和前端仓库提交，后续缺陷修复从干净基线开始。
- B9 已改为吊销状态解析失败时 fail-closed；`JsonListConverter` 也不再把序列化失败静默写成空数组。
- 文档重构：新增 `DEVELOPMENT_GUIDE.md`、`OPERATIONS_RUNBOOK.md`、`DATABASE_CHANGE_GUIDE.md`；删除重复且已损坏的旧说明文档，保留机器可读数据库快照。


## 1. 诊断方法与本次实测

| 检查 | 结果 |
| --- | --- |
| 后端本批编译与架构验证 | `mvn -DskipTests package` BUILD SUCCESS；ArchUnit 10 条规则通过；完整 Testcontainers 验证需 Docker daemon |
| 后端 ArchUnit 架构规则 | 10 条规则全部通过（但见 3.9 节的规则覆盖问题） |
| 前端 Vitest | **138 个文件 902 个测试通过** |
| 前端 `npm run typecheck` | 通过（退出码 0） |
| 前端 `npx eslint .` | 通过（退出码 0） |
| 数据库结构与统计 | 通过 `docker exec euframe-postgres psql` 只读查询 `pg_class`、`pg_stat_user_tables`、`pg_index`、`pg_constraint`、`pg_trigger`；对 3 条代表性查询做 `EXPLAIN (ANALYZE, BUFFERS)` |
| 运行中服务 | 只读 curl 8080 的 actuator / feed / settings |

本地 PATH 没有 `psql`，数据库通过 Docker 容器内的 psql 访问。Maven 使用 IntelliJ 自带的 3.9.16 加 JDK 21 直接启动 classworlds（方法见记忆文件）。

---

## 2. 项目全貌（简述）

- **前端**：Nuxt 4 SSR，Nitro 反向代理 `/api/**` 到后端（白名单 15 个前缀），HttpOnly cookie 会话，WebSocket 直连后端。`pages`(48) / `components`(141) / `composables`(69) / `services`(28) / `features/content`(38) / `stores`(2) / `runtime`(4)。
- **后端**：Spring MVC + Spring Security（JWT in cookie）+ Spring Data JPA（user/system/message 部分）+ `NamedParameterJdbcTemplate` 手写 SQL（content/forum/interaction/collection/moderation）+ Redis（缓存、限流、黑名单）+ RabbitMQ（outbox → STOMP relay）+ 对象存储 SPI（local / S3 兼容 / 123 云盘）+ ClamAV 扫描。
- **数据库**：10 个业务 schema、71 张表、233 个索引、92 个外键、18 个触发器、13 个 PL/pgSQL 函数、3 个生成列。本地样本 58 MB：用户 3,425、文章 1,000、媒体资产 6,939、评论 2,367、论坛帖子 260。
- **基础设施代码**：Cloudflare Worker（R2 私有桶签名读取网关）在 `infrastructure/cloudflare/media-gateway/`，未部署。

---

## 3. 「六边形架构」到底落实了多少

### 3.1 先说清楚六边形架构是什么

六边形架构（Hexagonal / Ports & Adapters）的核心只有一条规则：**业务核心（domain + application）不依赖任何外部技术**——不依赖 Web 框架、不依赖数据库、不依赖消息队列。业务核心通过自己定义的接口（**端口 port**）声明「我需要什么」，外部技术通过实现这些接口（**适配器 adapter**）接进来。判断标准非常具体：

1. `application`/`domain` 包里不能 `import` 任何 `adapter` 包的类；
2. `domain` 包里不能出现 Spring、JPA、Jackson、Lombok 等框架注解；
3. Controller 依赖用例接口（`port/in`），不依赖具体 Service 类；
4. 应用服务通过 `port/out` 接口访问数据库，不直接碰 `JdbcTemplate` / `Repository`。

它的收益是：业务规则可以在没有 Spring、没有数据库的情况下用纯单元测试验证；换数据库、换消息队列只改适配器。它的代价是：**每个依赖都要多写一个接口**，如果一个接口永远只有一个实现，这层抽象就只剩下「仪式」。

### 3.2 真正做到的 5 个模块（content / forum / interaction / collection / moderation）

证据：

- 包结构严格是 `adapter/in/web → application(port/in, port/out) → adapter/out/{persistence,sanitization,moderation,...}`；这 5 个模块下只有 `adapter` 和 `application`（content 另有 `domain`）两个顶层子包。
- **20 个 Controller 全部只依赖用例接口**（`*UseCase` / `*Port` / `*Query`），0 个依赖具体 Service，0 个依赖 Repository/JdbcTemplate（见 4 节统计表）。
- `application` 包对 `adapter` 包的 import：**0 处**。
- content 的领域模型是不可变 `record`，紧凑构造器里做不变量校验，例如 `ContentArticle` 校验「已发布必须有 publishedAt」「类型必须与内容结构一致」（`euframe-content/.../domain/model/ContentArticle.java:29-52`）。
- 适配器有 Testcontainers 集成测试（content 12 个 `*IntegrationTest`），应用服务有纯 Mock 单元测试。

这部分是**真材实料**，写得比多数商业项目规范。

### 3.3 只有目录名的 2 个模块（user / message）

`euframe-user` 有 `identity/adapter/in/web`、`identity/adapter/out/persistence`、`identity/application` 这些六边形目录名，但**没有一个 `port` 包**。应用层直接 import 适配器：

| 文件 | 直接 import 的适配器类 |
| --- | --- |
| `euframe-user/.../identity/application/AuthService.java:9-13` | `adapter.in.web.dto.LoginRequest/LoginResponse/RegisterRequest`、`adapter.out.persistence.User/UserRepository` |
| `euframe-user/.../identity/application/UserService.java:11-20` | 9 个 adapter 类（含 growth 与 ledger 两个子域的 JPA 实体和 Repository） |
| `euframe-user/.../growth/application/UserGrowthService.java` | 17 个 adapter 类 |
| `euframe-message/.../notification/application/NotificationService.java` | 直接持有 `NamedParameterJdbcTemplate` 写 SQL |
| `euframe-message/.../danmaku/application/VideoEpisodeDanmakuService.java` | 同上 |

统计：**application → adapter 的 import 共 65 行，分布在 13 个文件，全部在 user 和 message 两个模块**。这两个模块的「application」层就是传统三层里的 Service 层，只是放进了叫 `application` 的文件夹。

### 3.4 完全传统三层的 5 个模块

admin、system、search、storage、security 使用 `controller / service / repository / entity / dto`（或 `common.*`）包名，Controller 直接依赖具体 Service（admin 10 个 Controller 中 7 个如此，system 2 个、user 3 个、message 2 个、search 1 个、storage 1 个）。这本身不是错，Spring 三层是成熟做法；问题在于**同一个代码库里并存三种风格**，接手者需要针对每个模块分别理解。

### 3.5 端口的「仪式成本」：75 个端口，70 个只有一个实现

对全部 `port/in` 与 `port/out` 接口统计 `implements` 数量：

| 类别 | 数量 | 说明 |
| --- | ---: | --- |
| 恰好 1 个实现 | **70** (93%) | 纯抽象仪式，接口与实现 1:1 |
| 0 个实现（死接口） | **3** | `GetContentArticleUseCase`、`ContentArticleStore`、`MediaAssetStore` 在整个仓库（含测试）无任何引用 |
| ≥2 个实现（真正的多态） | **2** | `MediaMalwareScanner`（ClamAV / Disabled）、`ReportTargetResolver`（4 个域各一个） |

补充：`ArticleAuthorPort`、`ForumAuthorDirectoryPort`、`CommentAuthorDirectoryPort` 三个端口定义了**结构完全相同**的 `AuthorSummary` 记录，对应的三个适配器 `ContentAuthorAdapter` / `ForumAuthorAdapter` / `InteractionCommentAuthorAdapter` 中两个逐行相同（`euframe-server/.../config/ForumAuthorAdapter.java:22-36` vs `InteractionCommentAuthorAdapter.java:19-33`）。

**判断**：单实现端口在六边形里是被允许的（换实现时不用改业务层，单测可 Mock），但 93% 的比例说明这里的端口主要是为了「测试可替换」而不是「运行期多态」。这个代价可接受，但应当知道它是代价。3 个死接口应删除。

### 3.6 领域层只存在于一个模块

只有 `euframe-content` 有 `domain` 包（15 个文件：8 个 record、6 个 enum、1 个 sealed interface）。**forum（5,743 行）、interaction、collection、moderation、user、message 没有 domain 包**。forum 的「六边形」实际是：Controller → 应用服务（857 行的 `ForumTopicService`）→ JDBC 适配器，业务规则全部写在应用服务里。

content 的 domain 也要如实评价：8 个 record 除了构造器校验外**没有任何业务行为方法**（例如没有 `article.publish()`、`article.reject(reason)`），状态迁移逻辑在 `ContentAdministrationService` 等应用服务中。用 DDD 的说法这是「带校验的贫血模型」——比纯数据袋好，但离「充血领域模型」还有距离。

### 3.7 端口泄漏框架类型，应用层直接写 SQL

- `port/out` 接口使用了 Spring Data 的 `Page` / `Pageable`：`ContentSearchReader.java`、`CreatorDashboardReader.java`、`ContentAdministrationPort.java`（均在 `euframe-content/.../application/port/out/`）。端口是业务核心的一部分，它依赖了持久化框架的类型，违反规则 1。项目自己在 `euframe-core` 里定义了框架无关的 `PageResult`，却没有在这些端口用。
- application 层直接依赖框架：35 处 import（`org.springframework.data.*`、`org.springframework.jdbc.*`、`StringRedisTemplate`），集中在 user 与 message 两个模块，以及 content 的 3 个端口 + 3 个服务。

### 3.8 通过数据库的跨模块耦合

模块边界在 Java 层被端口隔开了，但在 SQL 层是打通的：

**跨模块写（最严重，等于绕过对方模块修改它的数据）：**

| 写入方 | 被写表 | 位置 |
| --- | --- | --- |
| interaction 模块 | `content.article_stat` | `JdbcInteractionPersistenceAdapter.java:47,55,70,190`（点赞/取消点赞/评论时 `INSERT`/`UPDATE`） |
| collection 模块 | `content.article_stat` | `JdbcCollectionPersistenceAdapter.java:55,58,76`（收藏/取消收藏时） |

**跨模块读：** content 模块的 SQL 直接 JOIN `collection.user_collection`、`collection.collection_article`（收藏列表）、`identity.user_account`、`interaction.comment`、`system.storage_location`；forum 的作者信息则正确地通过 `IdentityAccountDirectory` 契约获取。

**判断**：在模块化单体里，用 SQL 直接更新另一个模块的统计表是常见的务实选择（一条 `UPDATE` 比发事件再消费简单可靠）。但它意味着：`content` 模块无法独立演进 `article_stat` 的结构；如果将来拆服务，这两处是必须重写的。这一点**在 ArchUnit 规则里没有任何约束**，应至少在文档里登记为已知耦合点。

### 3.9 ArchUnit 规则是「按现状裁剪」的

`euframe-server/src/test/java/com/eypasoft/euframe/architecture/ArchitectureRulesTest.java` 有 10 条规则，全部通过。但读规则本体：

- `applicationCoreMustNotDependOnAdapters`（第 78-89 行）只覆盖 `content / interaction / collection / forum / moderation` 五个包——**恰好就是合规的五个模块**。user、message、admin、system 不在范围内，所以 3.3 节的 65 处违规不会让测试失败。
- `controllersMustNotAccessRepositoriesDirectly` 有效，且确实没有违反。
- `publicApiMustNotExposePersistence`、`userPersistenceMustStayInsideUserModule` 有效（我核实了 admin 与 server 对 `User` 实体的引用只出现在注释里）。
- **没有规则**约束：domain 不得依赖框架、port 不得依赖 Spring Data、跨 schema 写入、controller 必须依赖 use-case 接口而非具体类。

「有架构测试」是真的，「架构测试保证了六边形」不是。这是撰写论文时要如实表述的点。

### 3.10 业务规则分散在数据库触发器里

content schema 有 **18 个触发器、13 个 PL/pgSQL 函数**（`sync_media_*` 系列维护 `article_media` 登记表；`enforce_taxonomy_*` 系列保证分类维度单选/父子不成环；`enforce_article_extension_type` 保证扩展表类型一致）。这是一个明确的**设计取舍**：

- 好处：无论谁写库（Java、手工 SQL、数据迁移），完整性都由数据库兜底；
- 代价：领域规则一半在 Java 一半在 PL/pgSQL，六边形想要的「业务核心不依赖数据库」在这里反过来了——`article_media` 的一致性**只能**靠数据库保证，Java 单测测不到，改规则必须写迁移。Testcontainers 用的是真实 schema 快照，所以集成测试能覆盖，但这提高了测试成本（后端全量测试 2.5 分钟里大半是容器启动）。

### 3.11 小结与评分

| 维度 | 评分（5 分制） | 依据 |
| --- | :-: | --- |
| 模块划分与契约模块（`*-contract`） | 4 | 契约模块干净（0 个 JPA/Spring import），跨模块调用走契约 |
| 依赖方向（核心不依赖适配器） | 3 | 5 个模块合规，2 个模块 65 处违规，5 个模块不适用 |
| 领域模型 | 2 | 仅 content 有 domain；record 只有校验没有行为 |
| 端口设计 | 2.5 | 93% 单实现；3 个死接口；端口泄漏 `Page/Pageable` |
| 架构约束自动化 | 3 | ArchUnit 存在但规则范围按现状裁剪 |
| 一致性 | 2 | 三种风格并存；两套存储栈；三套 sanitizer；25 个空包目录 |

**一句话结论**：可以说「后端采用模块化单体，核心内容/论坛/互动模块按端口-适配器风格实现，并以 ArchUnit 约束依赖方向」；**不能**说「后端整体是企业级六边形架构」。

---

## 4. 后端具体缺陷清单（按严重度）

### P0 / P1（应尽快处理）

| # | 类别 | 问题 | 证据 | 影响 |
| --- | --- | --- | --- | --- |
| B1 | 安全/数据完整性 | **直接读取 `X-Forwarded-For` 作为浏览去重 key**，没有经过可信代理校验；项目已有 `ClientIpResolver` 却未使用 | `ContentArticleController.java:93-96`；`ForumTopicController.java:257-260`（两处逐字相同） | 匿名客户端每次换一个伪造头就能无限刷文章/帖子浏览量；`syncAllHotScores` 用浏览量算热度 → **可操纵首页热榜** |
| B2 | 性能/DoS 面 | 已改为 `(video_time_ms,id)` 游标分页，单页上限 500；匿名访问仍按分集访问策略放行 | `VideoEpisodeDanmakuService.historyPage`；`idx_danmaku_episode_timeline`；前端最多合并 10,000 条 | 服务端单次查询和序列化有明确上限；后续可按播放器时间窗口继续减少客户端总量 |
| B3 | 可用性 | 默认轮询由 100ms 调整为 250ms；可靠投递和失败重试保持不变 | `application.yml` 的 outbox 配置；`RealtimeOutboxDispatcher` | 空闲扫描仍存在，自适应退避或 `LISTEN/NOTIFY` 尚未实现 |
| B4 | 可用性 | 调度线程池默认 4 个线程，单次派发等待不会再占住唯一调度线程 | `spring.task.scheduling.pool.size=4`；`RealtimeOutboxDispatcher.java:49` | 单次派发仍可能等待 5 秒 × 100 条；需要异步 confirm 或批量确认进一步降低占用 |
| B5 | 多实例正确性 | 6 个 `@Scheduled` 任务里 **5 个没有分布式锁**；`syncAllHotScores` 是对 `forum.topic` 的全表 `UPDATE`，每 10 分钟每个节点各跑一次 | `ForumTopicService.java:152,162`；`ArticleViewService.java:30`；`ExpiredMediaUploadReconciler.java:23`；`RealtimeOutboxMaintenance.java:36`；无 ShedLock/advisory lock | 单实例无问题；一旦水平扩容为 N 台，N 个并发全表更新互相争锁 |
| B6 | 安全 | **JWT 有效期 7 天，无刷新、无滑动续期** | `application.yml` `jwt.expiration: 604800000`；`AuthController.java:43`；`TokenBlacklistService.java:17` 注释明确「不引入续签」 | cookie 被盗后最长 7 天可用；用户每 7 天被强制登出。已有 jti 黑名单、user-cutoff、tokenVersion 三重吊销缓解 |
| B7 | 安全 | **授权几乎全靠 100 行顺序敏感的 URL matcher**，44 个 Controller 里只有 6 个 `@PreAuthorize`（5 个在 `AdminSystemController`） | `SecurityConfig.java:54-153`；文件自身注释多次写「必须排在……之前——matcher 顺序敏感」 | 插入/调整一条规则可能静默放开私有接口，没有方法级注解兜底。`anyRequest().denyAll()` 是正确的默认 |
| B8 | 可用性/可观测 | **Redis 不可用时所有登录用户静默变成匿名**，且只记 DEBUG 日志 | `JwtAuthenticationFilter.java:116-118` 用 `catch (Exception e) { log.debug(...) }` 包住整个校验（含 `tokenBlacklist.isRevoked` 的 Redis 调用） | 安全上是 fail-closed（正确），但生产日志里看不到原因，排障困难 |
| B9 | 已修复 | Redis 中 cutoff 值损坏时记录错误并返回吊销，过滤器保持匿名状态，fail-closed | `TokenBlacklistService.java` 与 `RedisSecurityInfrastructureIntegrationTest` | 仍需在真实 Redis 故障演练中确认告警和恢复流程 |
| B10 | 安全 | **三套 Jsoup 净化器 XSS 面不一致**：只有富文本版拦 `.svg` 图片和 URL 控制字符，论坛/评论版都不拦 | `JsoupRichTextSanitizer.java:100-103,129-136` vs `JsoupForumContentSanitizer.java:29-42`、`JsoupCommentSanitizer.java:25-36`（后两者 60% 相同代码） | 同一类输入在三个入口有三种放行策略 |

### P2（性能与正确性，数据量增长后会暴露）

| # | 问题 | 证据 | 说明 |
| --- | --- | --- | --- |
| B11 | **中文全文检索基本无效**，11 MB GIN 索引从未被使用 | `content.article.search_vector` 用 `to_tsvector('simple', title‖summary‖body_html)`；实测 `to_tsvector('simple','小马宝莉是一部动画') @@ websearch_to_tsquery('simple','小马')` = **false**；同一关键词 FTS 命中 20 篇、`ILIKE` 命中 187 篇；`idx_article_search_vector` `idx_scan = 0`，大小 11 MB（表堆只有 1.1 MB） | `simple` 解析器把一段连续中文当作一个词，不分词，所以只能匹配被空格/标点隔开的整段。实际检索结果由 `OR title ILIKE '%kw%'` 兜底。生成列还把整篇 `body_html`（含 HTML 标签、平均 5.7 KB、最大 699 KB）塞进 tsvector，每行额外存 4.9 KB。**扩到 10 万篇会有约 1 GB 的无用索引**。方案：换 `zhparser`/`pg_jieba`，或删掉 FTS 只留 `pg_trgm`，且不要索引 `body_html` |
| B12 | 论坛搜索对 `content_html` 做 `ILIKE '%kw%'` 全表扫描 | `JdbcForumTopicAdapter.java:347,361`；EXPLAIN 为 `Seq Scan on topic` | 无法建索引，成本随帖子数线性增长 |
| B13 | 「热门」排序无索引可用，游标翻页不缓存 | `JdbcContentFeedReader.java` 按 `COALESCE(s.view_count,0) DESC` 排序（stat 在另一张表）；EXPLAIN：`Seq Scan on article` + `Hash Join` + `top-N heapsort`；`ContentFeedQueryService.java:69` `@Cacheable(condition = "#cursor == null")` | 首页首屏有 20–45 秒缓存，但**往下翻的每一页都全表扫描**。1,000 篇时 2 ms，10 万篇时是另一回事 |
| B14 | **N+1**：关注/粉丝列表每行一次 `growthAccounts.findById` | `UserService.java:215,241 → :257`；批量方法 `UserGrowthService.getAccountSnapshots` 已存在（`:273`）却未用 | 一页 100 人 = 101 次查询 |
| B15 | N+1：成长统计接口对每个任务规则各做一次 `COUNT` | `UserGrowthService.java:104-108` | 随管理员新增任务线性增长 |
| B16 | 9 个接口 **`OFFSET` 分页 + 同请求 `COUNT(*)`**，其中「用户评论列表」是 `permitAll` | `JdbcContentSearchReader.java:105/107,132/133,154/155,186/188`；`JdbcContentAdministrationAdapter.java:55/57`；`JdbcCreatorDashboardReader.java:141/144`；`JdbcForumTopicAdapter.java:301/308`；`JdbcReportAdapter.java:62/69`；`JdbcInteractionPersistenceAdapter.java:255/262` | feed、论坛流、评论、通知已正确使用游标；这 9 处是遗留 |
| B17 | ~~`SysConfigService.getConfigItem` 自调用绕过 Spring 代理~~ **（本条初判有误，已更正）** | `SysConfigService.java:124-126` | 自调用确实绕过代理，但**该方法零调用者**，因此没有任何实际影响。初版报告写的「`RuntimeSettingsProviderImpl` 的热路径每次都查库」是错的——它调的是 `getConfig(...)`，走代理、缓存正常生效。已按死代码删除该方法，并在 `getConfig` 上注明「不要在类内再包一层」 |
| B18 | 搜索总览串行发 10 条查询（3 类内容 × (列表 + COUNT) + 论坛 + 用户） | `SearchService.java:36-56` | 目前 20–50 ms；无索引可用的 COUNT 会随数据量放大 |
| B19 | 已修复：按天语义统一使用业务时区 | `BusinessClock`、`ArticleViewService`、`ForumTopicService`、`FileController` | 仍需在部署环境验证业务时区配置与清理 cron 的运行时区一致 |
| B20 | 已修复：JPA 实体移除 `@Data`，改用 Getter/Setter | 当前 18 个 `@Entity` 均无 `@Data` | 新增实体必须遵守同一规则，并补实体相等性测试 |
| B21 | `JsonListConverter` 已记录错误并抛出 `PersistenceException`；WordPress 密码兼容编码器仍有 3 处 `catch (Exception) return false` 不记日志 | `JsonListConverter.java`；`WordPressPasswordEncoder.java:80,127,167` | 列表配置不再静默丢失；密码编码器异常仍需区分“密码错误”和“编码器故障” |
| B22 | `UserProfileResponse` 靠 `BeanUtils.copyProperties` 从实体全量拷贝再**手工逐字段置空**敏感项 | `UserService.java:119,125-158` | 「默认暴露、手工遮蔽」——给 `User` 新增一列默认会公开 |

### P3（一致性与可维护性）

| # | 问题 | 证据 |
| --- | --- | --- |
| B23 | **响应信封不统一**：多数 Controller 返回 `Result<T>`，content 模块 14 个方法返回 `ResponseEntity<...>`，其中 `access-url`/`download-url` 返回**裸对象**无 `code` 字段，前端必须特判 | `MediaAssetContentController.java:99-137`；前端 `content-media-assets.ts` 的 `isApiResult` 判断 |
| B24 | **i18n 是空壳**：`messages*.properties` 三个文件 **0 字节**；全仓库无 `MessageSource` 调用；838 处中文用户提示硬编码在 Service/Adapter 里（forum 203、content 188、user 117、admin 100） | `euframe-core/src/main/resources/i18n/`；`I18nConfig.java:18` 注册了 `LocaleResolver` 但无人消费 | 前端有中英双语，后端所有错误提示只会是中文 |
| B25 | **两套存储栈并存**：`euframe-storage`（`StorageService`/`LocalStorageService`/`Pan123StorageService`，仅剩 `FileController` 一个消费者）与 `euframe-storage-contract` + `-adapter`（`ObjectStorageProvider` SPI）。两套各自实现了本地磁盘路径穿越防护和 123 云盘 token 刷新（各自 `synchronized`），凭据配置方式也不同（静态 `app.storage.type` vs 数据库加密行） | `Pan123StorageService.java:133-155` vs `Pan123StorageProvider.java:395-417`；`LocalStorageService.java:30-52` vs `LocalDiskStorageProvider` |
| B26 | 重复代码：4 个 `*ReportTargetResolver` 中 3 个 70% 相同（`ROUTE_BY_TYPE` 映射表逐字声明两遍）；3 个 `*AuthorAdapter` 两个 95% 相同；`sha256Hex` 与 `viewKey` 在两个 Controller 逐字重复；`DEFAULT_PAGE_SIZE = 20` 在 10 个文件各定义一次而 `MAX_PAGE_SIZE` 在 50/100 间不一致 | `ArticleReportTargetResolver.java:17-22` vs `CommentReportTargetResolver.java:22-27` 等 |
| B27 | **25 个空包目录**（重构残留），含 `content/adapter/in/web/v2`、`content/adapter/out/persistence/v2`（一次被放弃的 v2 尝试）、以及 content/user/message 各自的 `controller/dto/entity/repository/service` 空目录 | `find ... -type d -empty` |
| B28 | 3 个从未被引用的端口接口 | `GetContentArticleUseCase`、`ContentArticleStore`、`MediaAssetStore` |
| B29 | 缓存文档漂移：`RedisCacheConfig.java:36` 描述的 `user-profile` 缓存从未注册；由于 `disableCreateOnMissingCache()`，谁按注释写 `@Cacheable("user-profile")` 会在运行期抛异常 | `RedisCacheConfig.java:36,72` |
| B30 | `ObjectStorageConfiguration` 在 `ConcurrentHashMap.compute()` 的重映射函数里关闭旧的 S3 客户端（可能阻塞 I/O） | `ObjectStorageConfiguration.java:52-55` |
| B31 | 20 个 `@Service` 读方法没有 `@Transactional(readOnly = true)`，`getUserProfile` 7 次查询无事务、无一致快照 | `UserService.java:114`；`ForumTopicService.java:106,139,170` 等 |
| B32 | `SysConfigService` 白名单用 `Map.of(...)` 声明，已到 10 组上限；新增第 11 个配置组必须换 `Map.ofEntries` | `SysConfigService.java:37` |
| B33 | 配置类里承载业务规则：`WebSocketConfig`（285 行）内含订阅鉴权、发送鉴权、弹幕限流阈值（`8/10s`、`60/60s`、房间 `30/10s`） | `WebSocketConfig.java:105-280` |

### 后端做得好的地方（应保留）

- SQL 全部参数化，`ORDER BY` 通过枚举白名单；**0 注入风险**。
- 日志 0 处 `System.out`、0 处字符串拼接、0 处敏感数据；`RateLimiter` 只记 key 命名空间不记用户 ID。
- 0 个 `TODO/FIXME`，设计取舍写在长注释里（`ContentFeedQueryService.java:56-60` 解释为什么缓存键必须含分级——这是安全约束）。
- 缓存设计：TTL 抖动、禁止隐式创建缓存、事务感知失效、Jackson 多态白名单；**没有**把用户私有数据放进共享键。
- 登录双维度限流（IP + 账号），账号不存在时也跑一次 dummy bcrypt 抹平时序差。
- 幂等创建（`Idempotency-Key` + 请求摘要 + `article_command` 表）、乐观锁版本号、`FOR UPDATE SKIP LOCKED` outbox、`REQUIRES_NEW` 隔离通知副作用。
- 方法体积控制良好：只有 `SecurityConfig.filterChain` 一个方法超过 80 行。

---

## 5. 数据库诊断

### 5.1 概览

| 项目 | 值 |
| --- | --- |
| PostgreSQL | 17.11（Docker `postgres:17`），时区 `Etc/UTC` |
| schema / 表 | 10 个业务 schema，71 张表（content 26、forum 17、growth 8、identity 4、message 4、system 3、interaction 3、collection 2、ledger 2、moderation 2） |
| 索引 / 外键 / 触发器 | 233 / 92 / 18（13 个 PL/pgSQL 函数，全部在 content） |
| 生成列 | `article.search_vector`、`user_account.username_normalized`、`user_account.email_normalized` |
| 扩展 | `pg_trgm`、`pg_stat_statements`（**未预加载**，视图不可用）、`plpgsql` |
| 大小 | 58 MB；最大表 `content.article` 22 MB（其中索引 13 MB、堆 1.1 MB） |
| Flyway | V1（2,499 行 pg_dump 基线快照）+ V2–V40；13 个迁移含 `INSERT/UPDATE/DELETE` 数据修补，V33 含成长规则种子数据 |

### 5.2 「文章表繁杂」的直觉对不对

`content.article` 本身 **20 列**，不算多：主键、作者、类型、状态、可见性、slug、标题、摘要、正文、封面、分级、4 个时间戳、删除标记、版本、审核 3 列、搜索向量。「繁杂」的感受来自它周围的**图**：

- 5 张类型扩展表（`video_article`/`music_article`/`literature_article`/`gallery_article`/`game_article`，类表继承模式）+ 各自的子表（分集、字幕、音轨、歌词、图片、游戏包）；
- **16 张表**以外键引用 `article.id`；
- 1 个触发器 + 13 个 `sync_media_*`/`enforce_*` 函数在写入时联动；
- **两套媒体登记并存**：`article_asset`（附件，role=ATTACHMENT/SOURCE/DOWNLOAD/PROMOTION，2,115 行）与 V34 引入的 `article_media`（统一反查登记，4,720 行，由触发器维护）。前者 `idx_scan = 0`，Java 里只有 `JdbcContentAdministrationAdapter` 和 `MediaSourceKind` 引用它。

结论：**表结构本身合理，复杂度在关联图和触发器上**。这是「一张主表 + 类型扩展表」模式的固有代价，也是为什么新增一种作品类型要同时改 Java 投影（`JdbcContentFeedReader.Projection.of`）、扩展表、触发器函数和 `MediaSourceKind` 四处。

### 5.3 索引问题

| 发现 | 证据 | 建议 |
| --- | --- | --- |
| `idx_article_search_vector`（GIN，11 MB）**从未使用**，见 B11 | `pg_stat_user_indexes.idx_scan = 0` | 删除或换分词器 |
| 40 个非唯一索引 `idx_scan = 0` | 含 `idx_article_title_trgm`（560 KB）、`user_account` 上 4 个 trgm 索引（2.7 MB，3,425 行即每行约 800 字节） | 样本小（1,000 篇），规划器倾向顺序扫描，**不能据此断言无用**；上线后用 `pg_stat_statements` 复核 |
| 8 组「前缀重复」索引 | `uk_gallery_image_position (article_id, position)` 与 `idx_gallery_image_article_order (article_id, position, id)`；`music_track`、`video_episode` 同样；`article_pkey(id)` 与 `uk_article_id_type(id, article_type)` | 后者为复合外键与游标翻页服务，属于有意冗余；可接受但应在迁移注释里说明 |
| `content.article` 索引体积是堆的 **12 倍** | 11 个索引 13 MB vs 堆 1.1 MB | 主要是 tsvector GIN；去掉后回到合理比例 |

### 5.4 外键策略不一致

**39 个 `*_id`/`*_by` bigint 列没有外键**。跨 schema 的部分可以理解为有意松耦合，但策略不统一：

- `content.article.author_id → identity.user_account` **有** FK（`ON DELETE RESTRICT`）；
- `forum.topic.author_id`、`forum.reply.author_id`、`forum.*.user_id`（共 12 列）、`moderation.*`、`message.notification.user_id` **全部没有** FK；
- **同一 schema 内也缺**：`forum.topic_view_dedup.topic_id → forum.topic`、`forum.board.last_topic_id → forum.topic`、`forum.topic.last_reply_user_id`。

后果：删除用户时 content 会被 RESTRICT 挡住，forum 数据变成悬空引用；`topic_view_dedup` 在帖子删除后残留。要么统一「跨 schema 不建 FK、同 schema 必建」，要么全部建。当前是历史累积的结果。

### 5.5 触发器与生成列

见 3.10。补充：`user_account.email_normalized`/`username_normalized` 生成列配合唯一索引实现大小写无关唯一，是好的做法。`article_view_dedup`/`topic_view_dedup` 用 `date` 列做日去重，配合 B19 的时区问题一起看。

### 5.6 数据库运行配置

| 参数 | 当前 | 说明 |
| --- | --- | --- |
| `shared_buffers` | 128 MB | Docker 镜像默认值，未按机器内存调整 |
| `work_mem` | 4 MB | 默认 |
| `max_connections` | 100 | 后端 Hikari 池 max 20 / min-idle 5；实测应用当前占 5 个空闲连接 |
| `shared_preload_libraries` | 空 | `pg_stat_statements` 扩展已 `CREATE` 但**没有预加载**，调用视图报错；docker-compose 未传 `command` 参数 |
| 统计信息 | `pg_stat_user_tables.n_live_tup` 大多为 0、`last_autovacuum` 为空 | 累积统计曾被重置或从未采集；`reltuples` 正常说明 ANALYZE 过。做性能分析前先确认统计可靠 |

发现 1 个 `status=0` 的用户没有钱包与成长账户（与前次记录一致），未修复。

---

## 6. 前端诊断

前端整体纪律**好于后端**：显式 `any` 0 处、`@ts-ignore` 0 处、`console.log` 0 处、`TODO` 0 处、非空断言 3 处；HTTP 统一入口、SSR 状态隔离、CSP nonce、HttpOnly cookie、CSRF 头都做对了。问题集中在**重复代码、少数模块级共享状态、i18n 漏网、大组件**四类。

### 6.1 做对的骨架（应保留）

| 方面 | 证据 |
| --- | --- |
| 唯一 HTTP 入口 | `app/services/http.ts` 提供 `unwrap`（`Result` 信封解包 + 业务码优先于 HTTP 状态码）、`ApiError`（含 `silent` 防双 toast）、`buildOptions`（非安全方法自动加 `X-EUFrame-CSRF: 1`、`credentials: 'include'`）；49 个文件导入它；全仓库只有 `plugins/auth-session.server.ts:8` 直接 `$fetch`（SSR 透传 cookie，合理）；裸 `fetch(` 0 处 |
| 会话模型 | HttpOnly cookie；SSR 插件透传入站 cookie 调 `/api/users/me` 预填；`useAuthSession` 用 `useState`（25 个 key）按请求隔离；`isBackoffice`/`isAdministrator` 仅用于导航，注释明确「敏感操作由后端兜底」；`admin.ts`（ADMIN\|EDITOR）与 `administrator.ts`（仅 ADMIN）两个中间件职责清晰不重叠 |
| 错误处理 | 246 个 `catch`：0 个空 `{}`，54 个「注释说明的有意忽略」，62 个走 toast/feedback，仅 4 个只 `console.*`；全局 `http-errors.client.ts` 兜底 |
| i18n 主体 | `useI18n().t()` 调用 1,392 次；中英 7 个 locale 文件**键数逐一相等**（`admin.ts` 529/529、`forum.ts` 247/247…） |
| 代理白名单 | 前端实际调用的 14 个 `/api/*` 前缀全部在 `nuxt.config.ts` 白名单内，无漂移（`/api/themes` 在白名单但前端未调用） |
| XSS 面 | `v-html` 仅 4 处，全部经过净化：`ArticleRichText.vue:35` 与 `ReviewWorkbench.vue:226` 走客户端 `rich-text-sanitizer`；`CommentThreadItem.vue:140,285` 依赖服务端 Jsoup 并有 eslint 注释说明。`innerHTML=` 0 处；`window.open/location.href` 接变量 0 处；`localStorage` 只存偏好与上传恢复元数据，不存令牌 |

### 6.2 缺陷清单

| # | 严重度 | 问题 | 证据 |
| --- | :-: | --- | --- |
| F1 | P2 | **五类内容详情大面积重复**。详情 composable 两两之间相同行占比高：`useVideoDetail` vs `useMusicDetail` 相同 94 行（占较短者 68%）；`useMusicDetail` vs `useLiteratureDetail` 相同 66/89；详情页 `games/[id].vue` vs `literature/[id].vue` 相同 **160/187 行（86%）**，`gallery/[id].vue` vs `games/[id].vue` 相同 157/187。`features/content/presentation/content-*-detail.ts` 层重复很少（20/47），说明抽象只做到了展示模型，没有做到 composable 与页面 | 估算 400–500 行可收敛为一个通用详情外壳（加载/404/分级 403/举报/下载/作者卡片）+ 类型特化插槽 |
| F2 | P2 | **模块级可变状态放在 universal 文件里**（Nitro 单进程内跨 SSR 请求共享）：`useAdminReportBadge.ts:15-18`（`ref(0)`、`ref(false)`、`let inflight`、`let lastLoadedAt`）、`useMediaAssetAccess.ts:11-12`（两个 `Map` 缓存签名访问 URL）、`useNavigationHistory.ts:8`（`reactive({})`）、`useToast.ts:14-15`、`useDeviceId.ts:29`、`useSiteSettings.ts:101-102`、`utils/page-scroll-buffer.ts:34`。这些文件都没有 `import.meta.client` 守卫 | 项目主体正确使用了 `useState` 与 `runtime/*.client.ts`，这 7 处是例外。当前调用路径多为客户端交互，实际影响低；但 `useAdminReportBadge` 的 `ref` 一旦在 SSR 的 admin 布局中读取，会把 A 管理员的待办数渲染给 B。应改 `useState` 或移入 `.client.ts` |
| F3 | P2 | **大组件 / 大文件**：13 个文件超过 400 行。`runtime/media-upload.client.ts` 823 行（分片上传状态机，18 个函数）；`ForumTopicEditor.vue` 641 行（12 ref / 6 computed / 11 函数）；`CommentPanel.vue` 631 行（10 computed / 15 函数 / 4 watch）；`community/topic/[id].vue` 626 行（15 computed / 18 函数）；`AdminContentTaxonomy.vue` 577 行；`ContentRichTextEditor.vue` 554 行 | 与后端 `ForumTopicService`（857 行）一样，**论坛帖子**是两端最臃肿的功能点 |
| F4 | P2 | **i18n 漏网**：模板里仍有 108 行中文硬编码（21/192 个 vue 文件），集中在 `ReviewWorkbench.vue`（28）、`StorageLocationManager.vue`（19）、`ReviewMediaEditor.vue`（16）；`.ts` 里 259 行中文，主要是 `unwrap(promise, '帖子加载失败')` 这类**兜底提示**（`services/forum/forum.ts` 64 处、`message-socket.ts` 54 处、`auth-service.ts` 37 处），它们会直接进 toast | 英文用户在网络错误时看到中文；与后端 838 处中文提示（B24）叠加，「双语」实际只覆盖了界面静态文案 |
| F5 | P2 | **30 个导出从未被引用**：`useAdminGuard`、`useContentDetail`、`utils/formValidation.ts` 的 `validateEmail/validatePassword/validateNickname`、`useMusicPalette.ts` 的 7 个导出、`theme-cookie.ts` 的 5 个导出、`useAuthSession.AUTH_SESSION_STORAGE_KEY` 等 | 死代码增加阅读与测试负担；`useContentDetail` 与 F1 的重复直接相关（通用详情 composable 写了但没接线） |
| F6 | P3 | **ID 精度**：`services/admin/forum.ts:342` 把用户 ID `Number(normalizeId(userId))` 后发给后端（bigint 超过 2^53 失真）；`AdminForumBoards.vue:61` 的 `Number(form.categoryId)` 是小整数，安全 | 项目约定 ID 用字符串传递，这是唯一一处违反 |
| F7 | P3 | **性能模式**：68 个 `<img>` 中 21 个单行标签无 `loading="lazy"`；26 处 `:key="index"`（多为骨架屏，可接受）；`deep: true` 3 处；**无任何虚拟滚动**（评论、弹幕、通知等长列表全量渲染）；5 个文件同时有 `useAsyncData` 与 `onMounted`，需逐个确认是否重复请求 | 后端 B2 已限制单页和客户端总量，但播放器仍会把已取历史一次交给插件，后续可改成按时间窗口加载 |
| F8 | P3 | `eslint-disable` 35 处、`as unknown as` 20 处 | 多数是 `vue/no-v-html` 与测试桩的合理绕过，但 20 处双重断言说明部分 DTO 类型边界没有对齐 |
| F9 | P3 | **两种代码组织并存**：按技术分层的 `services/*`（47 个端点）与按功能切片的 `features/content/*`（8 个端点 + model + presentation）。两者无端点重叠，但新人要先弄清「内容用 features、其它用 services」的隐含规则 | 与后端「三种风格并存」同源：都是渐进重构没有收尾 |
| F10 | P3 | 测试盲区：`stores/`、`middleware/`、`layouts/` 无任何测试引用；覆盖率阈值（statements 60 / branches 55 / functions 60 / lines 65）排除了 `pages/**` 与 `layouts/**` | 142 个测试文件里 71 个 unit、49 个 components、16 个 pages、4 个 e2e |

### 6.3 与后端联动的缝

- 后端 `access-url`/`download-url` 返回裸载荷（B23），前端 `content-media-assets.ts` 必须 `isApiResult` 特判，`http.ts` 的 `unwrap` 契约在此被打破。
- 评论 `v-html` 信任服务端净化，而服务端评论净化器不拦 `.svg`/控制字符（B10）：这是前后端**共同**的缝，不是任一端单独的问题。
- 前端用字符串传 ID，后端 `Result` 中多数新接口也返回字符串，但 `UserProfileResponse` 等旧 DTO 仍返回 `Long`；`normalizeId` 在前端做兼容，`F6` 是唯一反向违例。

---

## 7. 工程流程与运行环境（最高优先级）

| # | 问题 | 证据 | 风险 |
| --- | --- | --- | --- |
| E1 | **后端无版本控制** | `[Backend]euframe-community` 下没有 `.git`；仅 `.idea/` | 任何误删、误改无法回退；无历史、无 blame、无法多人协作；毕设答辩时无法展示演进过程 |
| E2 | 前端仓库只有 **1 个提交**（`Merge pull request #2 ... daodao`），分支 `feature/media-upload-contribution-v2` 上 **535 个文件未提交** | `git rev-list --count HEAD` = 1；`git status --short \| wc -l` = 535 | 一次 `git checkout .` 或磁盘故障即丢失数周工作 |
| E3 | 无 CI | 无 `.github/workflows`、无 `Jenkinsfile`、无 `Dockerfile` | 515 + 898 个测试只在有人手动跑时才有意义 |
| E4 | OWASP `dependency-check-maven` 配置引用不存在的 `dependency-check-suppressions.xml` | `pom.xml` 根 `<suppressionFile>`；文件不在后端根也不在工作区根 | 一旦执行 `mvn dependency-check:check` 直接失败；说明该门禁从未在本机运行过 |
| E5 | 8080 开发实例**未使用 `dev` profile**（IntelliJ 直接启动，命令行无 `spring.profiles.active`） | `/v3/api-docs` 404（dev 会开启 Swagger）；`/actuator/health` 503 DOWN 而 readiness/liveness UP | 默认 profile 下 `malware-scan.mode=clamav`，而 ClamAV 容器**未运行**（`docker ps` 只有 postgres/redis/rabbitmq）：健康检查 DOWN 的直接原因；**媒体上传完成阶段会因连不上 ClamAV 抛 IOException 而失败**（`ClamAvMediaMalwareScanner.java:44-64`，fail-closed）；cookie `Secure=true` 在 http 下依赖浏览器对 localhost 的特例 |
| E6 | 数据库凭据、Redis ACL、AES 主密钥分散在 `.env`、`docker-data/redis/users.acl`、`~/.euframe/configuration-master.key` 三处 | `db-export/2026-08-29/README.md` 已如实记录 | 换机器漏任一项都起不来；主密钥丢失则已加密的存储凭据永久不可解 |
| E7 | 前端 `package.json` 用 `overrides` 钉死 4 个传递依赖，后端根 POM 覆盖 9 个 Boot BOM 版本（tomcat、jackson、netty、kotlin…） | `pom.xml` properties 段；`package.json` overrides | 升级 Boot/Nuxt 时要逐个复核，否则版本冲突 |

---

## 8. 建议路线图

### 立刻（不改业务代码）

1. **后端 `git init`**，与前端一起提交当前基线；前端把 535 个变更按功能拆成若干提交。
2. 补一个最小 CI（GitHub Actions）：后端 `mvn -B test`（需要 Docker 服务）、前端 `npm ci && npm run typecheck && npm run lint && npm test`。
3. 启动 8080 时加 `-Dspring.profiles.active=dev`；或 `docker compose up -d clamav`。
4. 删除 `pom.xml` 里的 OWASP 插件配置，或补上空的 suppression 文件。

### 一周内（小改动、高收益）

5. B1：两处 `viewKey` 改用已注入的 `ClientIpResolver`。
6. B2：弹幕接口加 `LIMIT`（按 `video_time_ms` 区间或游标）。
7. B3/B4：outbox 轮询改自适应退避（有事件 100ms、空闲 1–2s）；声明 `ThreadPoolTaskScheduler`（`spring.task.scheduling.pool.size=4`）；`getFuture().get` 缩到 1–2 秒。
8. B14：粉丝列表改用已有的 `getAccountSnapshots`。
9. B17：`SysConfigService` 自调用改为注入自身代理或拆类。
10. B19：五处 `LocalDate.now()` 改用 `BusinessTimeProvider`。
11. B20：13 个实体 `@Data` → `@Getter @Setter`，`equals/hashCode` 按 id。
12. 删除 25 个空目录与 3 个死端口。

### 一个月内（结构性）

13. B11：决定中文搜索方案（`zhparser` 或纯 trgm），重建 `search_vector`（不含 `body_html`）。
14. B25：把 `FileController` 迁到 `ObjectStorageProviderRegistry`，删除 `euframe-storage` 模块。
15. B10/B26：合并三套 sanitizer 为一个可配置的 `SafeHtml` 策略；合并 resolver/adapter 重复。
16. B24：要么接入 `MessageSource` 做后端 i18n，要么删掉空的 properties 与 `I18nConfig`，别留空壳。
17. B7：管理接口补 `@PreAuthorize` 作为第二道防线。
18. 数据库：统一外键策略；给 `topic_view_dedup.topic_id` 等同 schema 列补 FK；docker-compose 给 postgres 加 `command: postgres -c shared_preload_libraries=pg_stat_statements -c shared_buffers=...`。
19. ArchUnit：把 `applicationCoreMustNotDependOnAdapters` 扩到 user/message（先用 `@ArchIgnore` 记录已知违规再逐步清零）；新增「port 不得依赖 `org.springframework.data`」「domain 不得依赖框架」两条规则。

### 论文/开题表述建议

- 架构描述用「**基于 Spring Boot 的模块化单体，按限界上下文拆分 21 个 Maven 模块与 10 个数据库 schema；内容、论坛、互动等核心模块采用端口-适配器（六边形）风格，通过 `*-contract` 契约模块隔离跨域依赖，并以 ArchUnit 自动化约束依赖方向**」。这是可以被验证的、诚实的表述。
- 可以把本报告 3.5、3.8、3.9 节作为「现状分析与改进点」写进开题的问题陈述，这比宣称「企业级六边形架构」更能体现软件工程能力。

---

## 附录 A：本次使用的验证命令

```bash
# 数据库（容器内 psql，只读）
docker exec euframe-postgres psql -U postgres -d euframe_next -P pager=off -c "..."

# 后端全量测试（离线，约 2.5 分钟，需 Docker Desktop）
JAVA="/c/Program Files/Java/jdk-21.0.12.1/bin/java.exe"
MHW="C:/Program Files/JetBrains/IntelliJ IDEA/plugins/maven-plugin/lib/maven3"
PROOTW="D:/EYPA.Soft/EUFrame_ 网站框架/[Backend]euframe-community"
"$JAVA" -classpath "$MHW/boot/plexus-classworlds-2.11.0.jar" \
  "-Dclassworlds.conf=$MHW/bin/m2.conf" "-Dmaven.home=$MHW" \
  "-Dmaven.multiModuleProjectDirectory=$PROOTW" \
  org.codehaus.plexus.classworlds.launcher.Launcher -f "$PROOTW/pom.xml" -o test

# 前端
npx vitest --run ; npm run typecheck ; npx eslint .
```

## 附录 B：证据速查

- 端口实现数统计：对 `**/port/**/*.java` 每个接口 `grep -rl "implements .*<Name>"`。
- application→adapter import：`grep -rnE '^import com\.eypasoft\.euframe\..*\.adapter\.' $(find euframe-*/src/main -type d -path '*/application')`。
- 跨 schema 写：`grep -rnE '(INSERT INTO|UPDATE|DELETE FROM)\s+content\.' euframe-interaction euframe-collection`。
- 中文分词验证：`SELECT to_tsvector('simple','小马宝莉是一部动画') @@ websearch_to_tsquery('simple','小马');` → `f`。
- outbox 轮询量：`SELECT seq_scan FROM pg_stat_user_tables WHERE relname='outbox_event';` → 998,234。
